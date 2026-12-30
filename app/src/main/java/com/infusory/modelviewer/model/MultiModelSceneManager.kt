package com.infusory.modelviewer.model

import android.util.Log
import com.google.android.filament.Engine
import com.google.android.filament.Scene
import com.infusory.modelviewer.glb.GlbAssetLoader
import java.util.UUID
import kotlin.math.max

/**
 * Manages up to [MAX_MODELS] independent [LoadedModelInstance]s inside a shared Filament [Scene].
 */
class MultiModelSceneManager(
    private val engine: Engine,
    private val scene: Scene,
    private val glbLoader: GlbAssetLoader
) {
    private val models = ArrayList<LoadedModelInstance>(MAX_MODELS)
    private var isDestroyed = false

    private val rayOrigin = FloatArray(3)
    private val rayDir = FloatArray(3)
    private val aabbMin = FloatArray(3)
    private val aabbMax = FloatArray(3)

    val activeModels: List<LoadedModelInstance>
        get() = models.toList()

    val count: Int
        get() = models.size

    fun canAddMore(): Boolean = !isDestroyed && models.size < MAX_MODELS

    fun availableAssetFiles(): List<String> = glbLoader.listAvailableModels()

    suspend fun addModel(fileName: String): Result<LoadedModelInstance> {
        if (isDestroyed) {
            return Result.failure(IllegalStateException("MultiModelSceneManager is destroyed"))
        }
        if (models.size >= MAX_MODELS) {
            return Result.failure(IllegalStateException("Maximum of $MAX_MODELS models already loaded"))
        }

        val loadResult = glbLoader.loadFromAssets(fileName)
        val loaded = loadResult.getOrElse { return Result.failure(it) }

        if (isDestroyed || models.size >= MAX_MODELS) {
            glbLoader.destroyAsset(loaded.asset)
            return Result.failure(IllegalStateException("Scene capacity or lifecycle changed during load"))
        }

        val box = loaded.asset.boundingBox
        val halfExtent = box.halfExtent
        val center = box.center
        val maxDim = max(halfExtent[0], max(halfExtent[1], halfExtent[2])) * 2f
        val normScale = if (maxDim > 1e-5f) TARGET_NORMALIZED_EXTENT / maxDim else 1f
        val centerOffset = floatArrayOf(-center[0], -center[1], -center[2])

        val slotPosition = DEFAULT_SLOTS[models.size % DEFAULT_SLOTS.size]
        val instance = LoadedModelInstance(
            id = UUID.randomUUID().toString(),
            assetFileName = fileName,
            displayName = fileName.substringBeforeLast('.'),
            filamentAsset = loaded.asset,
            metadata = loaded.metadata,
            normalizationScale = normScale,
            normalizationCenterOffset = centerOffset,
            localHalfExtent = halfExtent.copyOf(),
            initialTranslation = slotPosition
        )

        models.forEach { it.isSelected = false }
        instance.isSelected = true
        models.add(instance)

        applyTransform(instance)
        scene.addEntities(instance.filamentAsset.entities)

        Log.i(
            TAG,
            "Added '${instance.assetFileName}' (id=${instance.id}, props=${instance.metadata.properties.size}, total=${models.size})"
        )
        return Result.success(instance)
    }

    fun removeModel(id: String): Boolean {
        val index = models.indexOfFirst { it.id == id }
        if (index < 0) return false

        val instance = models.removeAt(index)
        if (instance.isVisible) {
            scene.removeEntities(instance.filamentAsset.entities)
        }
        glbLoader.destroyAsset(instance.filamentAsset)
        engine.flushAndWait()

        if (instance.isSelected && models.isNotEmpty()) {
            models.last().isSelected = true
        }
        Log.i(TAG, "Removed '${instance.assetFileName}' (remaining=${models.size})")
        return true
    }

    fun selectedModel(): LoadedModelInstance? = models.firstOrNull { it.isSelected }

    fun selectModel(id: String?) {
        models.forEach { it.isSelected = (id != null && it.id == id) }
    }

    fun pickModelAt(
        screenX: Float,
        screenY: Float,
        viewportWidth: Int,
        viewportHeight: Int,
        cameraZ: Float,
        fovDegrees: Double
    ): LoadedModelInstance? {
        TransformMath.screenPointToRay(
            screenX, screenY, viewportWidth, viewportHeight,
            cameraZ, fovDegrees, rayOrigin, rayDir
        )
        var closestModel: LoadedModelInstance? = null
        var closestDist = Float.POSITIVE_INFINITY

        for (i in models.indices) {
            val model = models[i]
            if (!model.isVisible) continue
            model.computeWorldAabb(aabbMin, aabbMax)
            val hitDist = TransformMath.intersectRayAabb(rayOrigin, rayDir, aabbMin, aabbMax)
            if (hitDist >= 0f && hitDist < closestDist) {
                closestDist = hitDist
                closestModel = model
            }
        }
        return closestModel
    }

    fun translateBy(id: String, dx: Float, dy: Float, dz: Float) {
        val instance = models.firstOrNull { it.id == id } ?: return
        instance.translation[0] = (instance.translation[0] + dx).coerceIn(-MAX_PAN_X, MAX_PAN_X)
        instance.translation[1] = (instance.translation[1] + dy).coerceIn(-MAX_PAN_Y, MAX_PAN_Y)
        instance.translation[2] = (instance.translation[2] + dz).coerceIn(-MAX_PAN_Z, MAX_PAN_Z)
        applyTransform(instance)
    }

    fun rotateBy(id: String, deltaYawRad: Float, deltaPitchRad: Float) {
        val instance = models.firstOrNull { it.id == id } ?: return
        TransformMath.applyYawPitchRotation(instance.rotationQuat, deltaYawRad, deltaPitchRad)
        applyTransform(instance)
    }

    fun scaleBy(id: String, factor: Float) {
        if (!factor.isFinite() || factor <= 0f) return
        val instance = models.firstOrNull { it.id == id } ?: return
        instance.userScale = (instance.userScale * factor).coerceIn(MIN_USER_SCALE, MAX_USER_SCALE)
        applyTransform(instance)
    }

    fun setTranslation(id: String, x: Float, y: Float, z: Float) {
        val instance = models.firstOrNull { it.id == id } ?: return
        instance.translation[0] = x.coerceIn(-MAX_PAN_X, MAX_PAN_X)
        instance.translation[1] = y.coerceIn(-MAX_PAN_Y, MAX_PAN_Y)
        instance.translation[2] = z.coerceIn(-MAX_PAN_Z, MAX_PAN_Z)
        applyTransform(instance)
    }

    fun setScale(id: String, scale: Float) {
        if (!scale.isFinite() || scale <= 0f) return
        val instance = models.firstOrNull { it.id == id } ?: return
        instance.userScale = scale.coerceIn(MIN_USER_SCALE, MAX_USER_SCALE)
        applyTransform(instance)
    }

    fun setVisible(id: String, visible: Boolean) {
        val instance = models.firstOrNull { it.id == id } ?: return
        if (instance.isVisible == visible) return
        instance.isVisible = visible
        if (visible) {
            scene.addEntities(instance.filamentAsset.entities)
        } else {
            scene.removeEntities(instance.filamentAsset.entities)
        }
    }

    fun clearAll() {
        val iterator = models.iterator()
        while (iterator.hasNext()) {
            val instance = iterator.next()
            if (instance.isVisible) {
                scene.removeEntities(instance.filamentAsset.entities)
            }
            glbLoader.destroyAsset(instance.filamentAsset)
        engine.flushAndWait()
            iterator.remove()
        }
    }

    fun destroy() {
        if (isDestroyed) return
        isDestroyed = true
        clearAll()
        glbLoader.destroy()
    }

    private fun applyTransform(instance: LoadedModelInstance) {
        val tm = engine.transformManager
        val rootInstance = tm.getInstance(instance.filamentAsset.root)
        if (rootInstance != 0) {
            tm.setTransform(rootInstance, instance.computeModelMatrix())
        }
    }

    companion object {
        private const val TAG = "MultiModelScene"
        const val MAX_MODELS = 5
        private const val TARGET_NORMALIZED_EXTENT = 1.05f
        private const val MIN_USER_SCALE = 0.35f
        private const val MAX_USER_SCALE = 3.0f
        private const val MAX_PAN_X = 2.6f
        private const val MAX_PAN_Y = 1.9f
        private const val MAX_PAN_Z = 2.0f

        private val DEFAULT_SLOTS = arrayOf(
            floatArrayOf(0.0f, 0.0f, 0.0f),
            floatArrayOf(-1.15f, 0.65f, 0.0f),
            floatArrayOf(1.15f, 0.65f, 0.0f),
            floatArrayOf(-1.15f, -0.65f, 0.0f),
            floatArrayOf(1.15f, -0.65f, 0.0f)
        )
    }
}
