package com.infusory.modelviewer

import com.infusory.modelviewer.ui.LabelItem
import com.infusory.modelviewer.ui.LabelLayoutEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LabelLayoutEngineTest {

    @Test
    fun resolvesOverlapsFor39SimultaneousLabelsWithinViewport() {
        val viewportW = 720f
        val viewportH = 1323f
        val edgeMargin = 12f
        val bottomReserved = 100f

        val items = List(39) { idx ->
            LabelItem().apply {
                text = "Prop_$idx"
                // Cluster anchors in 5 model groups to force heavy initial overlap
                val group = idx / 8
                modelCenterX = 180f + (group % 3) * 180f
                modelCenterY = 300f + (group / 3) * 350f
                anchorX = modelCenterX + (idx % 4) * 6f
                anchorY = modelCenterY + ((idx / 4) % 2) * 6f
                boxWidth = 110f
                boxHeight = 32f
            }
        }

        LabelLayoutEngine.layoutLabels(
            items = items,
            activeCount = items.size,
            viewportWidth = viewportW,
            viewportHeight = viewportH,
            radialOffsetPx = 48f,
            edgeMarginPx = edgeMargin,
            bottomReservedPx = bottomReserved
        )

        for (item in items) {
            assertTrue("Label left out of bounds: ${item.left}", item.left >= edgeMargin - 0.1f)
            assertTrue("Label right out of bounds: ${item.right}", item.right <= viewportW - edgeMargin + 0.1f)
            assertTrue("Label top out of bounds: ${item.top}", item.top >= edgeMargin - 0.1f)
            assertTrue(
                "Label bottom out of bounds: ${item.bottom}",
                item.bottom <= viewportH - bottomReserved + 0.1f
            )
            // Connector endpoint must lie on/inside label bounds
            assertTrue(item.lineEndX in item.left..item.right)
            assertTrue(item.lineEndY in item.top..item.bottom)
        }

        // Verify overlap resolution significantly separates clustered labels
        var overlapCount = 0
        for (i in items.indices) {
            for (j in (i + 1) until items.size) {
                val a = items[i]
                val b = items[j]
                val ox = minOf(a.right, b.right) - maxOf(a.left, b.left)
                val oy = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
                if (ox > 0f && oy > 0f) overlapCount++
            }
        }
        assertEquals("Expected zero overlapping labels after resolution", 0, overlapCount)
    }
}
