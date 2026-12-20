package com.masira.mineside.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.masira.mineside.MineSideViewModel
import com.masira.mineside.UiState
import com.masira.mineside.protocol.Messages
import com.masira.mineside.protocol.Protocol

@Composable
fun InventoryScreen(state: UiState, vm: MineSideViewModel) {
    var selected by remember { mutableStateOf<Messages.Slot?>(null) }
    val inventory = state.inventory

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (inventory == null || inventory.slots.size != Protocol.INVENTORY_SLOTS) {
            SectionCard("Inventaire") {
                Text(
                    "Inventaire pas encore reçu. Il est envoyé dès que le joueur est en jeu ; tu peux aussi forcer une synchronisation.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                OutlinedButton(onClick = vm::requestSync, shape = RoundedCornerShape(12.dp)) {
                    Text("Demander une synchronisation")
                }
            }
            Spacer(Modifier.height(8.dp))
            return@Column
        }

        val slots = inventory.slots
        val hotbar = slots.subList(0, 9)
        val main = slots.subList(9, 36)
        val equipment = listOf(39, 38, 37, 36, 40).map { slots[it] }

        val usedHotbar = hotbar.count { !it.empty }
        val usedMain = main.count { !it.empty }
        val totalItems = (hotbar + main).filter { !it.empty }.sumOf { it.count }

        SectionCard("Résumé") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text("$totalItems objets", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text(
                        "${usedHotbar + usedMain} / 36 emplacements utilisés",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    "sync #${inventory.syncId}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        SectionCard("Barre rapide · $usedHotbar / 9") {
            SlotGrid(hotbar, badge = { (it.index + 1).toString() }) { selected = it }
        }

        SectionCard("Inventaire · $usedMain / 27") {
            SlotGrid(main, badge = { (it.index - 8).toString() }) { selected = it }
        }

        SectionCard("Armure & main secondaire") {
            SlotGrid(
                equipment,
                badge = { slot ->
                    when (slot.index) {
                        39 -> "Tête"
                        38 -> "Plastron"
                        37 -> "Jambes"
                        36 -> "Pieds"
                        40 -> "Main sec."
                        else -> slot.index.toString()
                    }
                },
            ) { selected = it }
        }

        Spacer(Modifier.height(8.dp))
    }

    selected?.let { slot ->
        SlotDialog(slot, onDismiss = { selected = null })
    }
}

@Composable
private fun SlotGrid(
    slots: List<Messages.Slot>,
    badge: (Messages.Slot) -> String,
    onSelect: (Messages.Slot) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        slots.chunked(3).forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                row.forEach { slot ->
                    SlotCard(
                        slot = slot,
                        badge = badge(slot),
                        modifier = Modifier.weight(1f),
                        onClick = { onSelect(slot) },
                    )
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun SlotCard(
    slot: Messages.Slot,
    badge: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val empty = slot.empty
    val borderColor = if (slot.enchanted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    Surface(
        onClick = onClick,
        enabled = !empty,
        shape = RoundedCornerShape(14.dp),
        color = if (empty) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier.height(98.dp),
    ) {
        if (empty) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    badge,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        badge,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontFamily = FontFamily.Monospace,
                    )
                    when {
                        slot.count > 1 -> Text(
                            "×${slot.count}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        slot.enchanted -> Text("✦", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                }
                Spacer(Modifier.weight(1f))
                Text(
                    slot.customName.ifBlank { prettifyId(slot.itemId) },
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    lineHeight = 15.sp,
                )
                if (slot.maxDamage > 0) {
                    Spacer(Modifier.height(4.dp))
                    val remaining = (slot.maxDamage - slot.damage).coerceAtLeast(0)
                    val fraction = remaining / slot.maxDamage.toFloat()
                    LinearProgressIndicator(
                        progress = { fraction.coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp),
                        color = when {
                            fraction > 0.5f -> MaterialTheme.colorScheme.primary
                            fraction > 0.2f -> MaterialTheme.colorScheme.tertiary
                            else -> MaterialTheme.colorScheme.error
                        },
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        strokeCap = StrokeCap.Round,
                    )
                }
            }
        }
    }
}

@Composable
private fun SlotDialog(slot: Messages.Slot, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Fermer") }
        },
        title = { Text(slot.customName.ifBlank { prettifyId(slot.itemId) }) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    slot.itemId,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                InfoRow("Emplacement", Protocol.slotLabel(slot.index))
                InfoRow("Quantité", slot.count.toString())
                if (slot.maxDamage > 0) {
                    val remaining = (slot.maxDamage - slot.damage).coerceAtLeast(0)
                    InfoRow("Durabilité", "$remaining / ${slot.maxDamage} (${remaining * 100 / slot.maxDamage} %)")
                    LinearProgressIndicator(
                        progress = { (remaining / slot.maxDamage.toFloat()).coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp),
                        strokeCap = StrokeCap.Round,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    )
                }
                InfoRow("Enchanté", if (slot.enchanted) "Oui" else "Non")
                if (slot.hasCustomName) {
                    InfoRow("Nom personnalisé", slot.customName)
                }
            }
        },
    )
}
