package com.infusory.modelviewer

import com.infusory.modelviewer.model.TransformMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sqrt

class TransformMathTest {

    @Test
    fun quaternionYawPitchProducesUnitQuaternionAndRotatesVectors() {
        val q = floatArrayOf(0f, 0f, 0f, 1f)
        TransformMath.applyYawPitchRotation(q, (PI / 2.0).toFloat(), 0f)
        val len = sqrt(q[0] * q[0] + q[1] * q[1] + q[2] * q[2] + q[3] * q[3])
        assertEquals(1f, len, 1e-5f)

        val m = FloatArray(16)
        TransformMath.buildModelMatrix(
            out = m,
            translation = floatArrayOf(0f, 0f, 0f),
            rotationQuat = q,
            totalScale = 1f,
            centerOffset = floatArrayOf(0f, 0f, 0f)
        )
        // Rotating +Z by +90 deg around +Y maps (0,0,1) -> (1,0,0)
        assertEquals(1f, m[8], 1e-4f)
        assertEquals(0f, m[9], 1e-4f)
        assertEquals(0f, m[10], 1e-4f)
    }

    @Test
    fun rayHitsCenterAabbAndMissesOffsetAabb() {
        val origin = FloatArray(3)
        val dir = FloatArray(3)
        TransformMath.screenPointToRay(
            screenX = 360f,
            screenY = 640f,
            viewportWidth = 720,
            viewportHeight = 1280,
            cameraZ = 4f,
            fovDegrees = 45.0,
            outOrigin = origin,
            outDir = dir
        )

        val hitDist = TransformMath.intersectRayAabb(
            origin,
            dir,
            floatArrayOf(-0.5f, -0.5f, -0.5f),
            floatArrayOf(0.5f, 0.5f, 0.5f)
        )
        assertTrue("Center ray should hit centered AABB", hitDist > 0f)

        val missDist = TransformMath.intersectRayAabb(
            origin,
            dir,
            floatArrayOf(2.0f, -0.5f, -0.5f),
            floatArrayOf(3.0f, 0.5f, 0.5f)
        )
        assertEquals(-1f, missDist, 1e-5f)
    }

    @Test
    fun projectWorldToScreenMapsOriginToViewportCenter() {
        val out = FloatArray(2)
        val visible = TransformMath.projectWorldToScreen(
            worldPoint = floatArrayOf(0f, 0f, 0f),
            cameraZ = 4f,
            fovDegrees = 45.0,
            viewportWidth = 720,
            viewportHeight = 1280,
            outScreenXY = out
        )
        assertTrue(visible)
        assertEquals(360f, out[0], 1e-3f)
        assertEquals(640f, out[1], 1e-3f)

        val behind = TransformMath.projectWorldToScreen(
            worldPoint = floatArrayOf(0f, 0f, 5f),
            cameraZ = 4f,
            fovDegrees = 45.0,
            viewportWidth = 720,
            viewportHeight = 1280,
            outScreenXY = out
        )
        assertFalse(behind)
    }
}
