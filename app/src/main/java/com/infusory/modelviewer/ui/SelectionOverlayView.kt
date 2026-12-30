package com.infusory.modelviewer.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import com.infusory.modelviewer.model.LoadedModelInstance
import com.infusory.modelviewer.model.TransformMath
import kotlin.math.max
import kotlin.math.min

/**
 * Lightweight, non-interactive overlay that draws corner selection brackets
 * around the currently selected 3D model's projected bounding box.
 */
class SelectionOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val bracketPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        style = Paint.Style.STROKE
        strokeWidth = 5f
        strokeCap = Paint.Cap.ROUND
    }

    private var selectedModel: LoadedModelInstance? = null
    private var cameraZ: Float = 4f
    private var fovDegrees: Double = 45.0

    // Pre-allocated scratch buffers to avoid per-frame allocations
    private val aabbMin = FloatArray(3)
    private val aabbMax = FloatArray(3)
    private val cornerPoint = FloatArray(3)
    private val screenPoint = FloatArray(2)
    private val bracketPts = FloatArray(32)

    fun updateSelection(model: LoadedModelInstance?, cameraDistance: Float, fovDeg: Double) {
        selectedModel = model
        cameraZ = cameraDistance
        fovDegrees = fovDeg
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val model = selectedModel ?: return
        if (!model.isVisible || width <= 0 || height <= 0) return

        model.computeWorldAabb(aabbMin, aabbMax)

        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var anyVisible = false

        for (ix in 0..1) {
            cornerPoint[0] = if (ix == 0) aabbMin[0] else aabbMax[0]
            for (iy in 0..1) {
                cornerPoint[1] = if (iy == 0) aabbMin[1] else aabbMax[1]
                for (iz in 0..1) {
                    cornerPoint[2] = if (iz == 0) aabbMin[2] else aabbMax[2]
                    if (TransformMath.projectWorldToScreen(
                            cornerPoint, cameraZ, fovDegrees, width, height, screenPoint
                        )
                    ) {
                        anyVisible = true
                        minX = min(minX, screenPoint[0])
                        minY = min(minY, screenPoint[1])
                        maxX = max(maxX, screenPoint[0])
                        maxY = max(maxY, screenPoint[1])
                    }
                }
            }
        }

        if (!anyVisible) return

        val pad = 12f
        val left = (minX - pad).coerceIn(8f, width - 8f)
        val top = (minY - pad).coerceIn(8f, height - 8f)
        val right = (maxX + pad).coerceIn(8f, width - 8f)
        val bottom = (maxY + pad).coerceIn(8f, height - 8f)
        val bracket = min(28f, min(right - left, bottom - top) * 0.3f).coerceAtLeast(10f)

        // Top-left
        bracketPts[0] = left; bracketPts[1] = top; bracketPts[2] = left + bracket; bracketPts[3] = top
        bracketPts[4] = left; bracketPts[5] = top; bracketPts[6] = left; bracketPts[7] = top + bracket
        // Top-right
        bracketPts[8] = right; bracketPts[9] = top; bracketPts[10] = right - bracket; bracketPts[11] = top
        bracketPts[12] = right; bracketPts[13] = top; bracketPts[14] = right; bracketPts[15] = top + bracket
        // Bottom-left
        bracketPts[16] = left; bracketPts[17] = bottom; bracketPts[18] = left + bracket; bracketPts[19] = bottom
        bracketPts[20] = left; bracketPts[21] = bottom; bracketPts[22] = left; bracketPts[23] = bottom - bracket
        // Bottom-right
        bracketPts[24] = right; bracketPts[25] = bottom; bracketPts[26] = right - bracket; bracketPts[27] = bottom
        bracketPts[28] = right; bracketPts[29] = bottom; bracketPts[30] = right; bracketPts[31] = bottom - bracket

        canvas.drawLines(bracketPts, 0, 32, bracketPaint)
    }
}
