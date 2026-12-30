package com.infusory.modelviewer.glb

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

/**
 * Parses glTF 2.0 binary (.glb) headers and JSON chunks to extract node hierarchies,
 * transforms, and `extras.prop` metadata without hardcoding model-specific names.
 */
object GlbMetadataParser {

    private const val GLTF_MAGIC = 0x46546C67 // "glTF" little-endian
    private const val CHUNK_TYPE_JSON = 0x4E4F534A // "JSON" little-endian

    fun parse(inputStream: InputStream, assetName: String): GlbMetadata {
        val bytes = inputStream.readBytes()
        return parse(ByteBuffer.wrap(bytes), assetName)
    }

    fun parse(buffer: ByteBuffer, assetName: String): GlbMetadata {
        val dup = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        dup.rewind()

        if (dup.remaining() < 20) {
            throw IllegalArgumentException("Invalid GLB '$assetName': file too small (${dup.remaining()} bytes)")
        }

        val magic = dup.int
        if (magic != GLTF_MAGIC) {
            throw IllegalArgumentException("Invalid GLB '$assetName': bad magic 0x${magic.toString(16)}")
        }

        val version = dup.int
        if (version != 2) {
            throw IllegalArgumentException("Unsupported GLB version $version in '$assetName'")
        }

        val totalLength = dup.int
        if (totalLength <= 0 || totalLength > dup.capacity()) {
            throw IllegalArgumentException("Invalid GLB length $totalLength in '$assetName'")
        }

        val jsonChunkLength = dup.int
        val jsonChunkType = dup.int
        if (jsonChunkType != CHUNK_TYPE_JSON || jsonChunkLength <= 0 || jsonChunkLength > dup.remaining()) {
            throw IllegalArgumentException("Missing or invalid JSON chunk in '$assetName'")
        }

        val jsonBytes = ByteArray(jsonChunkLength)
        dup.get(jsonBytes)
        val jsonString = String(jsonBytes, StandardCharsets.UTF_8).trimEnd('\u0000', ' ')

        @Suppress("UNCHECKED_CAST")
        val root = MinimalJsonParser(jsonString).parse() as? Map<String, Any?>
            ?: throw IllegalArgumentException("GLB JSON root is not an object in '$assetName'")

        @Suppress("UNCHECKED_CAST")
        val nodes = (root["nodes"] as? List<Map<String, Any?>>).orEmpty()
        val meshes = (root["meshes"] as? List<*>).orEmpty()

        val parentIndices = IntArray(nodes.size) { -1 }
        val localMatrices = Array(nodes.size) { i -> computeLocalMatrix(nodes[i]) }

        for (i in nodes.indices) {
            val children = nodes[i]["children"] as? List<*> ?: continue
            for (childObj in children) {
                val childIdx = (childObj as? Number)?.toInt() ?: continue
                if (childIdx in nodes.indices) {
                    parentIndices[childIdx] = i
                }
            }
        }

        val worldMatrices = arrayOfNulls<FloatArray>(nodes.size)
        fun getWorldMatrix(index: Int): FloatArray {
            worldMatrices[index]?.let { return it }
            val parent = parentIndices[index]
            val result = if (parent >= 0) {
                multiply4x4(getWorldMatrix(parent), localMatrices[index])
            } else {
                localMatrices[index].copyOf()
            }
            worldMatrices[index] = result
            return result
        }

        val properties = ArrayList<GlbPropertyAnchor>()
        for (i in nodes.indices) {
            val node = nodes[i]
            @Suppress("UNCHECKED_CAST")
            val extras = node["extras"] as? Map<String, Any?> ?: continue
            if (!extras.containsKey("prop")) continue

            val propStrings = extractPropertyValues(extras["prop"])
            if (propStrings.isEmpty()) continue

            val worldMat = getWorldMatrix(i)
            val localPos = floatArrayOf(worldMat[12], worldMat[13], worldMat[14])
            val nodeName = node["name"] as? String

            for (propName in propStrings) {
                properties.add(
                    GlbPropertyAnchor(
                        nodeIndex = i,
                        nodeName = nodeName,
                        propertyName = propName,
                        modelLocalPosition = localPos.copyOf()
                    )
                )
            }
        }

        return GlbMetadata(
            assetName = assetName,
            version = version,
            nodeCount = nodes.size,
            meshCount = meshes.size,
            properties = properties
        )
    }

    private fun extractPropertyValues(propValue: Any?): List<String> {
        return when (propValue) {
            null -> emptyList()
            is String -> if (propValue.isBlank()) emptyList() else listOf(propValue)
            is Number, is Boolean -> listOf(propValue.toString())
            is List<*> -> propValue.flatMap { extractPropertyValues(it) }
            is Map<*, *> -> propValue.entries.map { (k, v) -> "$k: $v" }
            else -> listOf(propValue.toString())
        }
    }

    private fun computeLocalMatrix(node: Map<String, Any?>): FloatArray {
        val rawMatrix = node["matrix"] as? List<*>
        if (rawMatrix != null && rawMatrix.size == 16) {
            return FloatArray(16) { idx -> (rawMatrix[idx] as? Number)?.toFloat() ?: 0f }
        }

        val t = node["translation"] as? List<*>
        val tx = (t?.getOrNull(0) as? Number)?.toFloat() ?: 0f
        val ty = (t?.getOrNull(1) as? Number)?.toFloat() ?: 0f
        val tz = (t?.getOrNull(2) as? Number)?.toFloat() ?: 0f

        val r = node["rotation"] as? List<*>
        val qx = (r?.getOrNull(0) as? Number)?.toFloat() ?: 0f
        val qy = (r?.getOrNull(1) as? Number)?.toFloat() ?: 0f
        val qz = (r?.getOrNull(2) as? Number)?.toFloat() ?: 0f
        val qw = (r?.getOrNull(3) as? Number)?.toFloat() ?: 1f

        val s = node["scale"] as? List<*>
        val sx = (s?.getOrNull(0) as? Number)?.toFloat() ?: 1f
        val sy = (s?.getOrNull(1) as? Number)?.toFloat() ?: 1f
        val sz = (s?.getOrNull(2) as? Number)?.toFloat() ?: 1f

        // Column-major T * R * S
        val xx = qx * qx
        val yy = qy * qy
        val zz = qz * qz
        val xy = qx * qy
        val xz = qx * qz
        val yz = qy * qz
        val wx = qw * qx
        val wy = qw * qy
        val wz = qw * qz

        return floatArrayOf(
            (1f - 2f * (yy + zz)) * sx,
            (2f * (xy + wz)) * sx,
            (2f * (xz - wy)) * sx,
            0f,

            (2f * (xy - wz)) * sy,
            (1f - 2f * (xx + zz)) * sy,
            (2f * (yz + wx)) * sy,
            0f,

            (2f * (xz + wy)) * sz,
            (2f * (yz - wx)) * sz,
            (1f - 2f * (xx + yy)) * sz,
            0f,

            tx, ty, tz, 1f
        )
    }

    fun multiply4x4(a: FloatArray, b: FloatArray): FloatArray {
        val out = FloatArray(16)
        for (col in 0 until 4) {
            val b0 = b[col * 4]
            val b1 = b[col * 4 + 1]
            val b2 = b[col * 4 + 2]
            val b3 = b[col * 4 + 3]
            out[col * 4] = a[0] * b0 + a[4] * b1 + a[8] * b2 + a[12] * b3
            out[col * 4 + 1] = a[1] * b0 + a[5] * b1 + a[9] * b2 + a[13] * b3
            out[col * 4 + 2] = a[2] * b0 + a[6] * b1 + a[10] * b2 + a[14] * b3
            out[col * 4 + 3] = a[3] * b0 + a[7] * b1 + a[11] * b2 + a[15] * b3
        }
        return out
    }

    fun transformPoint(matrix: FloatArray, point: FloatArray): FloatArray {
        val x = point[0]
        val y = point[1]
        val z = point[2]
        return floatArrayOf(
            matrix[0] * x + matrix[4] * y + matrix[8] * z + matrix[12],
            matrix[1] * x + matrix[5] * y + matrix[9] * z + matrix[13],
            matrix[2] * x + matrix[6] * y + matrix[10] * z + matrix[14]
        )
    }
}
