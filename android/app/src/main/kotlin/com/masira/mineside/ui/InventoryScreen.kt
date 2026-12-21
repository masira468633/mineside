package com.masira.mineside.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.masira.mineside.MineSideViewModel
import com.masira.mineside.UiState
import com.masira.mineside.protocol.Messages
import com.masira.mineside.protocol.Protocol
import com.masira.mineside.ui.mc.DurabilityBar
import com.masira.mineside.ui.mc.ItemIcon
import com.masira.mineside.ui.mc.McAssets
import com.masira.mineside.ui.mc.McButton
import com.masira.mineside.ui.mc.McColors
import com.masira.mineside.ui.mc.McPanel
import com.masira.mineside.ui.mc.McSlot
import com.masira.mineside.ui.mc.McText

@Composable
fun InventoryScreen(state: UiState, vm: MineSideViewModel) {
    val inventory = state.inventory

    if (inventory == null || inventory.slots.size != Protocol.INVENTORY_SLOTS) {
        Box(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
            McPanel(title = "INVENTAIRE", modifier = Modifier.fillMaxWidth(), titlePx = 1.6f) {
                McText(
                    "Inventaire pas encore recu. Il est envoye des que le joueur est en jeu ; tu peux aussi forcer une synchronisation.",
                    px = 1.25f,
                    color = McColors.TextDim,
                    maxWidthDp = 700f,
                )
                Spacer(Modifier.height(8.dp))
                McButton("DEMANDER UNE SYNCHRONISATION", vm::requestSync, height = 26.dp, fontPx = 1.2f)
            }
        }
        return
    }

    var selectedIndex by remember { mutableStateOf<Int?>(null) }
    val slots = inventory.slots
    val hotbar = slots.subList(0, 9)
    val main = slots.subList(9, 36)
    val equipment = listOf(39, 38, 37, 36, 40).map { slots[it] }
    val equipmentLabels = listOf("TETE", "TORSE", "JAMBES", "PIEDS", "MAIN G.")

    val usedHotbar = hotbar.count { !it.empty }
    val usedMain = main.count { !it.empty }
    val totalItems = (hotbar + main).filter { !it.empty }.sumOf { it.count }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(
            modifier = Modifier
                .weight(1.3f)
                .fillMaxHeight()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            McPanel(
                title = "INVENTAIRE",
                modifier = Modifier.fillMaxWidth(),
                padding = 8.dp,
                titlePx = 1.55f,
                titleRight = {
                    McText(
                        "$totalItems OBJETS - ${usedHotbar + usedMain}/36 - SYNC #${inventory.syncId}",
                        px = 1.05f,
                        color = McColors.TextDim,
                    )
                },
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    main.chunked(9).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            row.forEach { slot ->
                                InvSlot(slot, selectedIndex == slot.index) { selectedIndex = slot.index }
                            }
                        }
                    }
                }
            }

            McPanel(
                title = "BARRE RAPIDE",
                modifier = Modifier.fillMaxWidth(),
                padding = 8.dp,
                titlePx = 1.45f,
                titleRight = { McText("$usedHotbar / 9", px = 1.05f, color = McColors.TextDim) },
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    hotbar.forEach { slot ->
                        InvSlot(slot, selectedIndex == slot.index) { selectedIndex = slot.index }
                    }
                }
            }

            McPanel(
                title = "ARMURE & MAIN SECONDAIRE",
                modifier = Modifier.fillMaxWidth(),
                padding = 8.dp,
                titlePx = 1.45f,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    equipment.forEachIndexed { i, slot ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            InvSlot(slot, selectedIndex == slot.index, size = 36.dp) {
                                selectedIndex = slot.index
                            }
                            Spacer(Modifier.height(2.dp))
                            McText(equipmentLabels[i], px = 0.9f, color = McColors.Yellow)
                        }
                    }
                }
            }
        }

        McPanel(
            title = "DETAIL",
            modifier = Modifier
                .weight(0.8f)
                .fillMaxHeight(),
            padding = 8.dp,
            titlePx = 1.45f,
        ) {
            val selected = selectedIndex?.let { slots.getOrNull(it) }
            if (selected == null) {
                McText(
                    "Touche un emplacement pour voir ses details.",
                    px = 1.15f,
                    color = McColors.TextDim,
                    maxWidthDp = 260f,
                )
            } else {
                ItemDetail(selected)
            }
        }
    }
}

/** Emplacement d'inventaire style Minecraft : slot.png, icône, quantité en bas à droite, durabilité en bas. */
@Composable
private fun InvSlot(
    slot: Messages.Slot,
    selected: Boolean,
    size: Dp = 34.dp,
    onSelect: () -> Unit,
) {
    val empty = slot.empty
    Box(
        Modifier
            .size(size)
            .clickable(enabled = !empty, onClick = onSelect),
    ) {
        McSlot(size = size) {
            if (!empty) {
                ItemIcon(slot.itemId, size * 0.82f)
                if (slot.count > 1) {
                    Box(
                        Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 2.dp, bottom = 1.dp),
                    ) {
                        McText(slot.count.toString(), px = 1.05f, color = Color.White)
                    }
                }
                if (slot.maxDamage > 0) {
                    val remaining = (slot.maxDamage - slot.damage).coerceAtLeast(0)
                    val frac = remaining.toFloat() / slot.maxDamage.toFloat()
                    DurabilityBar(
                        fraction = frac,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(horizontal = 3.dp, vertical = 3.dp),
                        height = 3.dp,
                    )
                }
            }
        }
        if (!empty && slot.enchanted) {
            Box(Modifier.matchParentSize().border(1.dp, McColors.Aqua.copy(alpha = 0.75f)))
        }
        if (selected) {
            Box(Modifier.matchParentSize().border(2.dp, McColors.Yellow))
        }
    }
}

@Composable
private fun ItemDetail(slot: Messages.Slot) {
    val custom = slot.customName
    val name = if (slot.hasCustomName && custom.isNotBlank()) custom else McAssets.itemName(slot.itemId)
    Row(verticalAlignment = Alignment.CenterVertically) {
        McSlot(size = 46.dp) {
            ItemIcon(slot.itemId, 38.dp)
        }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            McText(
                name,
                px = 1.45f,
                color = if (slot.enchanted) McColors.Aqua else McColors.Text,
                maxWidthDp = 210f,
            )
            Spacer(Modifier.height(2.dp))
            McText(slot.itemId, px = 0.95f, color = McColors.TextDim, maxWidthDp = 210f)
        }
    }
    Spacer(Modifier.height(8.dp))
    DetailRow("EMPLACEMENT", Protocol.slotLabel(slot.index))
    DetailRow("QUANTITE", slot.count.toString())
    if (slot.maxDamage > 0) {
        val remaining = (slot.maxDamage - slot.damage).coerceAtLeast(0)
        DetailRow("DURABILITE", "$remaining / ${slot.maxDamage} (${remaining * 100 / slot.maxDamage} %)")
        DurabilityBar(
            fraction = remaining.toFloat() / slot.maxDamage.toFloat(),
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 3.dp),
            height = 6.dp,
        )
    }
    DetailRow("ENCHANTE", if (slot.enchanted) "Oui" else "Non")
    if (slot.hasCustomName) {
        DetailRow("NOM PERSONNALISE", custom)
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        McText(label, px = 1.0f, color = McColors.Yellow)
        Spacer(Modifier.weight(1f))
        McText(value, px = 1.1f, color = McColors.Text, maxWidthDp = 200f)
    }
}
