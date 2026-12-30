package com.infusory.modelviewer.glb

/**
 * Represents a single `extras.prop` annotation extracted from a GLB node,
 * along with its model-space 3D anchor position computed from the node hierarchy.
 */
data class GlbPropertyAnchor(
    val nodeIndex: Int,
    val nodeName: String?,
    val propertyName: String,
    val modelLocalPosition: FloatArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is GlbPropertyAnchor) return false
        return nodeIndex == other.nodeIndex &&
            nodeName == other.nodeName &&
            propertyName == other.propertyName &&
            modelLocalPosition.contentEquals(other.modelLocalPosition)
    }

    override fun hashCode(): Int {
        var result = nodeIndex
        result = 31 * result + (nodeName?.hashCode() ?: 0)
        result = 31 * result + propertyName.hashCode()
        result = 31 * result + modelLocalPosition.contentHashCode()
        return result
    }
}

/**
 * Metadata extracted from a GLB binary's JSON chunk.
 */
data class GlbMetadata(
    val assetName: String,
    val version: Int,
    val nodeCount: Int,
    val meshCount: Int,
    val properties: List<GlbPropertyAnchor>
)
