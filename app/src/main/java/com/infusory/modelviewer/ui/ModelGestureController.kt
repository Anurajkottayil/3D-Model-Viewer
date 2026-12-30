package com.infusory.modelviewer.ui

import android.content.Context
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import com.infusory.modelviewer.model.MultiModelSceneManager
import com.infusory.modelviewer.rendering.FilamentViewportController
import kotlin.math.hypot
import kotlin.math.tan

/**
 * Coordinates single-tap selection, 1-finger move/rotate on the selected model,
 * 2-finger pinch scaling on the selected model, and 2-finger camera zoom when
 * no model is selected.
 */
class ModelGestureController(
    context: Context,
    private val viewportController: FilamentViewportController,
    private val sceneManager: MultiModelSceneManager,
    private val onSelectionOrTransformChanged: () -> Unit
) : View.OnTouchListener {

    private enum class DragMode {
        NONE,
        MOVE,
        ROTATE
    }

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var didDrag = false
    private var wasScaling = false
    private var suppressSingleFingerUntilUp = false
    private var dragMode = DragMode.NONE

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                wasScaling = true
                suppressSingleFingerUntilUp = true
                dragMode = DragMode.NONE
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val factor = detector.scaleFactor
                if (!factor.isFinite() || factor <= 0f) return false

                val selected = sceneManager.selectedModel()
                if (selected != null) {
                    sceneManager.scaleBy(selected.id, factor)
                } else {
                    viewportController.zoomCameraBy(factor)
                }
                onSelectionOrTransformChanged()
                return true
            }
        }
    )

    override fun onTouch(v: View, event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = event.getPointerId(0)
                downX = event.x
                downY = event.y
                lastX = downX
                lastY = downY
                didDrag = false
                wasScaling = false
                suppressSingleFingerUntilUp = false

                val selected = sceneManager.selectedModel()
                dragMode = if (selected != null) {
                    val hit = sceneManager.pickModelAt(
                        downX,
                        downY,
                        viewportController.viewportWidth,
                        viewportController.viewportHeight,
                        viewportController.cameraDistance,
                        viewportController.fovDegrees
                    )
                    if (hit != null && hit.id == selected.id) DragMode.MOVE else DragMode.ROTATE
                } else {
                    DragMode.NONE
                }
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                suppressSingleFingerUntilUp = true
                dragMode = DragMode.NONE
            }

            MotionEvent.ACTION_MOVE -> {
                if (scaleDetector.isInProgress || suppressSingleFingerUntilUp || event.pointerCount > 1) {
                    return true
                }
                val pointerIndex = event.findPointerIndex(activePointerId)
                if (pointerIndex < 0) return true

                val x = event.getX(pointerIndex)
                val y = event.getY(pointerIndex)

                if (!didDrag) {
                    val dist = hypot(x - downX, y - downY)
                    if (dist < touchSlop) return true
                    didDrag = true
                    lastX = x
                    lastY = y
                    return true
                }

                val dx = x - lastX
                val dy = y - lastY
                lastX = x
                lastY = y

                val selected = sceneManager.selectedModel() ?: return true
                when (dragMode) {
                    DragMode.MOVE -> {
                        val vh = viewportController.viewportHeight
                        if (vh > 0) {
                            val depth = (viewportController.cameraDistance - selected.translation[2])
                                .coerceAtLeast(0.5f)
                            val tanHalfFov = tan(Math.toRadians(viewportController.fovDegrees * 0.5))
                                .toFloat()
                            val worldPerPixel = (2f * depth * tanHalfFov) / vh.toFloat()
                            sceneManager.translateBy(
                                selected.id,
                                dx * worldPerPixel,
                                -dy * worldPerPixel,
                                0f
                            )
                            onSelectionOrTransformChanged()
                        }
                    }

                    DragMode.ROTATE -> {
                        sceneManager.rotateBy(
                            selected.id,
                            dx * ROTATE_RADIANS_PER_PIXEL,
                            dy * ROTATE_RADIANS_PER_PIXEL
                        )
                        onSelectionOrTransformChanged()
                    }

                    DragMode.NONE -> Unit
                }
            }

            MotionEvent.ACTION_POINTER_UP -> {
                val liftedIndex = event.actionIndex
                val liftedId = event.getPointerId(liftedIndex)
                if (liftedId == activePointerId) {
                    val newIndex = if (liftedIndex == 0) 1 else 0
                    if (newIndex < event.pointerCount) {
                        activePointerId = event.getPointerId(newIndex)
                        lastX = event.getX(newIndex)
                        lastY = event.getY(newIndex)
                    }
                }
                suppressSingleFingerUntilUp = true
            }

            MotionEvent.ACTION_UP -> {
                if (!didDrag && !wasScaling) {
                    val hit = sceneManager.pickModelAt(
                        event.x,
                        event.y,
                        viewportController.viewportWidth,
                        viewportController.viewportHeight,
                        viewportController.cameraDistance,
                        viewportController.fovDegrees
                    )
                    sceneManager.selectModel(hit?.id)
                    onSelectionOrTransformChanged()
                }
                resetGestureState()
            }

            MotionEvent.ACTION_CANCEL -> {
                resetGestureState()
            }
        }
        return true
    }

    private fun resetGestureState() {
        activePointerId = MotionEvent.INVALID_POINTER_ID
        didDrag = false
        wasScaling = false
        suppressSingleFingerUntilUp = false
        dragMode = DragMode.NONE
    }

    companion object {
        private const val ROTATE_RADIANS_PER_PIXEL = 0.008f
    }
}
