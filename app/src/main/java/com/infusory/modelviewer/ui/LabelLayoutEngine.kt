package com.infusory.modelviewer.ui

import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Mutable pre-allocated label item used during layout and rendering to avoid per-frame allocations.
 */
class LabelItem {
    var text: String = ""
    var anchorX: Float = 0f
    var anchorY: Float = 0f
    var modelCenterX: Float = 0f
    var modelCenterY: Float = 0f
    var boxWidth: Float = 0f
    var boxHeight: Float = 0f
    var left: Float = 0f
    var top: Float = 0f
    var right: Float = 0f
    var bottom: Float = 0f
    var lineEndX: Float = 0f
    var lineEndY: Float = 0f
    var isSelectedModel: Boolean = false
}

/**
 * Pure-Kotlin 2D label placement and overlap-resolution engine.
 */
object LabelLayoutEngine {

    private const val MAX_PASSES = 16
    private const val MIN_GAP_PX = 4f

    fun layoutLabels(
        items: List<LabelItem>,
        activeCount: Int,
        viewportWidth: Float,
        viewportHeight: Float,
        radialOffsetPx: Float,
        edgeMarginPx: Float,
        bottomReservedPx: Float
    ) {
        if (activeCount <= 0 || viewportWidth <= 0f || viewportHeight <= 0f) return

        val maxBottom = (viewportHeight - bottomReservedPx).coerceAtLeast(edgeMarginPx + 24f)

        // 1. Initial radial placement outward from each model's projected center
        for (i in 0 until activeCount) {
            val item = items[i]
            var dx = item.anchorX - item.modelCenterX
            var dy = item.anchorY - item.modelCenterY
            val dist = hypot(dx, dy)
            if (dist < 4f) {
                val angle = (i * 0.85f)
                dx = cos(angle)
                dy = sin(angle)
            } else {
                dx /= dist
                dy /= dist
            }

            val cx = item.anchorX + dx * radialOffsetPx
            val cy = item.anchorY + dy * radialOffsetPx
            setBoxCentered(item, cx, cy)
            clampBox(item, edgeMarginPx, viewportWidth - edgeMarginPx, edgeMarginPx, maxBottom)
        }

        // 2. Iterative overlap resolution
        for (pass in 0 until MAX_PASSES) {
            var anyOverlap = false
            for (i in 0 until activeCount) {
                val a = items[i]
                for (j in (i + 1) until activeCount) {
                    val b = items[j]
                    val overlapX = minOf(a.right, b.right) - maxOf(a.left, b.left) + MIN_GAP_PX
                    val overlapY = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top) + MIN_GAP_PX
                    if (overlapX > 0f && overlapY > 0f) {
                        anyOverlap = true
                        if (overlapY <= overlapX * 1.4f) {
                            val pushY = overlapY * 0.52f
                            val aCenterY = (a.top + a.bottom) * 0.5f
                            val bCenterY = (b.top + b.bottom) * 0.5f
                            if (aCenterY <= bCenterY) {
                                shiftBox(a, 0f, -pushY)
                                shiftBox(b, 0f, pushY)
                            } else {
                                shiftBox(a, 0f, pushY)
                                shiftBox(b, 0f, -pushY)
                            }
                        } else {
                            val pushX = overlapX * 0.52f
                            val aCenterX = (a.left + a.right) * 0.5f
                            val bCenterX = (b.left + b.right) * 0.5f
                            if (aCenterX <= bCenterX) {
                                shiftBox(a, -pushX, 0f)
                                shiftBox(b, pushX, 0f)
                            } else {
                                shiftBox(a, pushX, 0f)
                                shiftBox(b, -pushX, 0f)
                            }
                        }
                        clampBox(a, edgeMarginPx, viewportWidth - edgeMarginPx, edgeMarginPx, maxBottom)
                        clampBox(b, edgeMarginPx, viewportWidth - edgeMarginPx, edgeMarginPx, maxBottom)
                    }
                }
            }
            if (!anyOverlap) break
        }

        // 3. Compute nearest edge point on each label rect for crisp connector lines
        for (i in 0 until activeCount) {
            val item = items[i]
            item.lineEndX = item.anchorX.coerceIn(item.left, item.right)
            item.lineEndY = item.anchorY.coerceIn(item.top, item.bottom)
        }
    }

    private fun setBoxCentered(item: LabelItem, cx: Float, cy: Float) {
        val hw = item.boxWidth * 0.5f
        val hh = item.boxHeight * 0.5f
        item.left = cx - hw
        item.right = cx + hw
        item.top = cy - hh
        item.bottom = cy + hh
    }

    private fun shiftBox(item: LabelItem, dx: Float, dy: Float) {
        item.left += dx
        item.right += dx
        item.top += dy
        item.bottom += dy
    }

    private fun clampBox(
        item: LabelItem,
        minLeft: Float,
        maxRight: Float,
        minTop: Float,
        maxBottom: Float
    ) {
        if (item.left < minLeft) {
            val d = minLeft - item.left
            item.left += d
            item.right += d
        } else if (item.right > maxRight) {
            val d = maxRight - item.right
            item.left += d
            item.right += d
        }

        if (item.top < minTop) {
            val d = minTop - item.top
            item.top += d
            item.bottom += d
        } else if (item.bottom > maxBottom) {
            val d = maxBottom - item.bottom
            item.top += d
            item.bottom += d
        }
    }
}
