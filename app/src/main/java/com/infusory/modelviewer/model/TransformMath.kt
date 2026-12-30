package com.infusory.modelviewer.model

import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Pure-Kotlin 4x4 column-major matrix, quaternion, and ray-intersection utilities.
 * Usable on both Android and JVM unit tests with minimal allocations.
 */
object TransformMath {

    fun setIdentity(m: FloatArray) {
        for (i in 0 until 16) m[i] = 0f
        m[0] = 1f
        m[5] = 1f
        m[10] = 1f
        m[15] = 1f
    }

    fun buildModelMatrix(
        out: FloatArray,
        translation: FloatArray,
        rotationQuat: FloatArray,
        totalScale: Float,
        centerOffset: FloatArray
    ) {
        // Rotation matrix from unit quaternion (x, y, z, w)
        val x = rotationQuat[0]
        val y = rotationQuat[1]
        val z = rotationQuat[2]
        val w = rotationQuat[3]

        val xx = x * x
        val yy = y * y
        val zz = z * z
        val xy = x * y
        val xz = x * z
        val yz = y * z
        val wx = w * x
        val wy = w * y
        val wz = w * z

        val r00 = (1f - 2f * (yy + zz)) * totalScale
        val r01 = (2f * (xy + wz)) * totalScale
        val r02 = (2f * (xz - wy)) * totalScale

        val r10 = (2f * (xy - wz)) * totalScale
        val r11 = (1f - 2f * (xx + zz)) * totalScale
        val r12 = (2f * (yz + wx)) * totalScale

        val r20 = (2f * (xz + wy)) * totalScale
        val r21 = (2f * (yz - wx)) * totalScale
        val r22 = (1f - 2f * (xx + yy)) * totalScale

        val cx = centerOffset[0]
        val cy = centerOffset[1]
        val cz = centerOffset[2]

        out[0] = r00; out[1] = r01; out[2] = r02; out[3] = 0f
        out[4] = r10; out[5] = r11; out[6] = r12; out[7] = 0f
        out[8] = r20; out[9] = r21; out[10] = r22; out[11] = 0f
        out[12] = translation[0] + r00 * cx + r10 * cy + r20 * cz
        out[13] = translation[1] + r01 * cx + r11 * cy + r21 * cz
        out[14] = translation[2] + r02 * cx + r12 * cy + r22 * cz
        out[15] = 1f
    }

    /**
     * Rotates [targetQuat] in-place by world-space yaw (around +Y) and pitch (around +X).
     */
    fun applyYawPitchRotation(targetQuat: FloatArray, deltaYawRad: Float, deltaPitchRad: Float) {
        val halfYaw = deltaYawRad * 0.5f
        val sy = sin(halfYaw)
        val cy = cos(halfYaw)
        // qYaw = (0, sy, 0, cy); compute qYaw * targetQuat
        val qx1 = cy * targetQuat[0] + sy * targetQuat[2]
        val qy1 = cy * targetQuat[1] + sy * targetQuat[3]
        val qz1 = cy * targetQuat[2] - sy * targetQuat[0]
        val qw1 = cy * targetQuat[3] - sy * targetQuat[1]

        val halfPitch = deltaPitchRad * 0.5f
        val sx = sin(halfPitch)
        val cx = cos(halfPitch)
        // qPitch = (sx, 0, 0, cx); compute qPitch * q1
        val qx2 = cx * qx1 + sx * qw1
        val qy2 = cx * qy1 - sx * qz1
        val qz2 = cx * qz1 + sx * qy1
        val qw2 = cx * qw1 - sx * qx1

        val len = sqrt(qx2 * qx2 + qy2 * qy2 + qz2 * qz2 + qw2 * qw2)
        if (len > 1e-6f) {
            val inv = 1f / len
            targetQuat[0] = qx2 * inv
            targetQuat[1] = qy2 * inv
            targetQuat[2] = qz2 * inv
            targetQuat[3] = qw2 * inv
        }
    }

    /**
     * Computes a world-space ray from screen coordinates assuming camera at (0, 0, cameraZ)
     * looking at (0, 0, 0) with vertical FOV [fovDegrees].
     */
    fun screenPointToRay(
        screenX: Float,
        screenY: Float,
        viewportWidth: Int,
        viewportHeight: Int,
        cameraZ: Float,
        fovDegrees: Double,
        outOrigin: FloatArray,
        outDir: FloatArray
    ) {
        outOrigin[0] = 0f
        outOrigin[1] = 0f
        outOrigin[2] = cameraZ

        if (viewportWidth <= 0 || viewportHeight <= 0) {
            outDir[0] = 0f; outDir[1] = 0f; outDir[2] = -1f
            return
        }

        val ndcX = (2f * screenX / viewportWidth.toFloat()) - 1f
        val ndcY = 1f - (2f * screenY / viewportHeight.toFloat())
        val aspect = viewportWidth.toFloat() / viewportHeight.toFloat()
        val tanHalfFov = tan(Math.toRadians(fovDegrees * 0.5)).toFloat()

        val dx = ndcX * aspect * tanHalfFov
        val dy = ndcY * tanHalfFov
        val dz = -1f
        val invLen = 1f / sqrt(dx * dx + dy * dy + dz * dz)

        outDir[0] = dx * invLen
        outDir[1] = dy * invLen
        outDir[2] = dz * invLen
    }

    /**
     * Ray-AABB intersection test. Returns distance t >= 0 along ray if hit, or -1f if missed.
     */
    fun intersectRayAabb(
        origin: FloatArray,
        dir: FloatArray,
        minBounds: FloatArray,
        maxBounds: FloatArray
    ): Float {
        var tMin = 0f
        var tMax = Float.POSITIVE_INFINITY

        for (axis in 0 until 3) {
            val d = dir[axis]
            if (kotlin.math.abs(d) < 1e-6f) {
                if (origin[axis] < minBounds[axis] || origin[axis] > maxBounds[axis]) {
                    return -1f
                }
            } else {
                val invD = 1f / d
                var t1 = (minBounds[axis] - origin[axis]) * invD
                var t2 = (maxBounds[axis] - origin[axis]) * invD
                if (t1 > t2) {
                    val tmp = t1; t1 = t2; t2 = tmp
                }
                tMin = max(tMin, t1)
                tMax = min(tMax, t2)
                if (tMin > tMax) return -1f
            }
        }
        return tMin
    }

    /**
     * Projects a world-space 3D point to 2D screen coordinates for camera at (0, 0, cameraZ)
     * looking at (0, 0, 0) with vertical FOV [fovDegrees]. Returns false if behind camera.
     */
    fun transformPointInto(matrix: FloatArray, point: FloatArray, out: FloatArray) {
        val x = point[0]
        val y = point[1]
        val z = point[2]
        out[0] = matrix[0] * x + matrix[4] * y + matrix[8] * z + matrix[12]
        out[1] = matrix[1] * x + matrix[5] * y + matrix[9] * z + matrix[13]
        out[2] = matrix[2] * x + matrix[6] * y + matrix[10] * z + matrix[14]
    }

    fun projectWorldToScreen(
        worldPoint: FloatArray,
        cameraZ: Float,
        fovDegrees: Double,
        viewportWidth: Int,
        viewportHeight: Int,
        outScreenXY: FloatArray
    ): Boolean {
        if (viewportWidth <= 0 || viewportHeight <= 0) return false
        val relZ = cameraZ - worldPoint[2]
        if (relZ <= 0.05f) return false

        val aspect = viewportWidth.toFloat() / viewportHeight.toFloat()
        val tanHalfFov = tan(Math.toRadians(fovDegrees * 0.5)).toFloat()

        val ndcX = worldPoint[0] / (relZ * tanHalfFov * aspect)
        val ndcY = worldPoint[1] / (relZ * tanHalfFov)

        outScreenXY[0] = (ndcX + 1f) * 0.5f * viewportWidth
        outScreenXY[1] = (1f - ndcY) * 0.5f * viewportHeight
        return true
    }
}
