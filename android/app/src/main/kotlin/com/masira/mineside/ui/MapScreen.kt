package com.masira.mineside.ui

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MapScreen(state: UiState, vm: MineSideViewModel) {
    val map by vm.mapState.collectAsStateWithLifecycle()
    val world = state.world
    val player = state.player
    val dimension = world?.dimension ?: map.dimension

    var pxPerBlock by rememberSaveable(dimension) { mutableStateOf(2.5f) }
    var follow by rememberSaveable(dimension) { mutableStateOf(true) }
    var centerX by rememberSaveable(dimension) { mutableStateOf(0.0) }
    var centerZ by rememberSaveable(dimension) { mutableStateOf(0.0) }
    var pendingWp by remember { mutableStateOf<PendingWaypoint?>(null) }

    LaunchedEffect(dimension) { follow = true }

    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
    ) {
        if (world != null) {
            Spacer(Modifier.height(4.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Chip(dimensionLabel(world.dimension))
                Chip(prettifyId(world.biome))
                Chip(weatherLabel(world.flags))
                Chip("Difficulté : ${difficultyLabel(world.difficulty)}")
                Chip(worldTimeLabel(world.dayTime))
                if (world.seed != 0L) Chip("Graine ${world.seed}")
            }
        }

        Box(
            Modifier
                .padding(top = 8.dp)
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0xFF0B0E14))
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp)),
        ) {
            MapCanvas(
                modifier = Modifier.fillMaxSize(),
                map = map,
                player = player,
                follow = follow,
                centerX = centerX,
                centerZ = centerZ,
                pxPerBlock = pxPerBlock,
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

            Surface(
                color = Color(0xCC0B0F14),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp),
            ) {
                Text(
                    "${map.chunks.size} chunk(s) · ${map.live.size} en direct · x${String.format(Locale.ROOT, "%.1f", pxPerBlock)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }

            if (map.chunks.isEmpty()) {
                Text(
                    "Carte en attente…\nLe PC envoie les chunks autour du joueur (1 toutes les 100 ms).\nAppui long sur la carte : ajouter un waypoint.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.6f),
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(24.dp),
                )
            }

            Column(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MapControlButton("+") { pxPerBlock = (pxPerBlock * 1.5f).coerceAtMost(MAX_PPB) }
                MapControlButton("−") { pxPerBlock = (pxPerBlock / 1.5f).coerceAtLeast(MIN_PPB) }
                MapControlButton("◎") { follow = true }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = { follow = true },
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            ) { Text("Recentrer") }
            Button(
                onClick = {
                    val p = player
                    if (p != null) pendingWp = PendingWaypoint(p.x, p.y, p.z)
                },
                enabled = player != null,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            ) { Text("Waypoint ici") }
        }

        if (map.waypoints.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .padding(top = 8.dp)
                    .fillMaxWidth()
                    .heightIn(max = 150.dp)
                    .verticalScroll(rememberScrollState()),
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
        Spacer(Modifier.height(8.dp))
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
private fun MapControlButton(label: String, onClick: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shadowElevation = 2.dp,
        shape = CircleShape,
        modifier = Modifier
            .size(42.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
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
            .padding(vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(12.dp)
                .clip(CircleShape)
                .background(Color(wp.colorArgb)),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(wp.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1)
            val dist = if (player != null && wp.dimension == currentDim) {
                val dx = wp.x - player.x
                val dz = wp.z - player.z
                " · ${oneDecimal(sqrt(dx * dx + dz * dz))} m"
            } else {
                ""
            }
            Text(
                "X ${oneDecimal(wp.x)} · Y ${oneDecimal(wp.y)} · Z ${oneDecimal(wp.z)}$dist",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
            )
        }
        TextButton(
            onClick = onCenter,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
        ) { Text("Centrer") }
        TextButton(
            onClick = onDelete,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
        ) { Text("✕", color = MaterialTheme.colorScheme.error) }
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
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Nouveau waypoint") },
        text = {
            Column {
                Text(
                    "X ${oneDecimal(x)} · Y ${oneDecimal(y)} · Z ${oneDecimal(z)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = FontFamily.Monospace,
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = name,
                    onValueChange = { if (it.length <= 32) name = it },
                    label = { Text("Nom") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    "Couleur",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    WAYPOINT_COLORS.forEach { c ->
                        val selected = c == color
                        Box(
                            Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(Color(c))
                                .border(
                                    width = if (selected) 3.dp else 1.dp,
                                    color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
                                    shape = CircleShape,
                                )
                                .clickable { color = c },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name, color) }) { Text("Ajouter") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Annuler") }
        },
    )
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

        // 2) Waypoints.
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

        // 3) Marqueur joueur orienté (lacet MC : 0 = sud +Z, 90 = ouest -X).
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
