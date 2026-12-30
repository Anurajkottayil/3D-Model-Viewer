package com.infusory.modelviewer

import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.infusory.modelviewer.glb.GlbAssetLoader
import com.infusory.modelviewer.model.MultiModelSceneManager
import com.infusory.modelviewer.rendering.FilamentViewportController
import com.infusory.modelviewer.ui.ModelGestureController
import com.infusory.modelviewer.ui.PropertyLabelOverlayView
import com.infusory.modelviewer.ui.SelectionOverlayView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var rootLayout: LinearLayout
    private lateinit var topBar: LinearLayout
    private lateinit var modelCanvas: FrameLayout
    private lateinit var btnAddModel: MaterialButton
    private lateinit var btnToggleLabels: MaterialButton
    private lateinit var modelStripScroll: HorizontalScrollView
    private lateinit var chipGroupModels: ChipGroup
    private lateinit var selectionOverlay: SelectionOverlayView
    private lateinit var propertyLabelOverlay: PropertyLabelOverlayView

    private var labelsVisible = true

    private var viewportController: FilamentViewportController? = null
    private var sceneManager: MultiModelSceneManager? = null
    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            @Suppress("DEPRECATION")
            window.statusBarColor = Color.TRANSPARENT
            @Suppress("DEPRECATION")
            window.navigationBarColor = Color.TRANSPARENT
        }
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        setContentView(R.layout.activity_main)

        rootLayout = findViewById(R.id.rootLayout)
        topBar = findViewById(R.id.topBar)
        modelCanvas = findViewById(R.id.modelCanvas)
        btnAddModel = findViewById(R.id.btnAddModel)
        btnToggleLabels = findViewById(R.id.btnToggleLabels)
        modelStripScroll = findViewById(R.id.modelStripScroll)
        chipGroupModels = findViewById(R.id.chipGroupModels)
        selectionOverlay = findViewById(R.id.selectionOverlay)
        propertyLabelOverlay = findViewById(R.id.propertyLabelOverlay)

        applySafeAreaInsets()

        val controller = FilamentViewportController(this, modelCanvas)
        viewportController = controller

        val loader = GlbAssetLoader(applicationContext, controller.engine)
        val manager = MultiModelSceneManager(controller.engine, controller.scene, loader)
        sceneManager = manager

        val gestureController = ModelGestureController(
            context = this,
            viewportController = controller,
            sceneManager = manager,
            onSelectionOrTransformChanged = { syncSelectionAndOverlay() }
        )
        controller.setTouchListener(gestureController)

        btnAddModel.setOnClickListener { showModelSelectionDialog() }
        btnToggleLabels.setOnClickListener { togglePropertyLabels() }
    }

    private fun applySafeAreaInsets() {
        val topOrigLeft = topBar.paddingLeft
        val topOrigTop = topBar.paddingTop
        val topOrigRight = topBar.paddingRight
        val topOrigBottom = topBar.paddingBottom

        val stripOrigLeft = modelStripScroll.paddingLeft
        val stripOrigTop = modelStripScroll.paddingTop
        val stripOrigRight = modelStripScroll.paddingRight
        val stripOrigBottom = modelStripScroll.paddingBottom

        ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { _, insets ->
            val topSafe = insets.getInsets(
                WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout()
            )
            topBar.setPadding(
                topOrigLeft + topSafe.left,
                topOrigTop + topSafe.top,
                topOrigRight + topSafe.right,
                topOrigBottom
            )

            val bottomSafe = insets.getInsets(
                WindowInsetsCompat.Type.navigationBars() or WindowInsetsCompat.Type.displayCutout()
            )
            modelStripScroll.setPadding(
                stripOrigLeft + bottomSafe.left,
                stripOrigTop,
                stripOrigRight + bottomSafe.right,
                stripOrigBottom + bottomSafe.bottom
            )
            propertyLabelOverlay.setBottomInsetPx(bottomSafe.bottom.toFloat())
            WindowInsetsCompat.CONSUMED
        }
        ViewCompat.requestApplyInsets(rootLayout)
    }

    private fun togglePropertyLabels() {
        labelsVisible = !labelsVisible
        btnToggleLabels.setText(if (labelsVisible) R.string.labels_on else R.string.labels_off)
        propertyLabelOverlay.visibility = if (labelsVisible) View.VISIBLE else View.GONE
        if (labelsVisible) {
            syncSelectionAndOverlay()
        }
    }

    override fun onResume() {
        super.onResume()
        viewportController?.start()
    }

    override fun onPause() {
        viewportController?.stop()
        super.onPause()
    }

    override fun onDestroy() {
        uiScope.cancel()
        sceneManager?.destroy()
        sceneManager = null
        viewportController?.destroy()
        viewportController = null
        super.onDestroy()
    }

    private fun showModelSelectionDialog() {
        val manager = sceneManager ?: return
        if (!manager.canAddMore()) {
            Toast.makeText(
                this,
                getString(R.string.max_models_reached, MultiModelSceneManager.MAX_MODELS),
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        val available = manager.availableAssetFiles()
        if (available.isEmpty()) return

        val labels = available.map { it.substringBeforeLast('.') }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle(
                getString(
                    R.string.select_model_title,
                    manager.count,
                    MultiModelSceneManager.MAX_MODELS
                )
            )
            .setItems(labels) { _, which ->
                loadSelectedModel(available[which])
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun loadSelectedModel(fileName: String) {
        val manager = sceneManager ?: return
        btnAddModel.isEnabled = false
        uiScope.launch {
            val result = manager.addModel(fileName)
            btnAddModel.isEnabled = true
            result.onFailure {
                Toast.makeText(
                    this@MainActivity,
                    getString(R.string.model_load_failed, fileName),
                    Toast.LENGTH_SHORT
                ).show()
            }
            refreshModelStrip()
            syncSelectionAndOverlay()
        }
    }

    private fun syncSelectionAndOverlay() {
        val manager = sceneManager ?: return
        val controller = viewportController ?: return
        controller.requestRender(2)
        val selected = manager.selectedModel()
        selectionOverlay.updateSelection(selected, controller.cameraDistance, controller.fovDegrees)
        if (labelsVisible) {
            propertyLabelOverlay.updateLabels(
                manager.activeModels,
                controller.cameraDistance,
                controller.fovDegrees
            )
        }

        val models = manager.activeModels
        for (i in 0 until chipGroupModels.childCount) {
            val chip = chipGroupModels.getChildAt(i) as? Chip ?: continue
            val model = models.getOrNull(i)
            val shouldBeChecked = model != null && model.isSelected
            if (chip.isChecked != shouldBeChecked) {
                chip.isChecked = shouldBeChecked
            }
        }
    }

    private fun refreshModelStrip() {
        val manager = sceneManager ?: return
        val models = manager.activeModels
        chipGroupModels.removeAllViews()
        modelStripScroll.visibility = if (models.isEmpty()) View.GONE else View.VISIBLE

        for (model in models) {
            val chip = Chip(this).apply {
                text = "${model.displayName} (${model.metadata.properties.size})"
                isCheckable = true
                isChecked = model.isSelected
                isCloseIconVisible = true
                setOnClickListener {
                    manager.selectModel(model.id)
                    syncSelectionAndOverlay()
                }
                setOnCloseIconClickListener {
                    manager.removeModel(model.id)
                    refreshModelStrip()
                    syncSelectionAndOverlay()
                }
            }
            chipGroupModels.addView(chip)
        }
    }
}
