package com.masira.mineside.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.masira.mineside.MineSideViewModel
import com.masira.mineside.UiState
import com.masira.mineside.ui.mc.McAssets
import com.masira.mineside.ui.mc.McButton
import com.masira.mineside.ui.mc.McColors
import com.masira.mineside.ui.mc.McPanel
import com.masira.mineside.ui.mc.McText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun ConnectedApp(state: UiState, vm: MineSideViewModel) {
    // 0 = compagnon paysage, 1 = carte complète, 2 = inventaire
    var screen by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { McAssets.warmup() }
        vm.setMapActive(true)
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(McColors.Background)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        when (screen) {
            0 -> CompanionScreen(
                state = state,
                vm = vm,
                onOpenMap = { screen = 1 },
                onOpenInventory = { screen = 2 },
            )
            1 -> Column(Modifier.fillMaxSize()) {
                SubHeader("CARTE", onBack = { screen = 0 })
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    MapScreen(state, vm)
                }
            }
            else -> Column(Modifier.fillMaxSize()) {
                SubHeader("INVENTAIRE", onBack = { screen = 0 })
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    InventoryScreen(state, vm)
                }
            }
        }
        state.error?.let { msg ->
            McErrorBanner(
                text = msg,
                onDismiss = vm::clearError,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 34.dp),
            )
        }
    }
}

@Composable
private fun SubHeader(title: String, onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        McButton("RETOUR", onBack, height = 22.dp)
        Spacer(Modifier.width(8.dp))
        McText(title, px = 1.6f, color = McColors.Gold)
    }
}

@Composable
private fun McErrorBanner(text: String, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    McPanel(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        padding = 6.dp,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            McText(
                text = text,
                px = 1.35f,
                color = McColors.Red,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            McButton("OK", onDismiss, height = 22.dp)
        }
    }
}
