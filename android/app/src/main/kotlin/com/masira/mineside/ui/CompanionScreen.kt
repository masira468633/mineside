package com.masira.mineside.ui

import android.graphics.Paint as AndroidPaint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.masira.mineside.MineSideViewModel
import com.masira.mineside.PlayerUi
import com.masira.mineside.UiState
import com.masira.mineside.WorldUi
import com.masira.mineside.map.ChunkTile
import com.masira.mineside.map.MapUi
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
import java.util.Locale
import java.util.WeakHashMap
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

private const val SLOT_FEET = 36
private const val SLOT_LEGS = 37
private const val SLOT_CHEST = 38
private const val SLOT_HEAD = 39
private const val SLOT_OFFHAND = 40

/** Écran compagnon paysage : coordonnées + HUD + armure + main gauche à gauche, mini-carte carrée à droite. */
@Composable
fun CompanionScreen(
    state: UiState,
    vm: MineSideViewModel,
    onOpenMap: () -> Unit,
    onOpenInventory: () -> Unit,
) {
    val map by vm.mapState.collectAsStateWithLifecycle()
    val player = state.player
    val world = state.world
    val slots = state.inventory?.slots

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        CompanionHeader(state, vm, onOpenMap, onOpenInventory)
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                CoordinatesPanel(player, world)
                HudPanel(player)
                ArmorPanel(slots, player?.armor ?: 0)
                OffhandPanel(slots)
            }
            MinimapPanel(
                map, player, vm, onOpenMap,
                Modifier
                    .fillMaxHeight(map.appearance.minimapSize.coerceIn(0.7f, 1f))
                    .aspectRatio(1f),
            )
        }
    }
}

@Composable
private fun CompanionHeader(
    state: UiState,
    vm: MineSideViewModel,
    onOpenMap: () -> Unit,
    onOpenInventory: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(28.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        McText("MINESIDE", px = 2.0f, color = McColors.Gold)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.size(7.dp).background(McColors.Green))
        Spacer(Modifier.width(5.dp))
        McText("EN LIGNE", px = 1.3f, color = McColors.Green)
        val info = buildString {
            append(" - ").append(state.transport.label.uppercase(Locale.ROOT))
            state.rttMs?.let { append(" - ").append(it).append(" MS") }
        }
        McText(info, px = 1.3f, color = McColors.TextDim)
        Spacer(Modifier.weight(1f))
        McButton("CARTE", onOpenMap, height = 26.dp)
        Spacer(Modifier.width(5.dp))
        McButton("SAC", onOpenInventory, height = 26.dp)
        Spacer(Modifier.width(5.dp))
        McButton("SYNC", vm::requestSync, height = 26.dp)
        Spacer(Modifier.width(5.dp))
        McButton("QUITTER", vm::disconnect, height = 26.dp)
    }
}

@Composable
private fun CoordinatesPanel(player: PlayerUi?, world: WorldUi?) {
    McPanel(
        title = "COORDONNEES",
        modifier = Modifier.fillMaxWidth(),
        padding = 8.dp,
        titlePx = 1.45f,
        titleRight = {
            if (player != null) {
                McText("FACE ${directionLabel(player.yaw).uppercase(Locale.ROOT)}", px = 1.2f, color = McColors.TextDim)
            }
        },
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CoordBox("X", player?.let { oneDecimal(it.x) } ?: "-", Modifier.weight(1f))
            CoordBox("Y", player?.let { oneDecimal(it.y) } ?: "-", Modifier.weight(1f))
            CoordBox("Z", player?.let { oneDecimal(it.z) } ?: "-", Modifier.weight(1f))
        }
        Spacer(Modifier.height(5.dp))
        val info = if (world == null) {
            "En attente du monde..."
        } else {
            buildString {
                append(dimensionLabel(world.dimension)).append(" - ")
                append(prettifyId(world.biome)).append(" - ")
                append("J").append(dayCount(world.dayTime)).append(" ").append(worldTimeLabel(world.dayTime))
                append(" - ").append(weatherLabel(world.flags))
                append(" - ").append(difficultyLabel(world.difficulty))
            }
        }
        McText(info, px = 1.2f, color = McColors.TextDim, maxWidthDp = 520f)
    }
}

@Composable
private fun CoordBox(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .background(Color(0x66000000))
            .padding(horizontal = 7.dp, vertical = 4.dp),
    ) {
        McText(label, px = 1.15f, color = McColors.Yellow)
        McText(value, px = 2.0f, color = McColors.Text)
    }
}

@Composable
private fun HudPanel(player: PlayerUi?) {
    McPanel(modifier = Modifier.fillMaxWidth(), padding = 8.dp) {
        if (player == null) {
            McText("EN ATTENTE DE JEU...", px = 1.35f, color = McColors.TextDim)
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                val health = player.health.roundToInt().coerceIn(0, 20)
                val absorption = player.absorption.roundToInt()
                HudRow(
                    kind = "armor",
                    units = player.armor.coerceIn(0, 20),
                    label = "ARMURE",
                    value = "${player.armor.coerceIn(0, 20)}/20",
                    color = McColors.Text,
                )
                HudRow(
                    kind = "heart",
                    units = health,
                    label = "VIE",
                    value = if (absorption > 0) "$health/${player.maxHealth.roundToInt()} (+$absorption)" else "$health/${player.maxHealth.roundToInt()}",
                    color = McColors.Red,
                )
                HudRow(
                    kind = "food",
                    units = player.food.coerceIn(0, 20),
                    label = "FAIM",
                    value = "${player.food.coerceIn(0, 20)}/20",
                    color = McColors.Gold,
                )
            }
        }
    }
}

@Composable
private fun HudRow(kind: String, units: Int, label: String, value: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        HudGroup(kind, units, iconSize = 15.dp)
        Spacer(Modifier.width(8.dp))
        McText("$label $value", px = 1.2f, color = color)
    }
}

@Composable
private fun HudGroup(kind: String, units: Int, iconSize: Dp = 15.dp) {
    val full = remember(kind) { McAssets.gui("${kind}_full") } ?: return
    val half = remember(kind) { McAssets.gui("${kind}_half") } ?: full
    val empty = remember(kind) { McAssets.gui("${kind}_empty") } ?: return
    val fullImg = remember(full) { full.asImageBitmap() }
    val halfImg = remember(half) { half.asImageBitmap() }
    val emptyImg = remember(empty) { empty.asImageBitmap() }
    Row(modifier = Modifier.height(iconSize), verticalAlignment = Alignment.CenterVertically) {
        for (i in 0 until 10) {
            val threshold = (i + 1) * 2
            val img = when {
                units >= threshold -> fullImg
                units >= threshold - 1 -> halfImg
                else -> emptyImg
            }
            Image(
                bitmap = img,
                contentDescription = null,
                modifier = Modifier.size(iconSize),
                filterQuality = FilterQuality.None,
            )
        }
    }
}

@Composable
private fun ArmorPanel(slots: List<Messages.Slot>?, armorPoints: Int) {
    McPanel(
        title = "ARMURE",
        modifier = Modifier.fillMaxWidth(),
        padding = 8.dp,
        titlePx = 1.45f,
        titleRight = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val armorIcon = remember { McAssets.gui("armor_full") }
                if (armorIcon != null) {
                    Image(
                        bitmap = armorIcon.asImageBitmap(),
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        filterQuality = FilterQuality.None,
                    )
                    Spacer(Modifier.width(4.dp))
                }
                McText("$armorPoints POINTS", px = 1.25f, color = McColors.Text)
            }
        },
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ArmorCell(slots?.getOrNull(SLOT_HEAD), "TETE", Modifier.weight(1f))
            ArmorCell(slots?.getOrNull(SLOT_CHEST), "TORSE", Modifier.weight(1f))
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ArmorCell(slots?.getOrNull(SLOT_LEGS), "JAMBES", Modifier.weight(1f))
            ArmorCell(slots?.getOrNull(SLOT_FEET), "PIEDS", Modifier.weight(1f))
        }
    }
}

@Composable
private fun ArmorCell(slot: Messages.Slot?, label: String, modifier: Modifier = Modifier) {
    val empty = slot == null || slot.empty
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        McSlot(size = 42.dp) {
            if (!empty && slot != null) ItemIcon(slot.itemId, 34.dp)
        }
        Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                McText(label, px = 1.05f, color = McColors.Yellow)
                Spacer(Modifier.width(5.dp))
                McText(
                    text = if (empty || slot == null) "VIDE" else itemDisplayName(slot),
                    px = 1.28f,
                    color = if (empty) McColors.TextDim else McColors.Text,
                )
            }
            Spacer(Modifier.height(3.dp))
            SlotDurabilityRow(slot, empty)
        }
    }
}

@Composable
private fun OffhandPanel(slots: List<Messages.Slot>?) {
    val slot = slots?.getOrNull(SLOT_OFFHAND)
    val empty = slot == null || slot.empty
    McPanel(title = "MAIN GAUCHE", modifier = Modifier.fillMaxWidth(), padding = 8.dp, titlePx = 1.45f) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            McSlot(size = 42.dp) {
                if (!empty && slot != null) ItemIcon(slot.itemId, 34.dp)
            }
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    McText(
                        text = if (empty || slot == null) "VIDE" else itemDisplayName(slot),
                        px = 1.5f,
                        color = if (empty) McColors.TextDim else McColors.Text,
                        maxWidthDp = 300f,
                    )
                    if (!empty && slot != null && slot.count > 1) {
                        Spacer(Modifier.width(6.dp))
                        McText("x${slot.count}", px = 1.25f, color = McColors.Yellow)
                    }
                }
                Spacer(Modifier.height(4.dp))
                if (empty) {
                    McText("Rien dans la main gauche", px = 1.2f, color = McColors.TextDim)
                } else {
                    SlotDurabilityRow(slot, false, Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun itemDisplayName(slot: Messages.Slot): String {
    val custom = slot.customName
    return if (slot.hasCustomName && custom.isNotBlank()) custom else McAssets.itemName(slot.itemId)
}

@Composable
private fun SlotDurabilityRow(
    slot: Messages.Slot?,
    empty: Boolean,
    modifier: Modifier = Modifier,
) {
    if (empty || slot == null) {
        McText("-", px = 1.2f, color = McColors.TextDim, modifier = modifier)
        return
    }
    val max = slot.maxDamage
    if (max > 0) {
        val remaining = (max - slot.damage).coerceAtLeast(0)
        val frac = remaining.toFloat() / max.toFloat()
        val color = when {
            frac > 0.5f -> McColors.Green
            frac > 0.25f -> McColors.Yellow
            else -> McColors.Red
        }
        Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            DurabilityBar(frac, Modifier.weight(1f), height = 6.dp)
            Spacer(Modifier.width(6.dp))
            McText("$remaining/$max", px = 1.15f, color = color)
        }
    } else if (slot.count > 1) {
        McText("x${slot.count}", px = 1.2f, color = McColors.TextDim, modifier = modifier)
    } else {
        McText("-", px = 1.2f, color = McColors.TextDim, modifier = modifier)
    }
}

@Composable
private fun MinimapPanel(
    map: MapUi,
    player: PlayerUi?,
    vm: MineSideViewModel,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cave = map.mode == Protocol.MAP_KIND_CAVE
    val app = map.appearance
    val shape = if (app.round) CircleShape else RoundedCornerShape(4.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(Color(0xFF07090C))
            .border(2.dp, Color(app.frameColorArgb), shape)
            .clickable(onClick = onOpen),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawRect(Color(0xFF07090C))
        }

        MinimapCanvas(
            map = map,
            player = player,
            modifier = Modifier
                .fillMaxSize()
                .padding(4.dp)
                .clipToBounds(),
        )

        // Mode de carte : clic pour basculer surface -> grotte -> auto.
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 7.dp, top = 7.dp)
                .background(Color(0xAA000000))
                .clickable {
                    val next = when (map.requestedMode) {
                        Protocol.MAP_KIND_SURFACE -> Protocol.MAP_KIND_CAVE
                        Protocol.MAP_KIND_CAVE -> Protocol.MAP_KIND_AUTO
                        else -> Protocol.MAP_KIND_SURFACE
                    }
                    vm.setMapMode(next)
                }
                .padding(horizontal = 4.dp, vertical = 2.dp),
        ) {
            val label = buildString {
                if (map.requestedMode == Protocol.MAP_KIND_AUTO) append("AUTO ")
                if (cave) {
                    append("GROTTE Y${map.sliceY}")
                } else {
                    append("SURFACE")
                }
            }
            McText(label, px = 1.0f, color = if (cave) McColors.Yellow else McColors.Aqua)
        }

        // Indicateur direct + nombre d'entités.
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(end = 7.dp, top = 7.dp)
                .background(Color(0xAA000000))
                .padding(horizontal = 4.dp, vertical = 2.dp),
        ) {
            val status = buildString {
                if (map.live.isNotEmpty()) append("LIVE ")
                if (map.entitiesEnabled) append("E:").append(map.entities.size)
            }
            McText(
                status.trim(),
                px = 1.0f,
                color = if (map.live.isNotEmpty()) McColors.Green else McColors.TextDim,
            )
        }

        if (player == null) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .background(Color(0xBB000000))
                    .padding(horizontal = 8.dp, vertical = 5.dp),
            ) {
                McText("EN ATTENTE DE JEU", px = 1.3f, color = McColors.TextDim)
            }
        } else if (map.chunks.isEmpty()) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .background(Color(0xBB000000))
                    .padding(horizontal = 8.dp, vertical = 5.dp),
            ) {
                McText(if (cave) "GROTTE EN ATTENTE..." else "CARTE EN ATTENTE...", px = 1.3f, color = McColors.TextDim)
            }
        }

        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 7.dp, bottom = 6.dp)
                .background(Color(0x99000000))
                .padding(horizontal = 3.dp, vertical = 1.dp),
        ) {
            McText("${map.chunks.size} CHUNKS - OUVRIR", px = 1.0f, color = McColors.TextDim)
        }
    }
}

@Composable
private fun MinimapCanvas(map: MapUi, player: PlayerUi?, modifier: Modifier = Modifier) {
    val bitmapCache = remember { WeakHashMap<ChunkTile, ImageBitmap>() }
    val iconCache = remember { HashMap<String, ImageBitmap?>() }
    val styleFilter = remember(map.appearance.style) { mapStyleFilter(map.appearance.style) }
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        val p = player ?: return@Canvas
        val app = map.appearance
        val ppb = minOf(w, h) / 160f
        val cx = p.x
        val cz = p.z
        // Rotation : direction du joueur vers le haut.
        val rotDeg = 180f - p.yaw
        val rotRad = Math.toRadians(rotDeg.toDouble())
        val cosT = cos(rotRad).toFloat()
        val sinT = sin(rotRad).toFloat()
        fun screenPos(wx: Double, wz: Double): Offset {
            val x = ((wx - cx) * ppb).toFloat()
            val y = ((wz - cz) * ppb).toFloat()
            return Offset(w / 2f + x * cosT - y * sinT, h / 2f + x * sinT + y * cosT)
        }
        fun cachedBitmap(key: String, loader: () -> android.graphics.Bitmap?): ImageBitmap? {
            if (!iconCache.containsKey(key)) iconCache[key] = loader()?.asImageBitmap()
            return iconCache[key]
        }
        val halfBlocks = (hypot(w.toDouble(), h.toDouble()) / 2.0) / ppb + 16.0
        val minCx = floor((cx - halfBlocks) / 16.0).toInt() - 1
        val maxCx = floor((cx + halfBlocks) / 16.0).toInt() + 1
        val minCz = floor((cz - halfBlocks) / 16.0).toInt() - 1
        val maxCz = floor((cz + halfBlocks) / 16.0).toInt() + 1
        val fq = if (app.antialias) FilterQuality.Low else FilterQuality.None

        rotate(degrees = rotDeg, pivot = Offset(w / 2f, h / 2f)) {
            for (ccx in minCx..maxCx) {
                for (ccz in minCz..maxCz) {
                    val tile = map.chunks[ChunkTile.keyOf(ccx, ccz)] ?: continue
                    val image = bitmapCache.getOrPut(tile) { tile.toBitmap().asImageBitmap() }
                    val left = ((ccx * 16.0 - cx) * ppb + w / 2.0)
                    val top = ((ccz * 16.0 - cz) * ppb + h / 2.0)
                    val x0 = floor(left).toInt()
                    val y0 = floor(top).toInt()
                    val x1 = floor(left + 16.0 * ppb).toInt()
                    val y1 = floor(top + 16.0 * ppb).toInt()
                    drawImage(
                        image = image,
                        dstOffset = IntOffset(x0, y0),
                        dstSize = IntSize((x1 - x0).coerceAtLeast(1), (y1 - y0).coerceAtLeast(1)),
                        alpha = app.opacity,
                        colorFilter = styleFilter,
                        filterQuality = fq,
                    )
                }
            }
        }

        // Entités proches : visages/icônes Minecraft, filtres radar, atténuation par hauteur.
        if (map.entitiesEnabled) {
            val radar = map.radar
            val maxCount = radar.maxCount.coerceAtLeast(1)
            val list = map.entities.asSequence().filter { e ->
                val f = e.flags
                when {
                    f and Protocol.ENTITY_PLAYER != 0 -> radar.players
                    f and Protocol.ENTITY_ITEM != 0 -> radar.items
                    f and (Protocol.ENTITY_HOSTILE or Protocol.ENTITY_BOSS) != 0 -> radar.hostiles
                    else -> radar.passives
                }
            }.sortedBy { e ->
                val dx = e.x - p.x
                val dz = e.z - p.z
                dx * dx + dz * dz
            }.take(maxCount).toList()
            val iconPx = 10.dp.toPx()
            for (e in list) {
                val pos = screenPos(e.x, e.z)
                if (pos.x < -16f || pos.y < -16f || pos.x > w + 16f || pos.y > h + 16f) continue
                val fade = if (radar.heightFade) {
                    (1.0 - abs(e.y - p.y) / 64.0 * 0.7).coerceIn(0.28, 1.0).toFloat()
                } else 1f
                val boss = e.flags and Protocol.ENTITY_BOSS != 0
                val isPlayer = e.flags and Protocol.ENTITY_PLAYER != 0
                val isItem = e.flags and Protocol.ENTITY_ITEM != 0
                val icon = when {
                    isItem && e.detail.isNotBlank() -> cachedBitmap("item:${e.detail}") { McAssets.itemIcon(e.detail) }
                    isPlayer -> cachedBitmap("face:player") { McAssets.entityFace("player") }
                    else -> cachedBitmap("face:${e.typeId}") { McAssets.entityFace(e.typeId) }
                }
                val half = iconPx * (if (boss) 0.9f else 0.75f) * fade
                if (icon != null) {
                    drawCircle(Color.Black.copy(alpha = 0.55f), radius = half + 1.5.dp.toPx(), center = pos)
                    if (isPlayer) {
                        drawCircle(
                            Color(0xFF000000.toInt() or e.teamColor),
                            radius = half + 1.0.dp.toPx(), center = pos,
                            style = Stroke(1.6.dp.toPx()),
                        )
                    }
                    val sz = (half * 2f).roundToInt().coerceAtLeast(2)
                    drawImage(
                        image = icon,
                        dstOffset = IntOffset((pos.x - half).roundToInt(), (pos.y - half).roundToInt()),
                        dstSize = IntSize(sz, sz),
                        alpha = fade,
                        filterQuality = FilterQuality.None,
                    )
                } else {
                    val baseR = 1.9.dp.toPx()
                    val r = (if (boss) baseR * 1.5f else baseR) * fade
                    drawCircle(Color.Black.copy(alpha = 0.65f), radius = r + 1.2.dp.toPx(), center = pos)
                    drawCircle(Color(entityColor(e.flags)).copy(alpha = fade), radius = r, center = pos)
                    if (boss) drawCircle(Color.White, radius = r, center = pos, style = Stroke(1.dp.toPx()))
                }
            }
        }

        // Waypoints (manuels + points automatiques) avec icône ou pastille colorée.
        val disabledSets = map.waypointSets.filterNot { it.enabled }.map { it.name }.toSet()
        val waypoints = map.waypoints.filter { it.dimension == map.dimension && it.setName !in disabledSets } +
            map.autoMarks.filter { it.dimension == map.dimension }
        val dotR = 3.2.dp.toPx()
        for (wp in waypoints) {
            val pos = screenPos(wp.x, wp.z)
            if (pos.x < -12f || pos.y < -12f || pos.x > w + 12f || pos.y > h + 12f) continue
            val icon = if (wp.icon.isNotBlank()) {
                cachedBitmap("wp:${wp.icon}") { McAssets.waypointIcon(wp.icon) }
            } else null
            if (icon != null) {
                val half = 6.dp.toPx()
                drawCircle(Color(0xAA000000), radius = half + 1.5.dp.toPx(), center = pos)
                drawCircle(Color(wp.colorArgb), radius = half + 1.5.dp.toPx(), center = pos, style = Stroke(1.4.dp.toPx()))
                drawImage(
                    image = icon,
                    dstOffset = IntOffset((pos.x - half).roundToInt(), (pos.y - half).roundToInt()),
                    dstSize = IntSize((half * 2).roundToInt().coerceAtLeast(2), (half * 2).roundToInt().coerceAtLeast(2)),
                    filterQuality = FilterQuality.None,
                )
            } else {
                drawCircle(Color.Black.copy(alpha = 0.5f), radius = dotR + 1.5.dp.toPx(), center = pos)
                drawCircle(Color(wp.colorArgb), radius = dotR, center = pos)
                drawCircle(Color.White, radius = dotR, center = pos, style = Stroke(1.dp.toPx()))
            }
        }

        // Cône de vision + marqueur joueur (toujours vers le haut grâce à la rotation).
        val sx = w / 2f
        val sy = h / 2f
        val coneLen = 26.dp.toPx()
        val cone = Path().apply {
            moveTo(sx, sy)
            lineTo(sx - coneLen * 0.45f, sy - coneLen)
            lineTo(sx + coneLen * 0.45f, sy - coneLen)
            close()
        }
        drawPath(cone, Color(0x2255CCFF))
        val s = 5.5.dp.toPx()
        drawCircle(Color(0x442F9BFF), radius = s * 1.9f, center = Offset(sx, sy))
        val arrow = Path().apply {
            moveTo(sx, sy - s * 1.7f)
            lineTo(sx - s * 0.9f, sy + s * 0.9f)
            lineTo(sx + s * 0.9f, sy + s * 0.9f)
            close()
        }
        drawPath(arrow, Color(0xFF2F9BFF))
        drawPath(arrow, Color.White, style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round))
        drawCircle(Color.White, radius = 1.8.dp.toPx(), center = Offset(sx, sy))

        // Points cardinaux sur le bord (N en rouge), tournant avec la carte.
        val paint = AndroidPaint().apply {
            isAntiAlias = app.antialias
            typeface = Typeface.DEFAULT_BOLD
            textAlign = AndroidPaint.Align.CENTER
            textSize = 10.dp.toPx() * app.textScale
        }
        val radius = minOf(w, h) / 2f - 9.dp.toPx() * app.textScale
        val dirs = listOf("N" to Pair(0.0, -1.0), "E" to Pair(1.0, 0.0), "S" to Pair(0.0, 1.0), "O" to Pair(-1.0, 0.0))
        for ((label, d) in dirs) {
            val dx = (d.first * radius).toFloat()
            val dz = (d.second * radius).toFloat()
            val x = w / 2f + dx * cosT - dz * sinT
            val y = h / 2f + dx * sinT + dz * cosT
            paint.color = if (label == "N") 0xFFFF5555.toInt() else 0xFFFFFFFF.toInt()
            drawContext.canvas.nativeCanvas.drawText(label, x, y + paint.textSize * 0.35f, paint)
        }
    }
}
