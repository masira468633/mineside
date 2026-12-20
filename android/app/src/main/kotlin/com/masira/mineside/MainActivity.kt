package com.masira.mineside

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.masira.mineside.ui.ConnectedApp
import com.masira.mineside.ui.ConnectScreen
import com.masira.mineside.ui.theme.MineSideTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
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
