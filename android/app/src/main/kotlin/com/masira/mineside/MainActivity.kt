package com.masira.mineside

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.masira.mineside.ui.ConnectedApp
import com.masira.mineside.ui.ConnectScreen
import com.masira.mineside.ui.mc.McAssets
import com.masira.mineside.ui.theme.MineSideTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        McAssets.init(applicationContext)
        com.masira.mineside.map.MapTextures.init(applicationContext)
        setContent {
            MineSideTheme {
                val vm: MineSideViewModel = viewModel()
                val state by vm.state.collectAsStateWithLifecycle()
                if (state.connected) {
                    ConnectedApp(state, vm)
                } else {
                    ConnectScreen(state, vm)
                }
            }
        }
    }
}
