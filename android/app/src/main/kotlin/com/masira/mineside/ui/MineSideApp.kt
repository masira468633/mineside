package com.masira.mineside.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.masira.mineside.MineSideViewModel
import com.masira.mineside.UiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectedApp(state: UiState, vm: MineSideViewModel) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("MineSide", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            state.world?.worldName?.takeIf { it.isNotBlank() } ?: state.deviceName,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                actions = {
                    TextButton(onClick = vm::requestSync) { Text("Sync") }
                    TextButton(onClick = vm::disconnect) { Text("Quitter", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                },
            )
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                NavigationBarItem(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    icon = { Text("⌂", style = MaterialTheme.typography.titleMedium) },
                    label = { Text("Tableau de bord") },
                )
                NavigationBarItem(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    icon = { Text("▤", style = MaterialTheme.typography.titleMedium) },
                    label = { Text("Inventaire") },
                )
                NavigationBarItem(
                    selected = tab == 2,
                    onClick = { tab = 2 },
                    icon = { Text("🗺", style = MaterialTheme.typography.titleMedium) },
                    label = { Text("Carte") },
                )
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
        ) {
            state.error?.let { msg ->
                Banner(
                    text = msg,
                    error = true,
                    modifier = Modifier
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .fillMaxWidth(),
                    onDismiss = vm::clearError,
                )
            }
            if (tab == 0) {
                DashboardScreen(state, vm)
            } else if (tab == 1) {
                InventoryScreen(state, vm)
            } else {
                MapScreen(state, vm)
            }
        }
    }
    LaunchedEffect(tab) {
        vm.setMapActive(tab == 2)
    }
}
