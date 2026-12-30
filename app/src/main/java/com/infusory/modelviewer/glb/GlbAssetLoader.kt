package com.infusory.modelviewer.glb

import android.content.Context
import android.util.Log
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.gltfio.AssetLoader
import com.google.android.filament.gltfio.FilamentAsset
import com.google.android.filament.gltfio.MaterialProvider
import com.google.android.filament.gltfio.ResourceLoader
import com.google.android.filament.gltfio.UbershaderProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer

/**
 * Reusable gltfio-backed loader that reads GLB bytes and metadata on an IO dispatcher
 * and creates/uploads FilamentAsset GPU resources on the main/render thread using the shared Engine.
 */
class GlbAssetLoader(
    private val context: Context,
    private val engine: Engine
) {
    data class LoadedGlbResult(
        val asset: FilamentAsset,
        val metadata: GlbMetadata
    )

    private val materialProvider: MaterialProvider = UbershaderProvider(engine)
    private val assetLoader: AssetLoader = AssetLoader(engine, materialProvider, EntityManager.get())
    private val resourceLoader: ResourceLoader = ResourceLoader(engine)
    private var isDestroyed = false

    fun listAvailableModels(): List<String> {
        return try {
            context.assets.list(MODELS_ASSET_DIR)
                ?.filter { it.endsWith(".glb", ignoreCase = true) }
                ?.sorted()
                .orEmpty()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to list GLB assets", e)
            emptyList()
        }
    }

    suspend fun loadFromAssets(fileName: String): Result<LoadedGlbResult> {
        if (isDestroyed) {
            return Result.failure(IllegalStateException("GlbAssetLoader is destroyed"))
        }

        val prepared = withContext(Dispatchers.IO) {
            runCatching {
                val bytes = context.assets.open("$MODELS_ASSET_DIR/$fileName").use { it.readBytes() }
                val directBuffer = ByteBuffer.allocateDirect(bytes.size).apply {
                    put(bytes)
                    rewind()
                }
                val metadata = GlbMetadataParser.parse(directBuffer, fileName)
                directBuffer.rewind()
                Pair(directBuffer, metadata)
            }
        }

        val (buffer, metadata) = prepared.getOrElse { error ->
            Log.e(TAG, "Failed reading GLB '$fileName'", error)
            return Result.failure(error)
        }

        if (isDestroyed) {
            return Result.failure(IllegalStateException("GlbAssetLoader destroyed during load"))
        }

        return runCatching {
            val asset = assetLoader.createAsset(buffer)
                ?: throw IllegalStateException("gltfio failed to parse '$fileName'")
            try {
                resourceLoader.loadResources(asset)
                asset.releaseSourceData()
            } catch (e: Throwable) {
                assetLoader.destroyAsset(asset)
                throw e
            }
            LoadedGlbResult(asset = asset, metadata = metadata)
        }.onFailure { error ->
            Log.e(TAG, "Failed creating FilamentAsset for '$fileName'", error)
        }
    }

    fun destroyAsset(asset: FilamentAsset) {
        if (isDestroyed) return
        assetLoader.destroyAsset(asset)
    }

    fun destroy() {
        if (isDestroyed) return
        isDestroyed = true
        resourceLoader.destroy()
        assetLoader.destroy()
        materialProvider.destroyMaterials()
        materialProvider.destroy()
    }

    companion object {
        private const val TAG = "GlbAssetLoader"
        const val MODELS_ASSET_DIR = "models"
    }
}
