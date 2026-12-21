package com.masira.mineside.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.masira.mineside.MineSideViewModel
import com.masira.mineside.PlayerUi
import com.masira.mineside.UiState
import com.masira.mineside.WorldUi
import com.masira.mineside.protocol.Protocol
import kotlinx.coroutines.delay

@Composable
fun DashboardScreen(state: UiState, vm: MineSideViewModel) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            now = System.currentTimeMillis()
        }
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val world = state.world
        val player = state.player
        if (world == null && player == null) {
            SectionCard("En attente") {
                Text(
                    "Aucune donnée de jeu pour l'instant. Lance une partie (ou rejoins un serveur) sur le PC : le tableau de bord se remplit dès que le joueur est en jeu.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                OutlinedButton(onClick = vm::requestSync, shape = RoundedCornerShape(12.dp)) {
                    Text("Demander une synchronisation")
                }
            }
        }
        if (world != null) WorldCard(world)
        if (player != null) PlayerCard(player)
        ConnectionCard(state, vm, now)
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun WorldCard(world: WorldUi) {
    SectionCard("Monde") {
        Text(
            world.worldName.ifBlank { "Monde sans nom" },
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
        )
        if (world.serverAddress.isNotBlank()) {
            Text(
                "Serveur multijoueur · ${world.serverAddress}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
            )
        } else {
            Text(
                "Partie locale (solo)",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(8.dp))
        InfoRow("Dimension", dimensionLabel(world.dimension))
        InfoRow("Biome", prettifyId(world.biome))
        InfoRow("Heure du monde", "${worldTimeLabel(world.dayTime)} · jour ${dayCount(world.dayTime)}")
        InfoRow("Météo", weatherLabel(world.flags))
        InfoRow("Difficulté", difficultyLabel(world.difficulty))
        InfoRow("Niveau de la mer", "Y ${world.seaLevel}")
        InfoRow("Graine", if (world.seed != 0L) world.seed.toString() else "—", mono = true)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlayerCard(player: PlayerUi) {
    val healthColor = if (player.health / player.maxHealth.coerceAtLeast(1f) <= 0.3f) MaterialTheme.colorScheme.error else Color(0xFFEF4444)
    SectionCard("Joueur") {
        Row(verticalAlignment = Alignment.Bottom) {
            Text("Position", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(12.dp))
            Text(
                "X ${oneDecimal(player.x)}  Y ${oneDecimal(player.y)}  Z ${oneDecimal(player.z)}",
                style = MaterialTheme.typography.titleMedium,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(Modifier.height(4.dp))
        InfoRow(
            "Orientation",
            "${directionLabel(player.yaw)} · lacet ${oneDecimal(player.yaw)}° · tangage ${oneDecimal(player.pitch)}°",
        )

        val flags = playerFlagLabels(player.flags)
        if (flags.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                flags.forEach { Chip(it) }
            }
        }

        Spacer(Modifier.height(12.dp))
        StatBar(
            label = "Santé",
            value = "${oneDecimal(player.health)} / ${oneDecimal(player.maxHealth)}" +
                if (player.absorption > 0f) "  (+${oneDecimal(player.absorption)} absorption)" else "",
            fraction = if (player.maxHealth > 0f) player.health / player.maxHealth else 0f,
            color = healthColor,
        )
        StatBar(
            label = "Faim",
            value = "${player.food} / 20  · saturation ${oneDecimal(player.saturation)}",
            fraction = player.food / 20f,
            color = Color(0xFFF59E0B),
        )
        StatBar(
            label = "Armure",
            value = "${player.armor} / 20",
            fraction = player.armor / 20f,
            color = Color(0xFF94A3B8),
        )
        StatBar(
            label = "Expérience",
            value = "Niveau ${player.xpLevel}  · ${(player.xpProgress * 100).toInt()} %",
            fraction = player.xpProgress,
            color = Color(0xFF22C55E),
        )
        if (player.air < 300) {
            StatBar(
                label = "Respiration",
                value = "${oneDecimal(player.air / 30f)} / 10",
                fraction = player.air / 300f,
                color = Color(0xFF38BDF8),
            )
        }

        if (player.effects.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text("Effets actifs", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                player.effects.forEach { e ->
                    Chip("${prettifyId(e.id)} ${roman(e.amplifier + 1)} · ${formatDurationTicks(e.durationTicks)}")
                }
            }
        }
    }
}

@Composable
private fun StatBar(label: String, value: String, fraction: Float, color: Color) {
    Column(modifier = Modifier.padding(vertical = 5.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        }
        Spacer(Modifier.height(4.dp))
        LinearProgressIndicator(
            progress = { fraction.coerceIn(0f, 1f) },
            modifier = Modifier
                .fillMaxWidth()
                .height(7.dp),
            color = color,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            strokeCap = androidx.compose.ui.graphics.StrokeCap.Round,
        )
    }
}

@Composable
private fun ConnectionCard(state: UiState, vm: MineSideViewModel, now: Long) {
    SectionCard("Connexion") {
        InfoRow("Liaison", "${state.transport.label} · ${state.host}:${state.port}", mono = true)
        InfoRow("Latence", state.rttMs?.let { "$it ms" } ?: "—")
        InfoRow("Mod PC", "v${state.serverVersion ?: "?"} · protocole ${state.protocolVersion}")
        val caps = buildList {
            if (state.capabilities and Protocol.CAP_INVENTORY != 0) add("inventaire")
            if (state.capabilities and Protocol.CAP_MAP != 0) add("carte")
            if (state.capabilities and Protocol.CAP_EVENTS != 0) add("événements")
        }
        InfoRow("Capacités", caps.joinToString(", ").ifBlank { "—" })
        InfoRow("Téléphone", state.deviceName)
        InfoRow(
            "Dernière donnée",
            if (state.lastDataAtMs == 0L) "en attente…"
            else "il y a ${((now - state.lastDataAtMs).coerceAtLeast(0L) / 1000L)} s",
        )
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = vm::forgetPairing,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Oublier cet appareil et se déconnecter") }
    }
}
