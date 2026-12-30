package com.infusory.modelviewer.model

import com.google.android.filament.gltfio.FilamentAsset
import com.infusory.modelviewer.glb.GlbMetadata
import com.infusory.modelviewer.glb.GlbMetadataParser
import com.infusory.modelviewer.glb.GlbPropertyAnchor
import kotlin.math.abs

data class WorldPropertyAnchor(
    val propertyName: String,
    val nodeIndex: Int,
    val nodeName: String?,
    val worldPosition: FloatArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is WorldPropertyAnchor) return false
        return propertyName == other.propertyName &&
            nodeIndex == other.nodeIndex &&
            nodeName == other.nodeName &&
            worldPosition.contentEquals(other.worldPosition)
    }

    override fun hashCode(): Int {
        var result = propertyName.hashCode()
        result = 31 * result + nodeIndex
        result = 31 * result + (nodeName?.hashCode() ?: 0)
        result = 31 * result + worldPosition.contentHashCode()
        return result
    }
}

/**
 * Holds an independently transformable, selectable, and disposable 3D model instance.
 */
class LoadedModelInstance(
    val id: String,
    val assetFileName: String,
    val displayName: String,
    val filamentAsset: FilamentAsset,
    val metadata: GlbMetadata,
    val normalizationScale: Float,
    val normalizationCenterOffset: FloatArray,
    val localHalfExtent: FloatArray,
    initialTranslation: FloatArray = floatArrayOf(0f, 0f, 0f)
) {
    val translation: FloatArray = initialTranslation.copyOf()
    val rotationQuat: FloatArray = floatArrayOf(0f, 0f, 0f, 1f)
    var userScale: Float = 1f
    var isVisible: Boolean = true
    var isSelected: Boolean = false

    private val cachedModelMatrix = FloatArray(16)

    fun computeModelMatrix(): FloatArray {
        TransformMath.buildModelMatrix(
            out = cachedModelMatrix,
            translation = translation,
            rotationQuat = rotationQuat,
            totalScale = normalizationScale * userScale,
            centerOffset = normalizationCenterOffset
        )
        return cachedModelMatrix
    }

    /**
     * Computes an axis-aligned world-space bounding box around [translation] that tightly
     * encloses the rotated and scaled model without allocating temporary objects.
     */
    fun computeWorldAabb(outMin: FloatArray, outMax: FloatArray) {
        val m = computeModelMatrix()
        val hx = localHalfExtent[0]
        val hy = localHalfExtent[1]
        val hz = localHalfExtent[2]

        // Columns of the upper-left 3x3 already include normalizationScale * userScale.
        val ex = abs(m[0]) * hx + abs(m[4]) * hy + abs(m[8]) * hz
        val ey = abs(m[1]) * hx + abs(m[5]) * hy + abs(m[9]) * hz
        val ez = abs(m[2]) * hx + abs(m[6]) * hy + abs(m[10]) * hz

        val cx = translation[0]
        val cy = translation[1]
        val cz = translation[2]

        outMin[0] = cx - ex
        outMin[1] = cy - ey
        outMin[2] = cz - ez
        outMax[0] = cx + ex
        outMax[1] = cy + ey
        outMax[2] = cz + ez
    }

    fun computeWorldPropertyAnchors(): List<WorldPropertyAnchor> {
        val modelMatrix = computeModelMatrix()
        return metadata.properties.map { anchor: GlbPropertyAnchor ->
            WorldPropertyAnchor(
                propertyName = anchor.propertyName,
                nodeIndex = anchor.nodeIndex,
                nodeName = anchor.nodeName,
                worldPosition = GlbMetadataParser.transformPoint(
                    modelMatrix,
                    anchor.modelLocalPosition
                )
            )
        }
    }
}
