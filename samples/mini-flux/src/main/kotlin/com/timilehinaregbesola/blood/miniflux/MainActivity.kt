package com.timilehinaregbesola.blood.miniflux

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

class MainActivity : ComponentActivity() {
    private val model by viewModels<FluxViewModel>()
    private lateinit var surface: FluxSurface

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        surface = FluxSurface(this, model.state, ::onEvent)
        val bars = WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        setContent {
            val state = model.state
            LaunchedEffect(state.fullscreen) {
                val systemBars = WindowInsetsCompat.Type.systemBars()
                if (state.fullscreen) bars.hide(systemBars) else bars.show(systemBars)
            }
            FluxScreen(state, surface.supportsMotion, ::onEvent) {
                AndroidView(factory = { surface }, modifier = Modifier.fillMaxSize())
            }
        }
    }

    private fun onEvent(event: FluxEvent) {
        model.onEvent(event)
        if (event == FluxEvent.Retry) recreate() else surface.render(model.state)
    }

    override fun onResume() {
        super.onResume()
        surface.onResume()
    }

    override fun onPause() {
        surface.onPause()
        super.onPause()
    }
}
