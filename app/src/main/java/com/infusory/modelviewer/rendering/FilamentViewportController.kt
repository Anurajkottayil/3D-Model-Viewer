package com.infusory.modelviewer.rendering

import android.content.Context
import android.util.Log
import android.view.Choreographer
import android.view.Surface
import android.view.SurfaceView
import android.view.ViewGroup
import android.widget.FrameLayout
import com.google.android.filament.Camera
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.IndirectLight
import com.google.android.filament.LightManager
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.SwapChain
import com.google.android.filament.View
import com.google.android.filament.Viewport
import com.google.android.filament.android.UiHelper
import com.google.android.filament.utils.Utils
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Manages the shared Filament rendering pipeline and Android SurfaceView lifecycle
 * inside the host container.
 */
class FilamentViewportController(
    context: Context,
    private val container: FrameLayout
) {
    val engine: Engine
    val scene: Scene
    val view: View
    val camera: Camera

    var viewportWidth: Int = 0
        private set
    var viewportHeight: Int = 0
        private set
    var cameraDistance: Float = DEFAULT_CAMERA_Z.toFloat()
        private set
    val fovDegrees: Double = DEFAULT_FOV_DEGREES

    private val renderer: Renderer
    private val cameraEntity: Int
    private val keyLightEntity: Int
    private val indirectLight: IndirectLight
    private val surfaceView: SurfaceView
    private val uiHelper: UiHelper
    private val choreographer: Choreographer = Choreographer.getInstance()

    private var swapChain: SwapChain? = null
    private var isResumed = false
    private var isDestroyed = false
    private var isFrameScheduled = false
    private var lastRenderedFrameNanos = 0L
    private var pendingRenderFrames = 2

    private val frameCallback = Choreographer.FrameCallback { frameTimeNanos ->
        isFrameScheduled = false
        if (!isResumed || isDestroyed) {
            return@FrameCallback
        }

        if (pendingRenderFrames > 0) {
            if (lastRenderedFrameNanos == 0L ||
                frameTimeNanos - lastRenderedFrameNanos >= TARGET_FRAME_INTERVAL_NS
            ) {
                val activeSwapChain = swapChain
                if (activeSwapChain != null && uiHelper.isReadyToRender) {
                    if (renderer.beginFrame(activeSwapChain, frameTimeNanos)) {
                        lastRenderedFrameNanos = frameTimeNanos
                        renderer.render(view)
                        renderer.endFrame()
                        pendingRenderFrames--
                    }
                }
            }
            if (pendingRenderFrames > 0) {
                scheduleNextFrame()
            }
        }
    }

    init {
        ensureFilamentInitialized()

        engine = Engine.create()
        renderer = engine.createRenderer()
        scene = engine.createScene()
        view = engine.createView()
        cameraEntity = EntityManager.get().create()
        camera = engine.createCamera(cameraEntity)

        camera.lookAt(
            0.0, 0.0, DEFAULT_CAMERA_Z,
            0.0, 0.0, 0.0,
            0.0, 1.0, 0.0
        )

        view.scene = scene
        view.camera = camera

        keyLightEntity = EntityManager.get().create()
        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(1.0f, 0.98f, 0.95f)
            .intensity(110_000.0f)
            .direction(0.25f, -0.5f, -1.0f)
            .castShadows(false)
            .build(engine, keyLightEntity)
        scene.addEntity(keyLightEntity)

        indirectLight = IndirectLight.Builder()
            .irradiance(1, floatArrayOf(0.55f, 0.55f, 0.60f))
            .intensity(35_000.0f)
            .build(engine)
        scene.indirectLight = indirectLight

        renderer.clearOptions = Renderer.ClearOptions().apply {
            clearColor = floatArrayOf(0.059f, 0.090f, 0.165f, 1.0f)
            clear = true
            discard = true
        }

        surfaceView = SurfaceView(context)
        container.addView(
            surfaceView,
            0,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        uiHelper = UiHelper(UiHelper.ContextErrorPolicy.DONT_CHECK).apply {
            renderCallback = object : UiHelper.RendererCallback {
                override fun onNativeWindowChanged(surface: Surface) {
                    if (isDestroyed) return
                    swapChain?.let { existing ->
                        engine.destroySwapChain(existing)
                        engine.flushAndWait()
                    }
                    swapChain = engine.createSwapChain(surface)
                    requestRender(2)
                    Log.i(TAG, "SwapChain created")
                }

                override fun onDetachedFromSurface() {
                    swapChain?.let { existing ->
                        engine.destroySwapChain(existing)
                        engine.flushAndWait()
                        swapChain = null
                        Log.i(TAG, "SwapChain destroyed")
                    }
                }

                override fun onResized(width: Int, height: Int) {
                    if (isDestroyed || width <= 0 || height <= 0) return
                    viewportWidth = width
                    viewportHeight = height
                    view.viewport = Viewport(0, 0, width, height)
                    val aspect = width.toDouble() / height.toDouble()
                    camera.setProjection(
                        DEFAULT_FOV_DEGREES,
                        aspect,
                        NEAR_PLANE,
                        FAR_PLANE,
                        Camera.Fov.VERTICAL
                    )
                    requestRender(2)
                }
            }
            attachTo(surfaceView)
        }

        Log.i(TAG, "Filament engine initialized")
    }

    fun setTouchListener(listener: android.view.View.OnTouchListener) {
        surfaceView.setOnTouchListener(listener)
    }

    fun requestRender(frames: Int = 2) {
        if (isDestroyed) return
        if (frames > pendingRenderFrames) {
            pendingRenderFrames = frames
        }
        if (isResumed) {
            scheduleNextFrame()
        }
    }

    fun zoomCameraBy(scaleFactor: Float) {
        if (isDestroyed || !scaleFactor.isFinite() || scaleFactor <= 0f) return
        cameraDistance = (cameraDistance / scaleFactor).coerceIn(MIN_CAMERA_Z, MAX_CAMERA_Z)
        camera.lookAt(
            0.0, 0.0, cameraDistance.toDouble(),
            0.0, 0.0, 0.0,
            0.0, 1.0, 0.0
        )
        requestRender(2)
    }

    fun start() {
        if (isDestroyed || isResumed) return
        isResumed = true
        requestRender(2)
    }

    fun stop() {
        if (!isResumed && !isFrameScheduled) return
        isResumed = false
        if (isFrameScheduled) {
            choreographer.removeFrameCallback(frameCallback)
            isFrameScheduled = false
        }
    }

    fun destroy() {
        if (isDestroyed) return
        isDestroyed = true
        stop()

        uiHelper.detach()
        swapChain?.let { existing ->
            engine.destroySwapChain(existing)
            engine.flushAndWait()
            swapChain = null
        }

        engine.destroyRenderer(renderer)
        engine.destroyView(view)
        scene.removeEntity(keyLightEntity)
        engine.destroyEntity(keyLightEntity)
        EntityManager.get().destroy(keyLightEntity)
        scene.indirectLight = null
        engine.destroyIndirectLight(indirectLight)
        engine.destroyScene(scene)
        engine.destroyCameraComponent(cameraEntity)
        EntityManager.get().destroy(cameraEntity)
        engine.destroy()

        container.removeView(surfaceView)
        Log.i(TAG, "Filament engine destroyed")
    }

    private fun scheduleNextFrame() {
        if (!isFrameScheduled && isResumed && !isDestroyed) {
            isFrameScheduled = true
            choreographer.postFrameCallback(frameCallback)
        }
    }

    companion object {
        private const val TAG = "FilamentViewport"
        private const val TARGET_FRAME_INTERVAL_NS = 30_000_000L // ~30 FPS pacing for low-RAM devices
        private const val DEFAULT_FOV_DEGREES = 45.0
        private const val NEAR_PLANE = 0.1
        private const val FAR_PLANE = 100.0
        private const val DEFAULT_CAMERA_Z = 4.0
        private const val MIN_CAMERA_Z = 1.8f
        private const val MAX_CAMERA_Z = 10.0f

        private val initialized = AtomicBoolean(false)

        private fun ensureFilamentInitialized() {
            if (initialized.compareAndSet(false, true)) {
                Utils.init()
            }
        }
    }
}
