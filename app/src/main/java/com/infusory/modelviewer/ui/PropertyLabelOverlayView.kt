package com.infusory.modelviewer.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import com.infusory.modelviewer.model.LoadedModelInstance
import com.infusory.modelviewer.model.TransformMath
import kotlin.math.ceil

/**
 * Renders 2D property labels and connector lines projected from each model's
 * 3D `extras.prop` anchor nodes.
 *
 * Optimizations for low-to-mid-range GPUs (e.g., Moto g04s):
 * - Packs all unique (text, isSelected) label pills into a single texture atlas
 *   and renders all 39+ labels in a single `Canvas.drawAtlas()` call.
 * - Batches all connector lines into at most 2 `drawLines()` calls and all anchor
 *   dots into 1 `drawPoints()` call.
 * - Coalesces rapid touch-driven layout updates to ~30 FPS.
 */
class PropertyLabelOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private class AtlasSlot(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
        val width: Float,
        val height: Float
    )

    private val density = resources.displayMetrics.density

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            11f,
            resources.displayMetrics
        )
    }
    private val pillPaint = Paint().apply {
        color = Color.argb(215, 15, 23, 42)
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint().apply {
        color = Color.argb(220, 148, 163, 184)
        style = Paint.Style.STROKE
        strokeWidth = 1.25f * density
    }
    private val selectedBorderPaint = Paint().apply {
        color = Color.parseColor("#38BDF8")
        style = Paint.Style.STROKE
        strokeWidth = 1.75f * density
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(210, 226, 232, 240)
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val selectedLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        style = Paint.Style.STROKE
        strokeWidth = 1.75f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F8FAFC")
        style = Paint.Style.STROKE
        strokeWidth = 6f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val atlasPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    private val pool = ArrayList<LabelItem>(64)
    private var atlasBitmap: Bitmap? = null
    private var atlasCanvas: Canvas? = null
    private var atlasCursorX = 0
    private var atlasCursorY = 0
    private var atlasRowHeight = 0
    private val normalSlots = HashMap<String, AtlasSlot>(64)
    private val selectedSlots = HashMap<String, AtlasSlot>(32)

    private var activeCount = 0
    private var atlasRenderCount = 0
    private var layoutDirty = false
    private var lastLayoutTimeMs = 0L
    private var pendingFramePosted = false

    private var models: List<LoadedModelInstance> = emptyList()
    private var cameraZ: Float = 4f
    private var fovDegrees: Double = 45.0

    // Pre-allocated scratch buffers (zero per-frame allocations)
    private val scratchWorld = FloatArray(3)
    private val scratchScreen = FloatArray(2)
    private val scratchCenterScreen = FloatArray(2)
    private val normalLinePts = FloatArray(MAX_POOL_CAPACITY * 4)
    private val selectedLinePts = FloatArray(MAX_POOL_CAPACITY * 4)
    private val anchorPts = FloatArray(MAX_POOL_CAPACITY * 2)
    private val atlasVerts = FloatArray(MAX_POOL_CAPACITY * 8)
    private val atlasTexs = FloatArray(MAX_POOL_CAPACITY * 8)
    private val atlasIndices = ShortArray(MAX_POOL_CAPACITY * 6) { idx ->
        val quad = idx / 6
        val base = (quad * 4).toShort()
        when (idx % 6) {
            0 -> base
            1 -> (base + 1).toShort()
            2 -> (base + 2).toShort()
            3 -> base
            4 -> (base + 2).toShort()
            else -> (base + 3).toShort()
        }
    }
    private var normalLineFloatCount = 0
    private var selectedLineFloatCount = 0

    private val fontMetrics = textPaint.fontMetrics
    private val textHeight = fontMetrics.descent - fontMetrics.ascent
    private val textBaselineOffset = (4f * density) - fontMetrics.ascent
    private val hPad = 7f * density
    private val vPad = 4f * density
    private val radialOffset = 34f * density
    private val edgeMargin = 8f * density
    private val baseBottomReserved = 68f * density
    private var bottomReserved = baseBottomReserved

    private val deferredInvalidateRunnable = Runnable {
        pendingFramePosted = false
        if (visibility == VISIBLE) {
            invalidate()
        }
    }

    fun setBottomInsetPx(bottomInsetPx: Float) {
        val updated = baseBottomReserved + bottomInsetPx
        if (updated != bottomReserved) {
            bottomReserved = updated
            layoutDirty = true
            invalidate()
        }
    }

    fun updateLabels(
        activeModels: List<LoadedModelInstance>,
        cameraDistance: Float,
        fovDeg: Double
    ) {
        models = activeModels
        cameraZ = cameraDistance
        fovDegrees = fovDeg
        layoutDirty = true

        val now = SystemClock.uptimeMillis()
        if (now - lastLayoutTimeMs >= MIN_UPDATE_INTERVAL_MS) {
            if (pendingFramePosted) {
                removeCallbacks(deferredInvalidateRunnable)
                pendingFramePosted = false
            }
            invalidate()
        } else if (!pendingFramePosted) {
            pendingFramePosted = true
            postOnAnimation(deferredInvalidateRunnable)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        layoutDirty = true
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(deferredInvalidateRunnable)
        pendingFramePosted = false
        atlasCanvas = null
        atlasBitmap?.recycle()
        atlasBitmap = null
        normalSlots.clear()
        selectedSlots.clear()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (visibility != VISIBLE || models.isEmpty() || width <= 0 || height <= 0) return

        if (layoutDirty) {
            recomputeLayout()
            layoutDirty = false
            lastLayoutTimeMs = SystemClock.uptimeMillis()
        }

        if (activeCount == 0) return

        // 1. Batched connector lines (at most 2 draw calls)
        if (normalLineFloatCount > 0) {
            canvas.drawLines(normalLinePts, 0, normalLineFloatCount, linePaint)
        }
        if (selectedLineFloatCount > 0) {
            canvas.drawLines(selectedLinePts, 0, selectedLineFloatCount, selectedLinePaint)
        }

        // 2. Batched anchor dots (1 draw call)
        canvas.drawPoints(anchorPts, 0, activeCount * 2, dotPaint)

        // 3. Single batched Canvas.drawVertices() call for all label pills
        if (atlasRenderCount > 0 && atlasPaint.shader != null) {
            canvas.drawVertices(
                Canvas.VertexMode.TRIANGLES,
                atlasRenderCount * 8,
                atlasVerts,
                0,
                atlasTexs,
                0,
                null,
                0,
                atlasIndices,
                0,
                atlasRenderCount * 6,
                atlasPaint
            )
        }
    }

    private fun recomputeLayout() {
        activeCount = 0
        for (mIdx in models.indices) {
            val model = models[mIdx]
            if (!model.isVisible) continue

            val modelMatrix = model.computeModelMatrix()
            val hasCenter = TransformMath.projectWorldToScreen(
                model.translation, cameraZ, fovDegrees, width, height, scratchCenterScreen
            )
            val centerX = if (hasCenter) scratchCenterScreen[0] else width * 0.5f
            val centerY = if (hasCenter) scratchCenterScreen[1] else height * 0.5f

            val props = model.metadata.properties
            for (pIdx in props.indices) {
                if (activeCount >= MAX_POOL_CAPACITY) break
                val prop = props[pIdx]
                TransformMath.transformPointInto(modelMatrix, prop.modelLocalPosition, scratchWorld)
                if (!TransformMath.projectWorldToScreen(
                        scratchWorld, cameraZ, fovDegrees, width, height, scratchScreen
                    )
                ) {
                    continue
                }

                val slot = getOrCreateAtlasSlot(prop.propertyName, model.isSelected) ?: continue
                val item = obtainItem(activeCount++)
                item.text = prop.propertyName
                item.anchorX = scratchScreen[0]
                item.anchorY = scratchScreen[1]
                item.modelCenterX = centerX
                item.modelCenterY = centerY
                item.isSelectedModel = model.isSelected
                item.boxWidth = slot.width
                item.boxHeight = slot.height
            }
        }

        if (activeCount == 0) {
            normalLineFloatCount = 0
            selectedLineFloatCount = 0
            atlasRenderCount = 0
            return
        }

        LabelLayoutEngine.layoutLabels(
            items = pool,
            activeCount = activeCount,
            viewportWidth = width.toFloat(),
            viewportHeight = height.toFloat(),
            radialOffsetPx = radialOffset,
            edgeMarginPx = edgeMargin,
            bottomReservedPx = bottomReserved
        )

        normalLineFloatCount = 0
        selectedLineFloatCount = 0
        atlasRenderCount = 0
        for (i in 0 until activeCount) {
            val item = pool[i]
            anchorPts[i * 2] = item.anchorX
            anchorPts[i * 2 + 1] = item.anchorY

            if (item.isSelectedModel) {
                val idx = selectedLineFloatCount
                selectedLinePts[idx] = item.anchorX
                selectedLinePts[idx + 1] = item.anchorY
                selectedLinePts[idx + 2] = item.lineEndX
                selectedLinePts[idx + 3] = item.lineEndY
                selectedLineFloatCount += 4
            } else {
                val idx = normalLineFloatCount
                normalLinePts[idx] = item.anchorX
                normalLinePts[idx + 1] = item.anchorY
                normalLinePts[idx + 2] = item.lineEndX
                normalLinePts[idx + 3] = item.lineEndY
                normalLineFloatCount += 4
            }

            val slot = getOrCreateAtlasSlot(item.text, item.isSelectedModel) ?: continue
            val base = atlasRenderCount * 8
            val r = item.left + slot.width
            val b = item.top + slot.height

            // 4 quad corners: TL, TR, BR, BL
            atlasVerts[base] = item.left; atlasVerts[base + 1] = item.top
            atlasVerts[base + 2] = r; atlasVerts[base + 3] = item.top
            atlasVerts[base + 4] = r; atlasVerts[base + 5] = b
            atlasVerts[base + 6] = item.left; atlasVerts[base + 7] = b

            atlasTexs[base] = slot.left; atlasTexs[base + 1] = slot.top
            atlasTexs[base + 2] = slot.right; atlasTexs[base + 3] = slot.top
            atlasTexs[base + 4] = slot.right; atlasTexs[base + 5] = slot.bottom
            atlasTexs[base + 6] = slot.left; atlasTexs[base + 7] = slot.bottom
            atlasRenderCount++
        }
    }

    private fun ensureAtlas(): Canvas? {
        if (atlasBitmap == null) {
            val bmp = Bitmap.createBitmap(ATLAS_SIZE, ATLAS_SIZE, Bitmap.Config.ARGB_8888)
            atlasBitmap = bmp
            atlasCanvas = Canvas(bmp)
            atlasPaint.shader = BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            atlasCursorX = ATLAS_PADDING
            atlasCursorY = ATLAS_PADDING
            atlasRowHeight = 0
        }
        return atlasCanvas
    }

    private fun getOrCreateAtlasSlot(text: String, selected: Boolean): AtlasSlot? {
        val cache = if (selected) selectedSlots else normalSlots
        cache[text]?.let { return it }

        val c = ensureAtlas() ?: return null
        val textW = textPaint.measureText(text)
        val w = ceil(textW + hPad * 2f).toInt().coerceAtLeast(1)
        val h = ceil(textHeight + vPad * 2f).toInt().coerceAtLeast(1)

        if (atlasCursorX + w + ATLAS_PADDING > ATLAS_SIZE) {
            atlasCursorX = ATLAS_PADDING
            atlasCursorY += atlasRowHeight + ATLAS_PADDING
            atlasRowHeight = 0
        }
        if (atlasCursorY + h + ATLAS_PADDING > ATLAS_SIZE) {
            return null
        }

        val left = atlasCursorX.toFloat()
        val top = atlasCursorY.toFloat()
        val right = left + w
        val bottom = top + h

        val strokeInset = density
        c.drawRect(left, top, right, bottom, pillPaint)
        c.drawRect(
            left + strokeInset * 0.5f,
            top + strokeInset * 0.5f,
            right - strokeInset * 0.5f,
            bottom - strokeInset * 0.5f,
            if (selected) selectedBorderPaint else borderPaint
        )
        c.drawText(text, left + hPad, top + textBaselineOffset, textPaint)

        atlasCursorX += w + ATLAS_PADDING
        if (h > atlasRowHeight) atlasRowHeight = h

        val slot = AtlasSlot(left, top, right, bottom, w.toFloat(), h.toFloat())
        cache[text] = slot
        return slot
    }

    private fun obtainItem(index: Int): LabelItem {
        while (pool.size <= index) {
            pool.add(LabelItem())
        }
        return pool[index]
    }

    companion object {
        private const val MAX_POOL_CAPACITY = 96
        private const val MIN_UPDATE_INTERVAL_MS = 28L
        private const val ATLAS_SIZE = 1024
        private const val ATLAS_PADDING = 2
    }
}
