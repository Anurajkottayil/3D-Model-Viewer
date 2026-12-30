package com.infusory.modelviewer

import android.os.Bundle
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton

class MainActivity : AppCompatActivity() {

    private lateinit var modelCanvas: FrameLayout
    private lateinit var btnAddModel: MaterialButton

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        modelCanvas = findViewById(R.id.modelCanvas)
        btnAddModel = findViewById(R.id.btnAddModel)
    }
}
