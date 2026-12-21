package com.masira.mineside.ui

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.masira.mineside.MineSideViewModel
import com.masira.mineside.PlayerUi
import com.masira.mineside.UiState
import com.masira.mineside.map.ChunkTile
import com.masira.mineside.map.MapUi
import com.masira.mineside.map.Waypoint
import com.masira.mineside.protocol.Protocol
import com.masira.mineside.ui.mc.McButton
import com.masira.mineside.ui.mc.McChip
import com.masira.mineside.ui.mc.McColors
import com.masira.mineside.ui.mc.McDialog
import com.masira.mineside.ui.mc.McText
import com.masira.mineside.ui.mc.McTextField
import java.util.Locale
import java.util.WeakHashMap
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

private const val MIN_PPB = 0.35f // pixels par bloc (dézoomé)
private const val MAX_PPB = 16f

private val WAYPOINT_COLORS = intArrayOf(
    0xFFEF4444.toInt(), 0xFFF59E0B.toInt(), 0xFF22C55E.toInt(),
    0xFF3B82F6.toInt(), 0xFFA855F7.toInt(), 0xFFFFFFFF.toInt(),
)

private data class PendingWaypoint(val x: Double, val y: Double, val z: Double)

private data class MapViewport(
    val map: MapUi,
    val player: PlayerUi?,
    val follow: Boolean,
    val centerX: Double,
    val centerZ: Double,
    val pxPerBlock: Float,
)

private data class MapCallbacks(
    val onViewport: (Double, Double, Float, Boolean) -> Unit,
    val onLongPressWorld: (Double, Double) -> Unit,
)

@Composable
fun MapScreen(state: UiState, vm: MineSideViewModel) {
    val map by vm.mapState.collectAsStateWithLifecycle()
    val world = state.world
    val player = state.player
    val dimension = world?.dimension ?: map.dimension
    val cave = map.mode == Protocol.MAP_KIND_CAVE

    var pxPerBlock by rememberSaveable(dimension) { mutableStateOf(2.5f) }
    var follow by rememberSaveable(dimension) { mutableStateOf(true) }
    var centerX by rememberSaveable(dimension) { mutableStateOf(0.0) }
    var centerZ by rememberSaveable(dimension) { mutableStateOf(0.0) }
    var showGrid by rememberSaveable { mutableStateOf(false) }
    var pendingWp by remember { mutableStateOf<PendingWaypoint?>(null) }

    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        // Barre supérieure style Minecraft : infos monde (défilantes) + bascules carte.
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (world != null) {
                    McChip(dimensionLabel(world.dimension), McColors.Aqua)
                    McChip(prettifyId(world.biome))
                    McChip(weatherLabel(world.flags))
                    McChip("Difficulte : ${difficultyLabel(world.difficulty)}")
                    McChip(worldTimeLabel(world.dayTime))
                    if (world.seed != 0L) McChip("Graine ${world.seed}")
                    McChip("${map.chunks.size} chunks - ${map.live.size} live", McColors.TextDim)
                }
            }
            McButton(
                text = if (cave) "GROTTE" else "SURFACE",
                onClick = { vm.setMapMode(if (cave) Protocol.MAP_KIND_SURFACE else Protocol.MAP_KIND_CAVE) },
                active = cave,
                height = 22.dp,
                fontPx = 1.1f,
            )
            McButton(
                text = if (map.entitiesEnabled) "ENTITES: OUI" else "ENTITES: NON",
                onClick = { vm.setEntitiesEnabled(!map.entitiesEnabled) },
                active = map.entitiesEnabled,
                height = 22.dp,
                fontPx = 1.1f,
            )
            McButton(
                text = if (showGrid) "GRILLE: OUI" else "GRILLE: NON",
                onClick = { showGrid = !showGrid },
                active = showGrid,
                height = 22.dp,
                fontPx = 1.1f,
            )
        }

        // Zone carte encadrée façon interface Minecraft.
        Box(
            Modifier
                .padding(top = 6.dp)
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds()
                .background(Color(0xFF07090C)),
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val b = 2.dp.toPx()
                drawRect(
                    color = Color.Black,
                    topLeft = Offset(b / 2f, b / 2f),
                    size = Size(size.width - b, size.height - b),
                    style = Stroke(b),
                )
                val i = b
                val sw = 1.dp.toPx()
                drawLine(Color(0xFF5E5E5E), Offset(i, i), Offset(size.width - i, i), sw)
                drawLine(Color(0xFF5E5E5E), Offset(i, i), Offset(i, size.height - i), sw)
                drawLine(Color(0xFF0A0A0A), Offset(i, size.height - i), Offset(size.width - i, size.height - i), sw)
                drawLine(Color(0xFF0A0A0A), Offset(size.width - i, i), Offset(size.width - i, size.height - i), sw)
            }

            MapCanvas(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(4.dp)
                    .clipToBounds(),
                map = map,
                player = player,
                follow = follow,
                centerX = centerX,
                centerZ = centerZ,
                pxPerBlock = pxPerBlock,
                showGrid = showGrid,
                onViewport = { cx, cz, ppb, keepFollow ->
                    centerX = cx
                    centerZ = cz
                    pxPerBlock = ppb
                    follow = keepFollow
                },
                onLongPressWorld = { wx, wz ->
                    val fallbackY = player?.y ?: 64.0
                    pendingWp = PendingWaypoint(wx, topYAt(map, wx, wz, fallbackY), wz)
                },
            )

            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
                    .background(Color(0xCC000000))
                    .border(1.dp, Color(0xFF3F3F3F))
                    .padding(horizontal = 5.dp, vertical = 3.dp),
            ) {
                val modeLabel = if (cave) {
                    "GROTTE" + (player?.let { " Y${it.y.toInt()}" } ?: "")
                } else {
                    "SURFACE"
                }
                McText(
                    "$modeLabel - x${String.format(Locale.ROOT, "%.1f", pxPerBlock)}",
                    px = 1.05f,
                    color = if (cave) McColors.Yellow else McColors.Aqua,
                )
            }

            if (map.chunks.isEmpty()) {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .background(Color(0xAA000000))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    McText(
                        if (cave) "Carte des grottes en attente..." else "Carte en attente...",
                        px = 1.5f,
                        color = McColors.TextDim,
                    )
                    Spacer(Modifier.height(4.dp))
                    McText(
                        "Le PC envoie les chunks autour du joueur.",
                        px = 1.1f,
                        color = McColors.TextDim,
                    )
                    Spacer(Modifier.height(2.dp))
                    McText(
                        "Appui long sur la carte : ajouter un waypoint.",
                        px = 1.1f,
                        color = McColors.TextDim,
                    )
                }
            }

            Column(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                horizontalAlignment = Alignment.End,
            ) {
                McButton("+", { pxPerBlock = (pxPerBlock * 1.5f).coerceAtMost(MAX_PPB) }, fontPx = 1.6f, height = 28.dp)
                McButton("-", { pxPerBlock = (pxPerBlock / 1.5f).coerceAtLeast(MIN_PPB) }, fontPx = 1.6f, height = 28.dp)
                McButton("RECENTRER", { follow = true }, fontPx = 1.0f, height = 24.dp)
            }

            if (player == null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(8.dp)
                        .background(Color(0xCC000000))
                        .padding(horizontal = 5.dp, vertical = 3.dp),
                ) {
                    McText("EN ATTENTE DE JEU...", px = 1.1f, color = McColors.TextDim)
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            McButton(
                text = "WAYPOINT ICI",
                onClick = { player?.let { pendingWp = PendingWaypoint(it.x, it.y, it.z) } },
                enabled = player != null,
                modifier = Modifier.weight(1f),
                height = 26.dp,
                fontPx = 1.2f,
            )
            McButton(
                text = if (cave) "MODE GROTTE" else "MODE SURFACE",
                onClick = { vm.setMapMode(if (cave) Protocol.MAP_KIND_SURFACE else Protocol.MAP_KIND_CAVE) },
                modifier = Modifier.weight(1f),
                height = 26.dp,
                fontPx = 1.2f,
            )
        }

        if (map.waypoints.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .padding(top = 6.dp)
                    .fillMaxWidth()
                    .heightIn(max = 74.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                map.waypoints.forEach { wp ->
                    WaypointRow(
                        wp = wp,
                        player = player,
                        currentDim = dimension,
                        onCenter = {
                            centerX = wp.x
                            centerZ = wp.z
                            follow = false
                        },
                        onDelete = { vm.deleteWaypoint(wp.id) },
                    )
                }
            }
        }
    }

    pendingWp?.let { pw ->
        AddWaypointDialog(
            initialName = "Waypoint ${map.waypoints.size + 1}",
            x = pw.x,
            y = pw.y,
            z = pw.z,
            onDismiss = { pendingWp = null },
            onConfirm = { name, color ->
                pendingWp = null
                vm.addWaypoint(pw.x, pw.y, pw.z, name, color)
            },
        )
    }
}

@Composable
private fun WaypointRow(
    wp: Waypoint,
    player: PlayerUi?,
    currentDim: String,
    onCenter: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0x99000000))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(11.dp)
                .background(Color(wp.colorArgb))
                .border(1.dp, Color.White.copy(alpha = 0.7f)),
        )
        Spacer(Modifier.width(7.dp))
        McText(
            text = wp.name,
            px = 1.2f,
            color = McColors.Text,
            modifier = Modifier.weight(1f),
            maxWidthDp = 180f,
        )
        val dist = if (player != null && wp.dimension == currentDim) {
            val dx = wp.x - player.x
            val dz = wp.z - player.z
            " - ${oneDecimal(sqrt(dx * dx + dz * dz))} m"
        } else {
            ""
        }
        McText(
            "X ${oneDecimal(wp.x)} Y ${oneDecimal(wp.y)} Z ${oneDecimal(wp.z)}$dist",
            px = 1.0f,
            color = McColors.TextDim,
        )
        Spacer(Modifier.width(6.dp))
        McButton("CENTRER", onCenter, height = 20.dp, fontPx = 1.0f)
        Spacer(Modifier.width(4.dp))
        McButton("X", onDelete, height = 20.dp, fontPx = 1.0f)
    }
}

@Composable
private fun AddWaypointDialog(
    initialName: String,
    x: Double,
    y: Double,
    z: Double,
    onDismiss: () -> Unit,
    onConfirm: (String, Int) -> Unit,
) {
    var name by remember { mutableStateOf(initialName) }
    var color by remember { mutableStateOf(WAYPOINT_COLORS[0]) }
    McDialog(onDismiss = onDismiss, title = "NOUVEAU WAYPOINT", width = 400.dp) {
        McText(
            "X ${oneDecimal(x)} - Y ${oneDecimal(y)} - Z ${oneDecimal(z)}",
            px = 1.1f,
            color = McColors.TextDim,
        )
        Spacer(Modifier.height(6.dp))
        McText("NOM", px = 1.1f, color = McColors.Yellow)
        Spacer(Modifier.height(3.dp))
        McTextField(
            value = name,
            onValueChange = { if (it.length <= 32) name = it },
            modifier = Modifier.fillMaxWidth(),
            placeholder = "Nom du waypoint",
            px = 1.5f,
            capitalization = KeyboardCapitalization.Sentences,
        )
        Spacer(Modifier.height(8.dp))
        McText("COULEUR", px = 1.1f, color = McColors.Yellow)
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WAYPOINT_COLORS.forEach { c ->
                val selected = c == color
                Box(
                    Modifier
                        .size(28.dp)
                        .background(Color(c))
                        .border(if (selected) 3.dp else 1.dp, if (selected) Color.White else Color(0xFF555555))
                        .clickable { color = c },
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            McButton("ANNULER", onDismiss, height = 26.dp, fontPx = 1.2f)
            McButton(
                "AJOUTER",
                { onConfirm(name.trim().ifBlank { initialName }, color) },
                height = 26.dp,
                fontPx = 1.2f,
            )
        }
    }
}

private fun topYAt(map: MapUi, wx: Double, wz: Double, fallback: Double): Double {
    val cx = floor(wx / 16.0).toInt()
    val cz = floor(wz / 16.0).toInt()
    val tile = map.chunks[ChunkTile.keyOf(cx, cz)] ?: return fallback
    val lx = floor(wx - cx * 16.0).toInt().coerceIn(0, 15)
    val lz = floor(wz - cz * 16.0).toInt().coerceIn(0, 15)
    return tile.topY(lz * 16 + lx) + 1.0
}

@Composable
private fun MapCanvas(
    map: MapUi,
    player: PlayerUi?,
    follow: Boolean,
    centerX: Double,
    centerZ: Double,
    pxPerBlock: Float,
    showGrid: Boolean,
    onViewport: (Double, Double, Float, Boolean) -> Unit,
    onLongPressWorld: (Double, Double) -> Unit,
    modifier: Modifier = Modifier,
) {
    val bitmapCache = remember { WeakHashMap<ChunkTile, ImageBitmap>() }
    val labelPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            setShadowLayer(4f, 0f, 2f, android.graphics.Color.BLACK)
        }
    }
    val latestViewport by rememberUpdatedState(MapViewport(map, player, follow, centerX, centerZ, pxPerBlock))
    val latestCallbacks by rememberUpdatedState(MapCallbacks(onViewport, onLongPressWorld))

    Canvas(
        modifier = modifier
            .pointerInput(Unit) {
                detectTransformGestures { centroid, pan, zoom, _ ->
                    val vp = latestViewport
                    val cb = latestCallbacks
                    val oldPpb = vp.pxPerBlock
                    val newPpb = (oldPpb * zoom).coerceIn(MIN_PPB, MAX_PPB)
                    val w = size.width.toFloat()
                    val h = size.height.toFloat()
                    if (w <= 0f || h <= 0f) return@detectTransformGestures
                    val following = vp.follow && vp.player != null
                    val cx = if (following) vp.player.x else vp.centerX
                    val cz = if (following) vp.player.z else vp.centerZ
                    val moved = abs(pan.x) > 0.01f || abs(pan.y) > 0.01f
                    // Point du monde sous le centre de pincement avant le geste.
                    val anchorX = cx + (centroid.x - w / 2f) / oldPpb
                    val anchorZ = cz + (centroid.y - h / 2f) / oldPpb
                    if (following && !moved) {
                        // Zoom autour du joueur : on reste en suivi.
                        cb.onViewport(cx, cz, newPpb, true)
                    } else {
                        val newCx = anchorX - (centroid.x + pan.x - w / 2f) / newPpb
                        val newCz = anchorZ - (centroid.y + pan.y - h / 2f) / newPpb
                        cb.onViewport(newCx, newCz, newPpb, false)
                    }
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(onLongPress = { off ->
                    val vp = latestViewport
                    val cb = latestCallbacks
                    val w = size.width.toFloat()
                    val h = size.height.toFloat()
                    if (w <= 0f || h <= 0f || vp.pxPerBlock <= 0f) return@detectTapGestures
                    val following = vp.follow && vp.player != null
                    val cx = if (following) vp.player.x else vp.centerX
                    val cz = if (following) vp.player.z else vp.centerZ
                    val wx = cx + (off.x - w / 2f) / vp.pxPerBlock
                    val wz = cz + (off.y - h / 2f) / vp.pxPerBlock
                    cb.onLongPressWorld(wx, wz)
                })
            },
    ) {
        val w = size.width
        val h = size.height
        val vp = latestViewport
        val ppb = vp.pxPerBlock
        if (w <= 0f || h <= 0f || ppb <= 0f) return@Canvas
        val following = vp.follow && vp.player != null
        val cx = if (following) vp.player.x else vp.centerX
        val cz = if (following) vp.player.z else vp.centerZ

        // 1) Chunks explorés visibles (bitmap 16x16 mis à l'échelle sans interpolation).
        val halfWBlocks = w / 2f / ppb
        val halfHBlocks = h / 2f / ppb
        val minCx = floor((cx - halfWBlocks) / 16.0).toInt() - 1
        val maxCx = floor((cx + halfWBlocks) / 16.0).toInt() + 1
        val minCz = floor((cz - halfHBlocks) / 16.0).toInt() - 1
        val maxCz = floor((cz + halfHBlocks) / 16.0).toInt() + 1
        for (ccx in minCx..maxCx) {
            for (ccz in minCz..maxCz) {
                val tile = vp.map.chunks[ChunkTile.keyOf(ccx, ccz)] ?: continue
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
                    filterQuality = FilterQuality.None,
                )
            }
        }

        // 1b) Grille des chunks (limites tous les 16 blocs).
        if (showGrid) {
            val gridColor = Color.White.copy(alpha = 0.18f)
            val sw = 1.dp.toPx()
            val startX = floor((cx - halfWBlocks) / 16.0).toInt() * 16
            var wx = startX.toDouble()
            while (wx <= cx + halfWBlocks) {
                val sx = ((wx - cx) * ppb + w / 2.0).toFloat()
                drawLine(gridColor, Offset(sx, 0f), Offset(sx, h), sw)
                wx += 16.0
            }
            val startZ = floor((cz - halfHBlocks) / 16.0).toInt() * 16
            var wz = startZ.toDouble()
            while (wz <= cz + halfHBlocks) {
                val sy = ((wz - cz) * ppb + h / 2.0).toFloat()
                drawLine(gridColor, Offset(0f, sy), Offset(w, sy), sw)
                wz += 16.0
            }
        }

        // 2) Entités proches (radar) : points colorés par catégorie.
        if (vp.map.entitiesEnabled) {
            val baseR = 3.0.dp.toPx()
            val outline = 1.3.dp.toPx()
            labelPaint.textSize = 10.sp.toPx()
            for (e in vp.map.entities) {
                val sx = ((e.x - cx) * ppb + w / 2.0).toFloat()
                val sy = ((e.z - cz) * ppb + h / 2.0).toFloat()
                if (sx < -16f || sy < -16f || sx > w + 16f || sy > h + 16f) continue
                val c = Offset(sx, sy)
                val boss = e.flags and Protocol.ENTITY_BOSS != 0
                val r = if (boss) baseR * 1.5f else baseR
                drawCircle(Color.Black.copy(alpha = 0.65f), radius = r + outline, center = c)
                drawCircle(Color(entityColor(e.flags)), radius = r, center = c)
                if (boss) drawCircle(Color.White, radius = r, center = c, style = Stroke(1.2.dp.toPx()))
                if (e.flags and Protocol.ENTITY_PLAYER != 0 && e.name.isNotBlank()) {
                    drawContext.canvas.nativeCanvas.drawText(
                        e.name.take(16),
                        sx + r + 3.dp.toPx(),
                        sy + 3.dp.toPx(),
                        labelPaint,
                    )
                }
            }
        }

        // 3) Waypoints.
        labelPaint.textSize = 12.sp.toPx()
        val wpRadius = 6.dp.toPx()
        for (wp in vp.map.waypoints) {
            if (wp.dimension != vp.map.dimension) continue
            val sx = ((wp.x - cx) * ppb + w / 2.0).toFloat()
            val sy = ((wp.z - cz) * ppb + h / 2.0).toFloat()
            if (sx < -80f || sy < -40f || sx > w + 80f || sy > h + 40f) continue
            val center = Offset(sx, sy)
            drawCircle(Color.Black.copy(alpha = 0.45f), radius = wpRadius + 2.dp.toPx(), center = center)
            drawCircle(Color(wp.colorArgb), radius = wpRadius, center = center)
            drawCircle(Color.White, radius = wpRadius, center = center, style = Stroke(1.6.dp.toPx()))
            drawContext.canvas.nativeCanvas.drawText(
                wp.name.take(18),
                sx + wpRadius + 4.dp.toPx(),
                sy + 4.dp.toPx(),
                labelPaint,
            )
        }

        // 4) Marqueur joueur orienté (lacet MC : 0 = sud +Z, 90 = ouest -X).
        val p = vp.player
        if (p != null) {
            val sx = ((p.x - cx) * ppb + w / 2.0).toFloat()
            val sy = ((p.z - cz) * ppb + h / 2.0).toFloat()
            val yawRad = Math.toRadians(p.yaw.toDouble())
            val dx = -sin(yawRad)
            val dz = cos(yawRad)
            val px = -dz
            val pz = dx
            val s = 10.dp.toPx()
            val tip = Offset(sx + (dx * s).toFloat(), sy + (dz * s).toFloat())
            val bl = Offset(sx + (-dx * s * 0.6 - px * s * 0.55).toFloat(), sy + (-dz * s * 0.6 - pz * s * 0.55).toFloat())
            val br = Offset(sx + (-dx * s * 0.6 + px * s * 0.55).toFloat(), sy + (-dz * s * 0.6 + pz * s * 0.55).toFloat())
            drawCircle(Color(0x332F9BFF), radius = s * 2.0f, center = Offset(sx, sy))
            val arrow = Path().apply {
                moveTo(tip.x, tip.y)
                lineTo(bl.x, bl.y)
                lineTo(br.x, br.y)
                close()
            }
            drawPath(arrow, Color(0xFF2F9BFF))
            drawPath(arrow, Color.White, style = Stroke(2.dp.toPx()))
            drawCircle(Color.White, radius = 2.2.dp.toPx(), center = Offset(sx, sy))
        }
    }
}
