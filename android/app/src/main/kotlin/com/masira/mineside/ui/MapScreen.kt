package com.masira.mineside.ui

import android.graphics.Bitmap
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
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
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.masira.mineside.MineSideViewModel
import com.masira.mineside.PlayerUi
import com.masira.mineside.UiState
import com.masira.mineside.map.ChunkTile
import com.masira.mineside.map.EntityMark
import com.masira.mineside.map.MapTextures
import com.masira.mineside.map.MapUi
import com.masira.mineside.map.SeedTile
import com.masira.mineside.map.seedTerrainKey
import com.masira.mineside.map.Waypoint
import com.masira.mineside.map.WaypointLogic
import com.masira.mineside.protocol.Protocol
import com.masira.mineside.ui.mc.McAssets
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

private const val MIN_PPB = 0.35f // pixels par bloc (dézoomé)
private const val MAX_PPB = 16f

private val WAYPOINT_COLORS = intArrayOf(
    0xFFEF4444.toInt(), 0xFFF59E0B.toInt(), 0xFF22C55E.toInt(),
    0xFF3B82F6.toInt(), 0xFFA855F7.toInt(), 0xFFFFFFFF.toInt(),
)

private val FRAME_COLORS = intArrayOf(
    0xFFFFFFFF.toInt(), 0xFF9E9E9E.toInt(), 0xFFE8C784.toInt(),
    0xFF55FFFF.toInt(), 0xFFFF5555.toInt(), 0xFFAA55FF.toInt(),
)

private val WAYPOINT_ICONS = listOf(
    "" to "POINT", "flag" to "DRAPEAU", "home" to "MAISON", "skull" to "TETE",
    "bed" to "LIT", "portal" to "PORTAIL", "banner" to "BANNIERE",
    "lodestone" to "MAGNETITE", "star" to "ETOILE",
    "minecraft:zombie" to "ZOMBIE", "minecraft:creeper" to "CREEPER",
    "minecraft:villager" to "VILLAGEOIS",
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
    val onTapEntity: (EntityMark?) -> Unit,
    val onTapWaypoint: (Waypoint?) -> Unit,
)

@Composable
fun MapScreen(state: UiState, vm: MineSideViewModel) {
    val map by vm.mapState.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current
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
    var editingWp by remember { mutableStateOf<Waypoint?>(null) }
    var selectedEntity by remember { mutableStateOf<EntityMark?>(null) }
    var showAppearance by remember { mutableStateOf(false) }
    var showRadar by remember { mutableStateOf(false) }
    var showManage by remember { mutableStateOf(false) }
    var showSeedMap by rememberSaveable { mutableStateOf(false) }
    var showCoordDialog by remember { mutableStateOf(false) }

    if (showSeedMap) {
        SeedMapScreen(state, vm, onDismiss = { showSeedMap = false })
        return
    }

    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        // Infos monde (défilantes horizontalement).
        Row(
            modifier = Modifier
                .fillMaxWidth()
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
            }
            McChip("${map.chunks.size} chunks - ${map.live.size} live", McColors.TextDim)
        }

        // Barre de contrôles carte : mode, tranche Y, entités, grille, réglages.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            McButton(
                text = "SURFACE",
                onClick = { vm.setMapMode(Protocol.MAP_KIND_SURFACE) },
                active = map.requestedMode == Protocol.MAP_KIND_SURFACE,
                height = 22.dp, fontPx = 1.0f,
            )
            McButton(
                text = "GROTTE",
                onClick = { vm.setMapMode(Protocol.MAP_KIND_CAVE) },
                active = map.requestedMode == Protocol.MAP_KIND_CAVE,
                height = 22.dp, fontPx = 1.0f,
            )
            McButton(
                text = "AUTO",
                onClick = { vm.setMapMode(Protocol.MAP_KIND_AUTO) },
                active = map.requestedMode == Protocol.MAP_KIND_AUTO,
                height = 22.dp, fontPx = 1.0f,
            )
            if (map.requestedMode != Protocol.MAP_KIND_SURFACE) {
                McButton("Y-", { vm.stepMapY(-1) }, height = 22.dp, fontPx = 1.0f)
                val yLabel = when {
                    map.requestedMode == Protocol.MAP_KIND_AUTO -> "AUTO"
                    map.mapY == Protocol.MAP_Y_AUTO -> "Y AUTO (${map.sliceY})"
                    else -> "Y ${map.mapY}"
                }
                McButton(
                    text = yLabel,
                    onClick = { vm.resetMapYAuto() },
                    active = map.requestedMode == Protocol.MAP_KIND_CAVE && map.mapY == Protocol.MAP_Y_AUTO,
                    height = 22.dp, fontPx = 1.0f,
                )
                McButton("Y+", { vm.stepMapY(1) }, height = 22.dp, fontPx = 1.0f)
            }
            McButton(
                text = if (map.entitiesEnabled) "ENTITES: OUI" else "ENTITES: NON",
                onClick = { vm.setEntitiesEnabled(!map.entitiesEnabled) },
                active = map.entitiesEnabled,
                height = 22.dp, fontPx = 1.0f,
            )
            McButton(
                text = if (showGrid) "GRILLE: OUI" else "GRILLE: NON",
                onClick = { showGrid = !showGrid },
                active = showGrid,
                height = 22.dp, fontPx = 1.0f,
            )
            McButton("APPARENCE", { showAppearance = true }, height = 22.dp, fontPx = 1.0f)
            McButton("RADAR", { showRadar = true }, height = 22.dp, fontPx = 1.0f)
            McButton("CARTE", { showManage = true }, height = 22.dp, fontPx = 1.0f)
            McButton("CARTE SEED", { showSeedMap = true }, height = 22.dp, fontPx = 1.0f)
        }

        // Zone carte encadrée façon interface Minecraft.
        Box(
            Modifier
                .padding(top = 5.dp)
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
                seed = world?.seed ?: 0L,
                follow = follow,
                centerX = centerX,
                centerZ = centerZ,
                pxPerBlock = pxPerBlock,
                showGrid = showGrid,
                highlightEntityId = selectedEntity?.id,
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
                onTapEntity = { selectedEntity = it; if (it != null) vm.selectWaypoint(null) },
                onTapWaypoint = { wp ->
                    vm.selectWaypoint(wp?.id)
                    if (wp != null) selectedEntity = null
                },
                onNeedSeed = { dim, minX, minZ, maxX, maxZ, ppb ->
                    vm.ensureSeedTiles(dim, minX, minZ, maxX, maxZ, pxPerBlock = ppb)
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
                val modeLabel = when {
                    map.requestedMode == Protocol.MAP_KIND_AUTO && cave -> "AUTO/GROTTE Y${map.sliceY}"
                    map.requestedMode == Protocol.MAP_KIND_AUTO -> "AUTO/SURFACE"
                    cave -> "GROTTE Y${map.sliceY}"
                    else -> "SURFACE"
                }
                McText(
                    "$modeLabel - x${String.format(Locale.ROOT, "%.1f", pxPerBlock)}",
                    px = 1.05f,
                    color = if (cave) McColors.Yellow else McColors.Aqua,
                )
            }

            if (map.chunks.isEmpty() && map.seedTiles.isEmpty() && map.mode == Protocol.MAP_KIND_SURFACE) {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .background(Color(0xAA000000))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    McText("Carte en attente...", px = 1.5f, color = McColors.TextDim)
                    Spacer(Modifier.height(4.dp))
                    McText("Le PC envoie les chunks autour du joueur.", px = 1.1f, color = McColors.TextDim)
                    Spacer(Modifier.height(2.dp))
                    McText("Appui long sur la carte : ajouter un waypoint.", px = 1.1f, color = McColors.TextDim)
                }
            }

            selectedEntity?.let { e ->
                val distance = player?.let {
                    val dx = e.x - it.x; val dy = e.y - it.y; val dz = e.z - it.z
                    sqrt(dx * dx + dy * dy + dz * dz)
                }
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(8.dp)
                        .background(Color(0xCC000000))
                        .border(1.dp, Color(e.teamColor) )
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                ) {
                    val title = when {
                        e.flags and Protocol.ENTITY_ITEM != 0 && e.detail.isNotBlank() -> prettifyId(e.detail)
                        e.name.isNotBlank() -> e.name
                        else -> prettifyId(e.typeId)
                    }
                    McText(title, px = 1.15f, color = Color(e.teamColor))
                    McText(
                        buildString {
                            append(prettifyId(e.typeId))
                            if (e.flags and Protocol.ENTITY_ITEM != 0 && e.detail.isNotBlank()) append(" · ").append(prettifyId(e.detail))
                            append(" · X ").append(oneDecimal(e.x)).append(" Y ").append(oneDecimal(e.y)).append(" Z ").append(oneDecimal(e.z))
                            if (distance != null) append(" · ").append(oneDecimal(distance)).append(" m")
                        },
                        px = 0.95f,
                        color = McColors.TextDim,
                    )
                    Spacer(Modifier.height(3.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        McButton("FERMER", { selectedEntity = null }, height = 18.dp, fontPx = 0.9f)
                        McButton(
                            "WAYPOINT",
                            {
                                pendingWp = PendingWaypoint(e.x, e.y, e.z)
                                selectedEntity = null
                            },
                            height = 18.dp, fontPx = 0.9f,
                        )
                    }
                }
            }

            // Fiche du waypoint sélectionné (tap sur la carte ou dans la liste).
            val selectedWp = map.selectedWaypointId?.let { id ->
                map.waypoints.firstOrNull { it.id == id && it.dimension == dimension }
            }
            selectedWp?.let { wp ->
                val dist = player?.let { WaypointLogic.horizontalDistance(wp, it.x, it.z) }
                val dir = player?.let { WaypointLogic.bearingLabel(it.x, it.z, wp.x, wp.z) }
                val tracked = map.trackedWaypointId == wp.id
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(8.dp)
                        .background(Color(0xE0000000))
                        .border(1.dp, Color(wp.colorArgb))
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                ) {
                    McText(wp.name, px = 1.15f, color = Color(wp.colorArgb))
                    McText(
                        buildString {
                            append("X ${oneDecimal(wp.x)} Y ${oneDecimal(wp.y)} Z ${oneDecimal(wp.z)}")
                            if (dist != null) append(" · ${oneDecimal(dist)} m · $dir")
                        },
                        px = 0.95f, color = McColors.TextDim,
                    )
                    if (wp.group.isNotBlank() || wp.setName != "default") {
                        McText(
                            listOfNotNull(
                                wp.group.takeIf { it.isNotBlank() }?.let { "groupe $it" },
                                wp.setName.takeIf { it != "default" }?.let { "set $it" },
                            ).joinToString(" · "),
                            px = 0.9f, color = McColors.TextDim,
                        )
                    }
                    Spacer(Modifier.height(3.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        McButton("CENTRER", {
                            centerX = wp.x
                            centerZ = wp.z
                            follow = false
                        }, height = 18.dp, fontPx = 0.9f)
                        McButton(
                            if (tracked) "ARRETER" else "SUIVRE",
                            { vm.trackWaypoint(if (tracked) null else wp.id) },
                            active = tracked,
                            height = 18.dp, fontPx = 0.9f,
                        )
                        McButton("MODIFIER", { editingWp = wp }, height = 18.dp, fontPx = 0.9f)
                        McButton("PARTAGER", { vm.shareWaypointToChat(wp) }, height = 18.dp, fontPx = 0.9f)
                        McButton("SUPPRIMER", { vm.deleteWaypoint(wp.id) }, height = 18.dp, fontPx = 0.9f)
                        McButton("FERMER", { vm.selectWaypoint(null) }, height = 18.dp, fontPx = 0.9f)
                    }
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

            // Indicateur de suivi : nom + distance du waypoint suivi.
            val trackedWp = map.trackedWaypointId?.let { id ->
                map.waypoints.firstOrNull { it.id == id && it.dimension == dimension }
            }
            trackedWp?.let { wp ->
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .background(Color(0xCC000000))
                        .border(1.dp, Color(0xFFFFB020))
                        .clickable {
                            centerX = wp.x
                            centerZ = wp.z
                            follow = false
                        }
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    val d = player?.let { WaypointLogic.horizontalDistance(wp, it.x, it.z) }
                    val dir = player?.let { WaypointLogic.bearingLabel(it.x, it.z, wp.x, wp.z) }
                    McText(
                        "SUIVI ${wp.name}" + (if (d != null) " · ${oneDecimal(d)} m · $dir" else ""),
                        px = 0.95f, color = Color(0xFFFFB020),
                    )
                    McButton("X", { vm.trackWaypoint(null) }, height = 18.dp, fontPx = 0.9f)
                }
            }
        }

        // Waypoints : recherche, tri, sets, liste filtrable.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            McTextField(
                value = map.waypointSearch,
                onValueChange = { vm.setWaypointSearch(it) },
                modifier = Modifier.weight(1f),
                placeholder = "Rechercher un waypoint",
                px = 1.0f,
            )
            McButton(
                text = when (map.waypointSort) {
                    1 -> "TRI: DIST"
                    2 -> "TRI: GROUPE"
                    else -> "TRI: NOM"
                },
                onClick = { vm.setWaypointSort((map.waypointSort + 1) % 3) },
                height = 22.dp, fontPx = 0.95f,
            )
            McButton(
                "EXPORTER",
                {
                    val json = vm.exportWaypointsJson()
                    clipboard.setText(AnnotatedString(json))
                },
                enabled = map.waypoints.isNotEmpty(),
                height = 22.dp, fontPx = 0.95f,
            )
            McButton(
                "IMPORTER",
                {
                    clipboard.getText()?.text?.let { vm.importWaypointsJson(it) }
                },
                height = 22.dp, fontPx = 0.95f,
            )
            McButton(
                "CHAT POS",
                {
                    player?.let {
                        vm.sendChatToMinecraft(
                            "Position : ${oneDecimal(it.x)} ${oneDecimal(it.y)} ${oneDecimal(it.z)}",
                        )
                    }
                },
                enabled = player != null,
                height = 22.dp, fontPx = 0.95f,
            )
            McButton(
                "WP ICI",
                { player?.let { pendingWp = PendingWaypoint(it.x, it.y, it.z) } },
                enabled = player != null,
                height = 22.dp, fontPx = 0.95f,
            )
            McButton(
                "COORD",
                { showCoordDialog = true },
                height = 22.dp, fontPx = 0.95f,
            )
        }

        if (map.waypointSets.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 3.dp)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                McText("SETS", px = 0.95f, color = McColors.TextDim)
                map.waypointSets.forEach { set ->
                    val color = if (set.enabled) McColors.Aqua else McColors.TextDim
                    Box(
                        modifier = Modifier
                            .background(Color(0xCC000000))
                            .border(1.dp, if (set.enabled) Color(0xFF3F7F3F) else Color(0xFF3F3F3F))
                            .clickable { vm.toggleWaypointSet(set.name, !set.enabled) }
                            .padding(horizontal = 5.dp, vertical = 2.dp),
                    ) {
                        McText("${set.name}${if (set.enabled) "" else " (off)"}", px = 0.95f, color = color)
                    }
                }
            }
        }

        map.deletedWaypoint?.let { removed ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 3.dp)
                    .background(Color(0xCC3A1010))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                McText("Waypoint supprime : ${removed.name}", px = 1.0f, color = McColors.Yellow, modifier = Modifier.weight(1f))
                McButton("ANNULER", { vm.undoDeleteWaypoint() }, height = 20.dp, fontPx = 0.95f)
                McButton("OK", { vm.dismissDeletedWaypoint() }, height = 20.dp, fontPx = 0.95f)
            }
        }

        val visible = WaypointLogic.visibleWaypoints(
            map.waypoints, dimension, map.waypointSets, map.waypointSearch, map.waypointSort,
            player?.x, player?.z,
        )

        if (visible.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .padding(top = 3.dp)
                    .fillMaxWidth()
                    .heightIn(max = 96.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                visible.forEach { wp ->
                    WaypointRow(
                        wp = wp,
                        player = player,
                        currentDim = dimension,
                        selected = map.selectedWaypointId == wp.id,
                        tracked = map.trackedWaypointId == wp.id,
                        onSelect = {
                            selectedEntity = null
                            vm.selectWaypoint(wp.id)
                        },
                        onCenter = {
                            centerX = wp.x
                            centerZ = wp.z
                            follow = false
                        },
                        onTrack = { vm.trackWaypoint(if (map.trackedWaypointId == wp.id) null else wp.id) },
                        onEdit = { editingWp = wp },
                        onShare = { vm.shareWaypointToChat(wp) },
                        onDelete = { vm.deleteWaypoint(wp.id) },
                    )
                }
            }
        } else if (map.waypoints.isNotEmpty()) {
            McText("Aucun waypoint ne correspond au filtre.", px = 0.95f, color = McColors.TextDim, modifier = Modifier.padding(top = 3.dp))
        } else {
            McText("Appui long sur la carte ou WP ICI pour ajouter un waypoint.", px = 0.95f, color = McColors.TextDim, modifier = Modifier.padding(top = 3.dp))
        }
    }

    pendingWp?.let { pw ->
        WaypointEditorDialog(
            title = "NOUVEAU WAYPOINT",
            initialName = "Waypoint ${map.waypoints.size + 1}",
            initialColor = WAYPOINT_COLORS[0],
            initialIcon = "",
            initialGroup = "",
            initialSet = "default",
            initialTemporary = false,
            sets = map.waypointSets.map { it.name },
            x = pw.x, y = pw.y, z = pw.z,
            onDismiss = { pendingWp = null },
            onConfirm = { name, color, icon, group, set, temporary ->
                pendingWp = null
                vm.addWaypoint(pw.x, pw.y, pw.z, name, color, 0, icon, group, set, temporary)
            },
        )
    }

    editingWp?.let { wp ->
        WaypointEditorDialog(
            title = "MODIFIER WAYPOINT",
            initialName = wp.name,
            initialColor = wp.colorArgb,
            initialIcon = wp.icon,
            initialGroup = wp.group,
            initialSet = wp.setName,
            initialTemporary = wp.temporary,
            sets = map.waypointSets.map { it.name },
            x = wp.x, y = wp.y, z = wp.z,
            onDismiss = { editingWp = null },
            onConfirm = { name, color, icon, group, set, temporary ->
                editingWp = null
                vm.updateWaypoint(wp.copy(name = name, colorArgb = color, icon = icon, group = group, setName = set, temporary = temporary))
            },
        )
    }

    if (showCoordDialog) {
        CoordinateWaypointDialog(
            defaultX = player?.x ?: centerX,
            defaultY = player?.y ?: 64.0,
            defaultZ = player?.z ?: centerZ,
            onDismiss = { showCoordDialog = false },
            onConfirm = { x, y, z, name, color, set ->
                showCoordDialog = false
                vm.addWaypoint(x, y, z, name, color, 0, "", "", set, false)
            },
        )
    }

    if (showAppearance) {
        AppearanceDialog(map, vm, onDismiss = { showAppearance = false })
    }
    if (showRadar) {
        RadarDialog(map, onDismiss = { showRadar = false }, vm = vm)
    }
    if (showManage) {
        MapManageDialog(map, vm, onDismiss = { showManage = false })
    }
}

@Composable
private fun WaypointRow(
    wp: Waypoint,
    player: PlayerUi?,
    currentDim: String,
    selected: Boolean,
    tracked: Boolean,
    onSelect: () -> Unit,
    onCenter: () -> Unit,
    onTrack: () -> Unit,
    onEdit: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (selected) Color(0xCC1A2433) else Color(0x99000000))
            .border(
                1.dp,
                when {
                    tracked -> Color(0xFFFFB020)
                    selected -> Color(0xFF5AA7FF)
                    else -> Color.Transparent
                },
            )
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val icon = remember(wp.icon) { if (wp.icon.isNotBlank()) McAssets.waypointIcon(wp.icon)?.asImageBitmap() else null }
        if (icon != null) {
            Image(bitmap = icon, contentDescription = null, modifier = Modifier.size(18.dp))
        } else {
            Box(
                Modifier
                    .size(11.dp)
                    .background(Color(wp.colorArgb))
                    .border(1.dp, Color.White.copy(alpha = 0.7f)),
            )
        }
        McText(
            text = wp.name,
            px = 1.1f,
            color = if (selected) McColors.Aqua else McColors.Text,
            maxWidthDp = 160f,
            modifier = Modifier.clickable { onSelect() },
        )
        if (wp.group.isNotBlank()) McChip(wp.group, McColors.Yellow)
        if (wp.setName.isNotBlank() && wp.setName != "default") McChip(wp.setName, McColors.Aqua)
        if (wp.temporary) McChip("TEMP", McColors.Yellow)
        val dist = if (player != null && wp.dimension == currentDim) {
            val dx = wp.x - player.x
            val dz = wp.z - player.z
            " - ${oneDecimal(sqrt(dx * dx + dz * dz))} m"
        } else ""
        McText(
            "X ${oneDecimal(wp.x)} Y ${oneDecimal(wp.y)} Z ${oneDecimal(wp.z)}$dist",
            px = 0.9f,
            color = McColors.TextDim,
        )
        McButton("FICHE", onSelect, active = selected, height = 20.dp, fontPx = 0.9f)
        McButton("CENTRER", onCenter, height = 20.dp, fontPx = 0.9f)
        McButton(if (tracked) "ARRETER" else "SUIVRE", onTrack, active = tracked, height = 20.dp, fontPx = 0.9f)
        McButton("MODIF", onEdit, height = 20.dp, fontPx = 0.9f)
        McButton("CHAT", onShare, height = 20.dp, fontPx = 0.9f)
        McButton("X", onDelete, height = 20.dp, fontPx = 0.9f)
    }
}

@Composable
private fun CoordinateWaypointDialog(
    defaultX: Double,
    defaultY: Double,
    defaultZ: Double,
    onDismiss: () -> Unit,
    onConfirm: (Double, Double, Double, String, Int, String) -> Unit,
) {
    fun fmt(v: Double) = String.format(Locale.ROOT, "%.1f", v)
    var name by remember { mutableStateOf("") }
    var xs by remember { mutableStateOf(fmt(defaultX)) }
    var ys by remember { mutableStateOf(fmt(defaultY)) }
    var zs by remember { mutableStateOf(fmt(defaultZ)) }
    var color by remember { mutableStateOf(WAYPOINT_COLORS[0]) }
    var error by remember { mutableStateOf<String?>(null) }
    McDialog(onDismiss = onDismiss, title = "WAYPOINT PAR COORDONNEES", width = 400.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 420.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            McText("NOM", px = 1.05f, color = McColors.Yellow)
            Spacer(Modifier.height(2.dp))
            McTextField(
                value = name,
                onValueChange = { if (it.length <= 32) name = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = "Nom du waypoint",
                px = 1.25f,
                capitalization = KeyboardCapitalization.Sentences,
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                McTextField(
                    value = xs,
                    onValueChange = { if (it.length <= 12) xs = it },
                    modifier = Modifier.weight(1f),
                    placeholder = "X",
                    px = 1.2f,
                    keyboardType = KeyboardType.Decimal,
                )
                McTextField(
                    value = ys,
                    onValueChange = { if (it.length <= 12) ys = it },
                    modifier = Modifier.weight(1f),
                    placeholder = "Y",
                    px = 1.2f,
                    keyboardType = KeyboardType.Decimal,
                )
                McTextField(
                    value = zs,
                    onValueChange = { if (it.length <= 12) zs = it },
                    modifier = Modifier.weight(1f),
                    placeholder = "Z",
                    px = 1.2f,
                    keyboardType = KeyboardType.Decimal,
                )
            }
            Spacer(Modifier.height(6.dp))
            McText("COULEUR", px = 1.05f, color = McColors.Yellow)
            Spacer(Modifier.height(3.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                WAYPOINT_COLORS.forEach { c ->
                    val selected = c == color
                    Box(
                        Modifier
                            .size(24.dp)
                            .background(Color(c))
                            .border(if (selected) 3.dp else 1.dp, if (selected) Color.White else Color(0xFF555555))
                            .clickable { color = c },
                    )
                }
            }
            error?.let {
                Spacer(Modifier.height(4.dp))
                McText(it, px = 0.95f, color = McColors.Yellow)
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                McButton("ANNULER", onDismiss, height = 26.dp, fontPx = 1.1f)
                McButton(
                    "VALIDER",
                    {
                        val x = xs.trim().replace(',', '.').toDoubleOrNull()
                        val y = ys.trim().replace(',', '.').toDoubleOrNull()
                        val z = zs.trim().replace(',', '.').toDoubleOrNull()
                        if (x == null || y == null || z == null || !x.isFinite() || !y.isFinite() || !z.isFinite()) {
                            error = "Coordonnees invalides."
                        } else {
                            onConfirm(x, y, z, name.trim().ifBlank { "Waypoint" }, color, "default")
                        }
                    },
                    height = 26.dp, fontPx = 1.1f,
                )
            }
        }
    }
}

@Composable
private fun WaypointEditorDialog(
    title: String,
    initialName: String,
    initialColor: Int,
    initialIcon: String,
    initialGroup: String,
    initialSet: String,
    initialTemporary: Boolean,
    sets: List<String>,
    x: Double,
    y: Double,
    z: Double,
    onDismiss: () -> Unit,
    onConfirm: (String, Int, String, String, String, Boolean) -> Unit,
) {
    var name by remember { mutableStateOf(initialName) }
    var color by remember { mutableStateOf(initialColor) }
    var icon by remember { mutableStateOf(initialIcon) }
    var group by remember { mutableStateOf(initialGroup) }
    var setName by remember { mutableStateOf(initialSet) }
    var temporary by remember { mutableStateOf(initialTemporary) }
    McDialog(onDismiss = onDismiss, title = title, width = 430.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 420.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            McText(
                "X ${oneDecimal(x)} - Y ${oneDecimal(y)} - Z ${oneDecimal(z)}",
                px = 1.1f,
                color = McColors.TextDim,
            )
            Spacer(Modifier.height(5.dp))
            McText("NOM", px = 1.05f, color = McColors.Yellow)
            Spacer(Modifier.height(2.dp))
            McTextField(
                value = name,
                onValueChange = { if (it.length <= 32) name = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = "Nom du waypoint",
                px = 1.35f,
                capitalization = KeyboardCapitalization.Sentences,
            )
            Spacer(Modifier.height(6.dp))
            McText("COULEUR", px = 1.05f, color = McColors.Yellow)
            Spacer(Modifier.height(3.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                WAYPOINT_COLORS.forEach { c ->
                    val selected = c == color
                    Box(
                        Modifier
                            .size(24.dp)
                            .background(Color(c))
                            .border(if (selected) 3.dp else 1.dp, if (selected) Color.White else Color(0xFF555555))
                            .clickable { color = c },
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            McText("ICONE", px = 1.05f, color = McColors.Yellow)
            Spacer(Modifier.height(3.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                WAYPOINT_ICONS.forEach { (id, label) ->
                    McButton(
                        text = label,
                        onClick = { icon = id },
                        active = icon == id,
                        height = 22.dp, fontPx = 0.9f,
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            McText("GROUPE", px = 1.05f, color = McColors.Yellow)
            Spacer(Modifier.height(2.dp))
            McTextField(
                value = group,
                onValueChange = { if (it.length <= 24) group = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = "Ex. base, mines, farm",
                px = 1.25f,
                capitalization = KeyboardCapitalization.Sentences,
            )
            Spacer(Modifier.height(6.dp))
            McText("SET", px = 1.05f, color = McColors.Yellow)
            Spacer(Modifier.height(3.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val choices = (listOf("default") + sets).distinct()
                choices.forEach { s ->
                    McButton(
                        text = s,
                        onClick = { setName = s },
                        active = setName == s,
                        height = 22.dp, fontPx = 0.9f,
                    )
                }
                McButton(
                    text = if (temporary) "TEMPORAIRE: OUI" else "TEMPORAIRE: NON",
                    onClick = { temporary = !temporary },
                    active = temporary,
                    height = 22.dp, fontPx = 0.9f,
                )
            }
            Spacer(Modifier.height(4.dp))
            McText("Temporaire : supprime automatiquement a l'arrivee.", px = 0.85f, color = McColors.TextDim)
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                McButton("ANNULER", onDismiss, height = 26.dp, fontPx = 1.1f)
                McButton(
                    "VALIDER",
                    {
                        onConfirm(
                            name.trim().ifBlank { initialName },
                            color,
                            icon,
                            group.trim(),
                            setName.trim().ifBlank { "default" },
                            temporary,
                        )
                    },
                    height = 26.dp, fontPx = 1.1f,
                )
            }
        }
    }
}

@Composable
private fun AppearanceDialog(map: MapUi, vm: MineSideViewModel, onDismiss: () -> Unit) {
    val app = map.appearance
    McDialog(onDismiss = onDismiss, title = "APPARENCE DE LA CARTE", width = 420.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 440.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            McText("STYLE", px = 1.05f, color = McColors.Yellow)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for (s in 0..3) {
                    McButton(
                        text = mapStyleName(s),
                        onClick = { vm.updateAppearance { it.copy(style = s) } },
                        active = app.style == s,
                        height = 22.dp, fontPx = 0.95f,
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                McButton(
                    text = if (app.round) "FORME: RONDE" else "FORME: CARREE",
                    onClick = { vm.updateAppearance { it.copy(round = !it.round) } },
                    active = app.round,
                    height = 22.dp, fontPx = 0.95f,
                )
                McButton(
                    text = if (app.antialias) "ANTIALIAS: OUI" else "ANTIALIAS: NON",
                    onClick = { vm.updateAppearance { it.copy(antialias = !it.antialias) } },
                    active = app.antialias,
                    height = 22.dp, fontPx = 0.95f,
                )
            }
            Spacer(Modifier.height(6.dp))
            StepperRow(
                "TAILLE MINI-CARTE", String.format(Locale.ROOT, "%.1f", app.minimapSize),
                onMinus = { vm.updateAppearance { it.copy(minimapSize = it.minimapSize - 0.1f) } },
                onPlus = { vm.updateAppearance { it.copy(minimapSize = it.minimapSize + 0.1f) } },
            )
            StepperRow(
                "PORTEE MINI-CARTE (BLOCS)", "${app.minimapBlocks}",
                onMinus = { vm.updateAppearance { it.copy(minimapBlocks = (it.minimapBlocks - 32).coerceIn(64, 384)) } },
                onPlus = { vm.updateAppearance { it.copy(minimapBlocks = (it.minimapBlocks + 32).coerceIn(64, 384)) } },
            )
            StepperRow(
                "OPACITE", String.format(Locale.ROOT, "%.2f", app.opacity),
                onMinus = { vm.updateAppearance { it.copy(opacity = it.opacity - 0.05f) } },
                onPlus = { vm.updateAppearance { it.copy(opacity = it.opacity + 0.05f) } },
            )
            StepperRow(
                "TAILLE TEXTE", String.format(Locale.ROOT, "%.2f", app.textScale),
                onMinus = { vm.updateAppearance { it.copy(textScale = it.textScale - 0.05f) } },
                onPlus = { vm.updateAppearance { it.copy(textScale = it.textScale + 0.05f) } },
            )
            Spacer(Modifier.height(4.dp))
            McText("CADRE", px = 1.05f, color = McColors.Yellow)
            Spacer(Modifier.height(3.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FRAME_COLORS.forEach { c ->
                    val selected = c == app.frameColorArgb
                    Box(
                        Modifier
                            .size(24.dp)
                            .background(Color(c))
                            .border(if (selected) 3.dp else 1.dp, if (selected) Color.White else Color(0xFF555555))
                            .clickable { vm.updateAppearance { it.copy(frameColorArgb = c) } },
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                McButton(
                    text = if (app.hideInMenus) "MASQUER DANS MENUS: OUI" else "MASQUER DANS MENUS: NON",
                    onClick = { vm.updateAppearance { it.copy(hideInMenus = !it.hideInMenus) } },
                    active = app.hideInMenus,
                    height = 22.dp, fontPx = 0.9f,
                )
                McButton(
                    text = if (app.previewTerrain) "APERCU GRAINE: OUI" else "APERCU GRAINE: NON",
                    onClick = { vm.updateAppearance { it.copy(previewTerrain = !it.previewTerrain) } },
                    active = app.previewTerrain,
                    height = 22.dp, fontPx = 0.9f,
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                McButton("FERMER", onDismiss, height = 26.dp, fontPx = 1.1f)
            }
        }
    }
}

@Composable
private fun RadarDialog(map: MapUi, vm: MineSideViewModel, onDismiss: () -> Unit) {
    val r = map.radar
    McDialog(onDismiss = onDismiss, title = "RADAR D'ENTITES", width = 400.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 400.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            ToggleRow("JOUEURS", r.players) { v -> vm.updateRadar { it.copy(players = v) } }
            ToggleRow("HOSTILES + BOSS", r.hostiles) { v -> vm.updateRadar { it.copy(hostiles = v) } }
            ToggleRow("PASSIFS", r.passives) { v -> vm.updateRadar { it.copy(passives = v) } }
            ToggleRow("OBJETS AU SOL", r.items) { v -> vm.updateRadar { it.copy(items = v) } }
            ToggleRow("ATTENUER SELON HAUTEUR", r.heightFade) { v -> vm.updateRadar { it.copy(heightFade = v) } }
            StepperRow(
                "NOMBRE MAX", r.maxCount.toString(),
                onMinus = { vm.updateRadar { it.copy(maxCount = it.maxCount - 4) } },
                onPlus = { vm.updateRadar { it.copy(maxCount = it.maxCount + 4) } },
            )
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                McButton("FERMER", onDismiss, height = 26.dp, fontPx = 1.1f)
            }
        }
    }
}

@Composable
private fun MapManageDialog(map: MapUi, vm: MineSideViewModel, onDismiss: () -> Unit) {
    var confirmClear by remember { mutableStateOf(0) }
    McDialog(onDismiss = onDismiss, title = "GESTION DE LA CARTE", width = 410.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 410.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            McText("Base locale : ${map.storedChunks} chunks - ${map.storeBytes / 1024} Ko", px = 1.1f, color = McColors.Aqua)
            McText("Affichage : ${map.chunks.size} chunks - ${map.waypoints.size} waypoints", px = 1.0f, color = McColors.TextDim)
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                McButton("ACTUALISER", { vm.refreshMapStoreStats() }, height = 24.dp, fontPx = 0.95f)
                McButton("COMPACTER", { vm.optimizeMapStore() }, height = 24.dp, fontPx = 0.95f)
                McButton("SAUVEGARDER", { vm.backupMapStore() }, height = 24.dp, fontPx = 0.95f)
                McButton("RESTAURER", { vm.restoreMapStore() }, height = 24.dp, fontPx = 0.95f)
            }
            Spacer(Modifier.height(10.dp))
            McText("SETS DE WAYPOINTS", px = 1.05f, color = McColors.Yellow)
            Spacer(Modifier.height(3.dp))
            var newSet by remember { mutableStateOf("") }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                McTextField(
                    value = newSet,
                    onValueChange = { if (it.length <= 24) newSet = it },
                    modifier = Modifier.weight(1f),
                    placeholder = "Nouveau set",
                    px = 1.0f,
                )
                McButton(
                    "CREER",
                    {
                        if (newSet.isNotBlank()) {
                            vm.createWaypointSet(newSet)
                            newSet = ""
                        }
                    },
                    enabled = newSet.isNotBlank(),
                    height = 22.dp, fontPx = 0.95f,
                )
            }
            var renameFrom by remember { mutableStateOf<String?>(null) }
            var renameTo by remember { mutableStateOf("") }
            map.waypointSets.forEach { set ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    McText(
                        set.name + if (set.enabled) "" else " (off)",
                        px = 1.0f,
                        color = if (set.enabled) McColors.Aqua else McColors.TextDim,
                        modifier = Modifier.weight(1f),
                    )
                    if (renameFrom == set.name) {
                        McTextField(
                            value = renameTo,
                            onValueChange = { if (it.length <= 24) renameTo = it },
                            modifier = Modifier.weight(1f),
                            placeholder = "Nouveau nom",
                            px = 1.0f,
                        )
                        McButton(
                            "OK",
                            {
                                vm.renameWaypointSet(set.name, renameTo)
                                renameFrom = null
                            },
                            enabled = renameTo.isNotBlank(),
                            height = 20.dp, fontPx = 0.9f,
                        )
                        McButton("ANNULER", { renameFrom = null }, height = 20.dp, fontPx = 0.9f)
                    } else if (set.name != "default") {
                        McButton(
                            "RENOMMER",
                            {
                                renameFrom = set.name
                                renameTo = set.name
                            },
                            height = 20.dp, fontPx = 0.9f,
                        )
                        McButton(
                            "SUPPRIMER",
                            { vm.deleteWaypointSet(set.name) },
                            height = 20.dp, fontPx = 0.9f,
                        )
                    }
                }
            }
            McText(
                "Supprimer un set supprime ses waypoints. Le set default n'est pas renommable.",
                px = 0.85f, color = McColors.TextDim,
            )
            Spacer(Modifier.height(10.dp))
            McText("EFFACEMENT", px = 1.05f, color = McColors.Yellow)
            Spacer(Modifier.height(3.dp))
            if (confirmClear == 0) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    McButton("EFFACER DIMENSION", { confirmClear = 1 }, height = 24.dp, fontPx = 0.95f)
                    McButton("EFFACER MONDE", { confirmClear = 2 }, height = 24.dp, fontPx = 0.95f)
                }
            } else {
                val whole = confirmClear == 2
                McText(
                    if (whole) "Confirmer : effacer toute la carte de ce monde (toutes dimensions) ?"
                    else "Confirmer : effacer la carte de cette dimension ?",
                    px = 1.0f, color = McColors.Yellow,
                )
                Spacer(Modifier.height(3.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    McButton(
                        "CONFIRMER",
                        {
                            vm.clearCurrentMap(whole)
                            confirmClear = 0
                        },
                        height = 24.dp, fontPx = 0.95f,
                    )
                    McButton("ANNULER", { confirmClear = 0 }, height = 24.dp, fontPx = 0.95f)
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                McButton("FERMER", onDismiss, height = 26.dp, fontPx = 1.1f)
            }
        }
    }
}

@Composable
private fun ToggleRow(label: String, active: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        McText(label, px = 1.05f, color = if (active) McColors.Text else McColors.TextDim, modifier = Modifier.weight(1f))
        McButton(
            text = if (active) "OUI" else "NON",
            onClick = { onChange(!active) },
            active = active,
            height = 22.dp, fontPx = 0.95f,
        )
    }
}

@Composable
private fun StepperRow(label: String, value: String, onMinus: () -> Unit, onPlus: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        McText(label, px = 1.0f, color = McColors.Yellow, modifier = Modifier.weight(1f))
        McButton("-", onMinus, height = 22.dp, fontPx = 1.1f)
        McText(value, px = 1.05f, color = McColors.Text, modifier = Modifier.width(42.dp))
        McButton("+", onPlus, height = 22.dp, fontPx = 1.1f)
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

/** Entités visibles après filtres radar, triées par distance au joueur et bornées par maxCount. */
private fun visibleEntities(map: MapUi, player: PlayerUi?): List<EntityMark> {
    val r = map.radar
    return map.entities
        .filter { e ->
            val f = e.flags
            when {
                f and Protocol.ENTITY_PLAYER != 0 -> r.players
                f and Protocol.ENTITY_ITEM != 0 -> r.items
                f and (Protocol.ENTITY_HOSTILE or Protocol.ENTITY_BOSS) != 0 -> r.hostiles
                else -> r.passives
            }
        }
        .sortedBy { e ->
            if (player != null) {
                val dx = e.x - player.x
                val dz = e.z - player.z
                dx * dx + dz * dz
            } else 0.0
        }
        .take(r.maxCount.coerceAtLeast(1))
}

@Composable
private fun MapCanvas(
    map: MapUi,
    player: PlayerUi?,
    seed: Long,
    follow: Boolean,
    centerX: Double,
    centerZ: Double,
    pxPerBlock: Float,
    showGrid: Boolean,
    highlightEntityId: Int?,
    onViewport: (Double, Double, Float, Boolean) -> Unit,
    onLongPressWorld: (Double, Double) -> Unit,
    onTapEntity: (EntityMark?) -> Unit,
    onTapWaypoint: (Waypoint?) -> Unit,
    onNeedSeed: (String, Double, Double, Double, Double, Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val bitmapCache = remember { WeakHashMap<ChunkTile, ImageBitmap>() }
    val seedBitmapCache = remember { WeakHashMap<Any, ImageBitmap>() }
    val iconCache = remember { HashMap<String, ImageBitmap?>() }
    val labelPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            setShadowLayer(4f, 0f, 2f, android.graphics.Color.BLACK)
        }
    }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    val latestViewport by rememberUpdatedState(MapViewport(map, player, follow, centerX, centerZ, pxPerBlock))
    val latestCallbacks by rememberUpdatedState(MapCallbacks(onViewport, onLongPressWorld, onTapEntity, onTapWaypoint))
    val latestNeedSeed by rememberUpdatedState(onNeedSeed)
    val styleFilter = remember(map.appearance.style) { mapStyleFilter(map.appearance.style) }
    val previewOn = map.appearance.previewTerrain && seed != 0L && map.mode == Protocol.MAP_KIND_SURFACE
    val mapDimension = map.dimension

    // Demande les tuiles seed réelles couvrant la zone visible (aperçu de fond).
    // Clés stables : le centre et le zoom sont relus via latestViewport dans la boucle.
    LaunchedEffect(previewOn, mapDimension, canvasSize) {
        if (!previewOn || canvasSize.width <= 0 || canvasSize.height <= 0) return@LaunchedEffect
        while (isActive) {
            val vp = latestViewport
            val ppb = vp.pxPerBlock
            if (ppb > 0f) {
                val following = vp.follow && vp.player != null
                val cx = if (following) vp.player.x else vp.centerX
                val cz = if (following) vp.player.z else vp.centerZ
                val halfW = canvasSize.width / 2f / ppb
                val halfH = canvasSize.height / 2f / ppb
                latestNeedSeed(mapDimension, cx - halfW, cz - halfH, cx + halfW, cz + halfH, ppb)
            }
            delay(350)
        }
    }

    Canvas(
        modifier = modifier
            .onSizeChanged { canvasSize = it }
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
                    val anchorX = cx + (centroid.x - w / 2f) / oldPpb
                    val anchorZ = cz + (centroid.y - h / 2f) / oldPpb
                    if (following && !moved) {
                        cb.onViewport(cx, cz, newPpb, true)
                    } else {
                        val newCx = anchorX - (centroid.x + pan.x - w / 2f) / newPpb
                        val newCz = anchorZ - (centroid.y + pan.y - h / 2f) / newPpb
                        cb.onViewport(newCx, newCz, newPpb, false)
                    }
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { off ->
                        val vp = latestViewport
                        val cb = latestCallbacks
                        val w = size.width.toFloat()
                        val h = size.height.toFloat()
                        val ppb = vp.pxPerBlock
                        if (w <= 0f || h <= 0f || ppb <= 0f) return@detectTapGestures
                        val following = vp.follow && vp.player != null
                        val cx = if (following) vp.player.x else vp.centerX
                        val cz = if (following) vp.player.z else vp.centerZ
                        val threshold = 24.dp.toPx()
                        var best: EntityMark? = null
                        if (vp.map.entitiesEnabled) {
                            var bestDist = threshold
                            for (e in visibleEntities(vp.map, vp.player)) {
                                val sx = ((e.x - cx) * ppb + w / 2.0).toFloat()
                                val sy = ((e.z - cz) * ppb + h / 2.0).toFloat()
                                val d = kotlin.math.hypot((off.x - sx).toDouble(), (off.y - sy).toDouble()).toFloat()
                                if (d <= bestDist) {
                                    bestDist = d
                                    best = e
                                }
                            }
                        }
                        if (best != null) {
                            cb.onTapEntity(best)
                            return@detectTapGestures
                        }
                        // Seuls les waypoints manuels (dimension + sets actifs) ont une fiche sélectionnable ;
                        // les points auto ont des ids négatifs et sont aussi persistés comme waypoints manuels.
                        val disabledSets = WaypointLogic.disabledSetNames(vp.map.waypointSets)
                        val ways = vp.map.waypoints.filter {
                            it.dimension == vp.map.dimension && it.setName !in disabledSets
                        }
                        var bestWp: Waypoint? = null
                        var bestWpDist = threshold
                        for (wp in ways) {
                            val sx = ((wp.x - cx) * ppb + w / 2.0).toFloat()
                            val sy = ((wp.z - cz) * ppb + h / 2.0).toFloat()
                            val d = kotlin.math.hypot((off.x - sx).toDouble(), (off.y - sy).toDouble()).toFloat()
                            if (d <= bestWpDist) {
                                bestWpDist = d
                                bestWp = wp
                            }
                        }
                        if (bestWp != null) {
                            cb.onTapWaypoint(bestWp)
                        } else {
                            cb.onTapEntity(null)
                            cb.onTapWaypoint(null)
                        }
                    },
                    onLongPress = { off ->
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
                    },
                )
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
        val app = vp.map.appearance

        val halfWBlocks = w / 2f / ppb
        val halfHBlocks = h / 2f / ppb

        // 0) Aperçu de la graine réelle : tuiles de biomes atténuées sous la carte explorée.
        if (previewOn) {
            for (tile in vp.map.seedTiles.values) {
                if (tile.dimension != vp.map.dimension || tile.quartY != MineSideViewModel.SEED_MAP_QUART_Y) continue
                val bx0 = tile.blockX.toDouble()
                val bz0 = tile.blockZ.toDouble()
                val bs = tile.blockSize.toDouble()
                if (bx0 + bs < cx - halfWBlocks || bx0 > cx + halfWBlocks ||
                    bz0 + bs < cz - halfHBlocks || bz0 > cz + halfHBlocks
                ) continue
                val left = ((bx0 - cx) * ppb + w / 2.0)
                val top = ((bz0 - cz) * ppb + h / 2.0)
                val x0 = floor(left).toInt()
                val y0 = floor(top).toInt()
                val x1 = floor(left + bs * ppb).toInt()
                val y1 = floor(top + bs * ppb).toInt()
                val image = seedBitmapCache.getOrPut(tile) { tile.toBitmap().asImageBitmap() }
                drawImage(
                    image = image,
                    dstOffset = IntOffset(x0, y0),
                    dstSize = IntSize((x1 - x0).coerceAtLeast(1), (y1 - y0).coerceAtLeast(1)),
                    alpha = 0.30f,
                    filterQuality = FilterQuality.None,
                )
            }
            // Terrain texturé de la seed (chunks calculés à fort zoom) par-dessus les biomes.
            for (terrain in vp.map.seedTerrain.values) {
                val src = terrain.source ?: continue
                if (src.dimension != vp.map.dimension) continue
                val bx0 = terrain.chunkX * 16.0
                val bz0 = terrain.chunkZ * 16.0
                if (bx0 + 16.0 < cx - halfWBlocks || bx0 > cx + halfWBlocks ||
                    bz0 + 16.0 < cz - halfHBlocks || bz0 > cz + halfHBlocks
                ) continue
                val left = ((bx0 - cx) * ppb + w / 2.0)
                val top = ((bz0 - cz) * ppb + h / 2.0)
                val x0 = floor(left).toInt()
                val y0 = floor(top).toInt()
                val x1 = floor(left + 16.0 * ppb).toInt()
                val y1 = floor(top + 16.0 * ppb).toInt()
                val image = seedBitmapCache.getOrPut(terrain) {
                    (MapTextures.chunkBitmap(terrain) ?: terrain.toBitmap()).asImageBitmap()
                }
                drawImage(
                    image = image,
                    dstOffset = IntOffset(x0, y0),
                    dstSize = IntSize((x1 - x0).coerceAtLeast(1), (y1 - y0).coerceAtLeast(1)),
                    alpha = 0.30f,
                    filterQuality = FilterQuality.None,
                )
            }
        }

        // 1) Chunks explorés visibles (bitmap 16x16 sans interpolation).
        val minCx = floor((cx - halfWBlocks) / 16.0).toInt() - 1
        val maxCx = floor((cx + halfWBlocks) / 16.0).toInt() + 1
        val minCz = floor((cz - halfHBlocks) / 16.0).toInt() - 1
        val maxCz = floor((cz + halfHBlocks) / 16.0).toInt() + 1
        for (ccx in minCx..maxCx) {
            for (ccz in minCz..maxCz) {
                val key = ChunkTile.keyOf(ccx, ccz)
                val tile = vp.map.chunks[key] ?: continue
                val left = ((ccx * 16.0 - cx) * ppb + w / 2.0)
                val top = ((ccz * 16.0 - cz) * ppb + h / 2.0)
                val x0 = floor(left).toInt()
                val y0 = floor(top).toInt()
                val x1 = floor(left + 16.0 * ppb).toInt()
                val y1 = floor(top + 16.0 * ppb).toInt()
                val image = bitmapCache.getOrPut(tile) {
                    val tex = if (tile.kind == Protocol.MAP_KIND_SURFACE && tile.source != null) {
                        MapTextures.chunkBitmap(tile)
                    } else null
                    (tex ?: tile.toBitmap()).asImageBitmap()
                }
                drawImage(
                    image = image,
                    dstOffset = IntOffset(x0, y0),
                    dstSize = IntSize((x1 - x0).coerceAtLeast(1), (y1 - y0).coerceAtLeast(1)),
                    alpha = app.opacity,
                    colorFilter = styleFilter,
                    filterQuality = if (tile.kind == Protocol.MAP_KIND_SURFACE && ppb > 1.5f) FilterQuality.Low else FilterQuality.None,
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

        // 2) Entités proches (radar) : visages/icônes Minecraft entourés d'un fin anneau clair.
        if (vp.map.entitiesEnabled) {
            val radar = vp.map.radar
            val entities = visibleEntities(vp.map, vp.player)
            val iconPx = 15.dp.toPx()
            labelPaint.textSize = 10.sp.toPx()
            val playerY = vp.player?.y
            for (e in entities) {
                val sx = ((e.x - cx) * ppb + w / 2.0).toFloat()
                val sy = ((e.z - cz) * ppb + h / 2.0).toFloat()
                if (sx < -24f || sy < -24f || sx > w + 24f || sy > h + 24f) continue
                val fade = if (radar.heightFade && playerY != null) {
                    (1.0 - abs(e.y - playerY) / 64.0 * 0.7).coerceIn(0.28, 1.0).toFloat()
                } else 1f
                val boss = e.flags and Protocol.ENTITY_BOSS != 0
                val isPlayer = e.flags and Protocol.ENTITY_PLAYER != 0
                val isItem = e.flags and Protocol.ENTITY_ITEM != 0
                val icon = when {
                    isItem && e.detail.isNotBlank() -> {
                        if (!iconCache.containsKey("item:${e.detail}")) iconCache["item:${e.detail}"] = McAssets.itemIcon(e.detail)?.asImageBitmap()
                        iconCache["item:${e.detail}"]
                    }
                    isPlayer -> {
                        if (!iconCache.containsKey("face:player")) iconCache["face:player"] = McAssets.entityFace("player")?.asImageBitmap()
                        iconCache["face:player"]
                    }
                    else -> {
                        val k = "face:${e.typeId}"
                        if (!iconCache.containsKey(k)) iconCache[k] = McAssets.entityFace(e.typeId)?.asImageBitmap()
                        iconCache[k]
                    }
                }
                val center = Offset(sx, sy)
                if (icon != null) {
                    val half = iconPx * (if (boss) 0.65f else 0.52f) * fade
                    drawEntityMarker(
                        center = center,
                        half = half,
                        icon = icon,
                        fade = fade,
                        ringArgb = if (isPlayer) e.teamColor else null,
                        highlight = e.id == highlightEntityId,
                        fallback = Color(entityColor(e.flags)),
                    )
                } else {
                    val bossScale = if (boss) 1.5f else 1f
                    drawEntityMarker(
                        center = center,
                        half = 6.dp.toPx() * bossScale * fade,
                        icon = null,
                        fade = fade,
                        ringArgb = null,
                        highlight = e.id == highlightEntityId,
                        fallback = Color(entityColor(e.flags)),
                    )
                }
                val label = when {
                    e.name.isNotBlank() -> e.name
                    isItem && e.detail.isNotBlank() -> prettifyId(e.detail)
                    else -> ""
                }
                if (label.isNotBlank()) {
                    drawContext.canvas.nativeCanvas.drawText(
                        label.take(18),
                        sx + iconPx * 0.45f + 3.dp.toPx(),
                        sy + 3.dp.toPx(),
                        labelPaint,
                    )
                }
            }
        }

        // 3) Waypoints (manuels + points automatiques) : épingles propres + nom + distance.
        labelPaint.textSize = 12.sp.toPx()
        val combined = WaypointLogic.mapWaypoints(
            vp.map.waypoints, vp.map.autoMarks, vp.map.dimension, vp.map.waypointSets,
        )
        val selectedId = vp.map.selectedWaypointId
        val trackedId = vp.map.trackedWaypointId
        val pl = vp.player
        for (wp in combined) {
            val sx = ((wp.x - cx) * ppb + w / 2.0).toFloat()
            val sy = ((wp.z - cz) * ppb + h / 2.0).toFloat()
            if (sx < -80f || sy < -40f || sx > w + 80f || sy > h + 40f) continue
            val wpIcon = if (wp.icon.isNotBlank()) {
                if (!iconCache.containsKey("wp:${wp.icon}")) iconCache["wp:${wp.icon}"] = McAssets.waypointIcon(wp.icon)?.asImageBitmap()
                iconCache["wp:${wp.icon}"]
            } else null
            val radius = if (wpIcon != null) 7.dp.toPx() else 5.6.dp.toPx()
            drawWaypointPin(
                center = Offset(sx, sy),
                colorArgb = wp.colorArgb,
                radius = radius,
                icon = wpIcon,
                selected = wp.id == selectedId,
                tracked = wp.id == trackedId,
            )
            labelPaint.textSize = 12.sp.toPx()
            drawContext.canvas.nativeCanvas.drawText(
                wp.name.take(18),
                sx + 9.dp.toPx(),
                sy - 1.dp.toPx(),
                labelPaint,
            )
            if (pl != null && wp.dimension == vp.map.dimension) {
                val d = WaypointLogic.horizontalDistance(wp, pl.x, pl.z)
                labelPaint.textSize = 10.sp.toPx()
                drawContext.canvas.nativeCanvas.drawText(
                    "${oneDecimal(d)} m",
                    sx + 9.dp.toPx(),
                    sy + 10.dp.toPx(),
                    labelPaint,
                )
            }
        }
        labelPaint.textSize = 12.sp.toPx()

        // Indicateur de suivi : flèche orange devant le joueur, orientée vers le waypoint suivi.
        val p = vp.player
        val trackedWp = if (trackedId != null) combined.firstOrNull { it.id == trackedId && it.dimension == vp.map.dimension } else null
        if (p != null && trackedWp != null) {
            val psx = ((p.x - cx) * ppb + w / 2.0).toFloat()
            val psy = ((p.z - cz) * ppb + h / 2.0).toFloat()
            val ang = WaypointLogic.screenAngleTo(p.x, p.z, trackedWp.x, trackedWp.z)
            val offPx = 25.dp.toPx()
            val ac = Offset(psx + sin(ang) * offPx, psy - cos(ang) * offPx)
            drawArrowMarker(
                center = ac,
                size = 5.5.dp.toPx(),
                fill = Color(0xFFFFB020),
                outline = Color.White,
                outlineW = 1.4.dp.toPx(),
                angleRad = ang,
                halo = false,
            )
        }

        // 4) Marqueur joueur orienté (lacet MC : 0 = sud +Z, 90 = ouest -X).
        if (p != null) {
            val sx = ((p.x - cx) * ppb + w / 2.0).toFloat()
            val sy = ((p.z - cz) * ppb + h / 2.0).toFloat()
            drawArrowMarker(
                center = Offset(sx, sy),
                size = 10.dp.toPx(),
                fill = Color(0xFF2F9BFF),
                outline = Color.White,
                outlineW = 2.dp.toPx(),
                angleRad = Math.toRadians((p.yaw + 180f).toDouble()).toFloat(),
                halo = true,
            )
        }
    }
}
