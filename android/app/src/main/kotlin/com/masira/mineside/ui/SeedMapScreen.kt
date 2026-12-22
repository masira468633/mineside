package com.masira.mineside.ui

import android.graphics.Paint
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.masira.mineside.MineSideViewModel
import com.masira.mineside.UiState
import com.masira.mineside.map.ChunkTile
import com.masira.mineside.map.MapTextures
import com.masira.mineside.map.SeedReliefTile
import com.masira.mineside.map.SeedStructure
import com.masira.mineside.map.SeedTile
import com.masira.mineside.map.WaypointLogic
import com.masira.mineside.protocol.Protocol
import com.masira.mineside.ui.mc.McAssets
import com.masira.mineside.ui.mc.McButton
import com.masira.mineside.ui.mc.McChip
import com.masira.mineside.ui.mc.McColors
import com.masira.mineside.ui.mc.McText
import com.masira.mineside.ui.mc.McTextField
import java.util.Locale
import java.util.WeakHashMap
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

private const val SEED_MIN_PPB = 0.05f
private const val SEED_MAX_PPB = 16f
private const val SEED_STRUCT_HIDE_PPB = 0.22f

private data class SeedTapState(
    val centerX: Double,
    val centerZ: Double,
    val ppb: Float,
    val measureMode: Boolean,
    val structures: List<SeedStructure>,
    val hasA: Boolean,
    val hasB: Boolean,
)

private val SEED_DIMENSIONS = listOf(
    "minecraft:overworld" to "SURFACE",
    "minecraft:the_nether" to "NETHER",
    "minecraft:the_end" to "END",
)

/**
 * Carte plein écran des biomes de la graine (façon seed map) : tuiles réelles calculées par le PC,
 * zoom/déplacement libre, marqueur joueur, waypoints, légende et recherche de biome.
 */
@Composable
fun SeedMapScreen(state: UiState, vm: MineSideViewModel, onDismiss: () -> Unit) {
    val map by vm.mapState.collectAsStateWithLifecycle()
    val world = state.world
    val player = state.player

    // Retour Android : ferme la carte seed au lieu de quitter l'app.
    BackHandler(enabled = true, onBack = onDismiss)

    var dimension by rememberSaveable { mutableStateOf(world?.dimension ?: map.dimension) }
    var manualDim by rememberSaveable { mutableStateOf(false) }
    var centerX by rememberSaveable { mutableStateOf(player?.x ?: 0.0) }
    var centerZ by rememberSaveable { mutableStateOf(player?.z ?: 0.0) }
    var ppb by rememberSaveable { mutableStateOf(0.6f) }
    var showLegend by rememberSaveable { mutableStateOf(true) }
    var showStructures by rememberSaveable { mutableStateOf(true) }
    var biomeQuery by rememberSaveable { mutableStateOf("") }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var layerRelief by rememberSaveable { mutableStateOf(false) }
    var showGrid by rememberSaveable { mutableStateOf(false) }
    var showSearch by rememberSaveable { mutableStateOf(false) }
    var showGoto by rememberSaveable { mutableStateOf(false) }
    var measureMode by rememberSaveable { mutableStateOf(false) }
    var measureAx by rememberSaveable { mutableStateOf(Double.NaN) }
    var measureAz by rememberSaveable { mutableStateOf(Double.NaN) }
    var measureBx by rememberSaveable { mutableStateOf(Double.NaN) }
    var measureBz by rememberSaveable { mutableStateOf(Double.NaN) }
    var hiddenFamilies by remember { mutableStateOf(emptySet<String>()) }
    var selectedStructure by remember { mutableStateOf<SeedStructure?>(null) }
    // Suit le changement de dimension du joueur tant qu'il n'a pas choisi manuellement.
    LaunchedEffect(world?.dimension) {
        val d = world?.dimension
        if (!manualDim && d != null) dimension = d
    }
    LaunchedEffect(layerRelief) { vm.setSeedReliefActive(layerRelief) }
    DisposableEffect(Unit) { onDispose { vm.setSeedReliefActive(false) } }
    LaunchedEffect(dimension) {
        selectedStructure = null
        vm.clearSeedSearch()
    }
    val latestSeedView by rememberUpdatedState(Triple(centerX, centerZ, ppb))

    val seedBitmapCache = remember { WeakHashMap<SeedTile, ImageBitmap>() }
    val terrainBitmapCache = remember { WeakHashMap<ChunkTile, ImageBitmap>() }
    val reliefBitmapCache = remember { WeakHashMap<SeedReliefTile, ImageBitmap>() }
    val iconCache = remember { HashMap<String, ImageBitmap?>() }
    val labelPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            setShadowLayer(4f, 0f, 2f, android.graphics.Color.BLACK)
        }
    }

    val dimTiles = remember(map.seedTiles, dimension) {
        map.seedTiles.values
            .filter { it.dimension == dimension && it.quartY == MineSideViewModel.SEED_MAP_QUART_Y }
            .sortedByDescending { it.stepQuarts }
    }
    val terrainTiles = remember(map.seedTerrain, dimension) {
        map.seedTerrain.values.filter { it.source?.dimension == dimension }
    }
    val reliefTiles = remember(map.seedRelief, dimension) {
        map.seedRelief.values.filter { it.dimension == dimension }
    }
    val dimStructures = remember(map.seedStructures, dimension) {
        map.seedStructures.entries
            .filter { it.key.startsWith("$dimension|") }
            .flatMap { it.value }
            .distinctBy { "${it.id}|${it.chunkX}|${it.chunkZ}" }
    }
    val drawnStructures = remember(dimStructures, hiddenFamilies, showStructures, ppb) {
        if (!showStructures || ppb < SEED_STRUCT_HIDE_PPB) emptyList()
        else dimStructures.filter { SeedStructureIcons.family(it) !in hiddenFamilies }
    }
    val tapState by rememberUpdatedState(
        SeedTapState(
            centerX, centerZ, ppb, measureMode, drawnStructures,
            !measureAx.isNaN(), !measureBx.isNaN(),
        ),
    )
    val centerBiome = remember(dimTiles, centerX, centerZ) {
        val qx = floor(centerX / 4.0).toInt()
        val qz = floor(centerZ / 4.0).toInt()
        dimTiles.lastOrNull { it.covers(qx, qz) }?.biomeIdAt(qx, MineSideViewModel.SEED_MAP_QUART_Y, qz)
    }
    val centerHeight = remember(reliefTiles, centerX, centerZ) {
        val ix = floor(centerX).toInt()
        val iz = floor(centerZ).toInt()
        reliefTiles.firstOrNull {
            ix >= it.blockX && ix < it.blockX + it.spanBlocks && iz >= it.blockZ && iz < it.blockZ + it.spanBlocks
        }?.heightAt(ix, iz)
    }
    val biomeEntries = remember(map.seedTiles, dimension) {
        val colors = HashMap<String, Int>()
        for (t in map.seedTiles.values) {
            if (t.dimension != dimension || t.quartY != MineSideViewModel.SEED_MAP_QUART_Y) continue
            for (i in t.palette.indices) {
                val id = t.biomeIds.getOrNull(i) ?: continue
                if (id !in colors) colors[id] = t.palette[i]
            }
        }
        colors.entries.map { it.key to it.value }.sortedBy { prettifyId(it.first) }
    }

    // Toutes les tuiles visibles (et les manquantes) sont demandées au PC, avec relance périodique.
    // Clés stables (dimension + taille du canvas) : centre et zoom relus via latestSeedView.
    LaunchedEffect(dimension, canvasSize) {
        if (canvasSize.width <= 0 || canvasSize.height <= 0) return@LaunchedEffect
        while (isActive) {
            val (cx, cz, scale) = latestSeedView
            if (scale > 0f) {
                val halfW = canvasSize.width / 2f / scale
                val halfH = canvasSize.height / 2f / scale
                vm.ensureSeedTiles(dimension, cx - halfW, cz - halfH, cx + halfW, cz + halfH, pxPerBlock = scale)
            }
            delay(800)
        }
    }

    val seedZero = world != null && world.seed == 0L
    val unavailable = map.seedUnavailable || seedZero
    val unsupported = (state.capabilities and Protocol.CAP_SEED_MAP) == 0

    Column(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF07090C))
            .padding(horizontal = 8.dp, vertical = 5.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            McText("CARTE SEED", px = 1.25f, color = McColors.Aqua)
            SEED_DIMENSIONS.forEach { (id, label) ->
                McButton(
                    text = label,
                    onClick = {
                        dimension = id
                        manualDim = true
                    },
                    active = dimension == id,
                    height = 22.dp, fontPx = 0.95f,
                )
            }
            McButton("+", { ppb = (ppb * 1.4f).coerceAtMost(SEED_MAX_PPB) }, height = 22.dp, fontPx = 1.2f)
            McButton("-", { ppb = (ppb / 1.4f).coerceAtLeast(SEED_MIN_PPB) }, height = 22.dp, fontPx = 1.2f)
            McButton(
                "JOUEUR",
                {
                    player?.let {
                        centerX = it.x
                        centerZ = it.z
                        world?.dimension?.let { d ->
                            dimension = d
                            manualDim = false
                        }
                    }
                },
                enabled = player != null,
                height = 22.dp, fontPx = 0.95f,
            )
            McButton(
                "STRUCTURES",
                { showStructures = !showStructures },
                active = showStructures,
                height = 22.dp, fontPx = 0.95f,
            )
            McButton(
                "LEGENDE",
                { showLegend = !showLegend },
                active = showLegend,
                height = 22.dp, fontPx = 0.95f,
            )
            McButton(
                "RELIEF",
                { layerRelief = !layerRelief },
                active = layerRelief,
                height = 22.dp, fontPx = 0.95f,
            )
            McButton(
                "MESURE",
                {
                    measureMode = !measureMode
                    if (!measureMode) {
                        measureAx = Double.NaN
                        measureAz = Double.NaN
                        measureBx = Double.NaN
                        measureBz = Double.NaN
                    }
                },
                active = measureMode,
                height = 22.dp, fontPx = 0.95f,
            )
            McButton(
                "GRILLE",
                { showGrid = !showGrid },
                active = showGrid,
                height = 22.dp, fontPx = 0.95f,
            )
            McButton(
                "ALLER A",
                {
                    showGoto = !showGoto
                    if (showGoto) {
                        showSearch = false
                        selectedStructure = null
                    }
                },
                active = showGoto,
                height = 22.dp, fontPx = 0.95f,
            )
            McButton(
                "RECHERCHE",
                {
                    showSearch = !showSearch
                    if (showSearch) {
                        showGoto = false
                        selectedStructure = null
                        measureMode = false
                    }
                },
                active = showSearch,
                height = 22.dp, fontPx = 0.95f,
            )
            McButton("FERMER", onDismiss, height = 22.dp, fontPx = 0.95f)
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 3.dp)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            McText(
                "X ${String.format(Locale.ROOT, "%.0f", centerX)} Z ${String.format(Locale.ROOT, "%.0f", centerZ)}" +
                    " · zoom ${String.format(Locale.ROOT, "%.2f", ppb)}",
                px = 0.95f, color = McColors.TextDim,
            )
            McChip(prettifyId(centerBiome ?: "?"), McColors.Aqua)
            if (centerHeight != null) McChip("Y $centerHeight", McColors.Yellow)
            McChip("${dimTiles.size} tuiles · ${terrainTiles.size} terrain", McColors.TextDim)
            if (layerRelief) McChip("${reliefTiles.size} relief", McColors.TextDim)
            if (dimStructures.isNotEmpty()) McChip("${dimStructures.size} structures", McColors.Yellow)
            if (world != null) McChip("Graine ${world.seed}", McColors.TextDim)
        }

        if (unavailable || unsupported) {
            McText(
                when {
                    unsupported -> "Carte seed indisponible : mets a jour le mod PC (protocole P4)."
                    seedZero -> "Graine indisponible : le serveur multijoueur ne transmet pas la graine (fonctionne en solo)."
                    else -> "Le PC a signale que la graine n'est pas accessible (multijoueur ou dimension inconnue)."
                },
                px = 0.95f,
                color = McColors.Yellow,
                modifier = Modifier.padding(top = 3.dp),
            )
        }

        Box(
            Modifier
                .padding(top = 4.dp)
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds()
                .background(Color(0xFF0B1016)),
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .onSizeChanged { canvasSize = it }
                    .pointerInput(Unit) {
                        detectTransformGestures { centroid, pan, zoom, _ ->
                            val old = ppb
                            val next = (old * zoom).coerceIn(SEED_MIN_PPB, SEED_MAX_PPB)
                            val w = canvasSize.width.toFloat()
                            val h = canvasSize.height.toFloat()
                            if (w <= 0f || h <= 0f || old <= 0f) return@detectTransformGestures
                            val anchorX = centerX + (centroid.x - w / 2f) / old
                            val anchorZ = centerZ + (centroid.y - h / 2f) / old
                            centerX = anchorX - (centroid.x + pan.x - w / 2f) / next
                            centerZ = anchorZ - (centroid.y + pan.y - h / 2f) / next
                            ppb = next
                        }
                    }
                    .pointerInput(Unit) {
                        detectTapGestures { pos ->
                            val ts = tapState
                            val wpx = size.width.toFloat()
                            val hpx = size.height.toFloat()
                            if (wpx <= 0f || hpx <= 0f || ts.ppb <= 0f) return@detectTapGestures
                            val wx = ts.centerX + (pos.x - wpx / 2f) / ts.ppb
                            val wz = ts.centerZ + (pos.y - hpx / 2f) / ts.ppb
                            if (ts.measureMode) {
                                if (!ts.hasA || ts.hasB) {
                                    measureAx = wx
                                    measureAz = wz
                                    measureBx = Double.NaN
                                    measureBz = Double.NaN
                                } else {
                                    measureBx = wx
                                    measureBz = wz
                                }
                                return@detectTapGestures
                            }
                            val threshold = 22.dp.toPx()
                            val threshold2 = threshold * threshold
                            var best: SeedStructure? = null
                            var bestD2 = threshold2.toDouble()
                            for (s in ts.structures) {
                                val dx = (s.locateX - wx) * ts.ppb
                                val dz = (s.locateZ - wz) * ts.ppb
                                val d2 = dx * dx + dz * dz
                                if (d2 <= bestD2) {
                                    bestD2 = d2
                                    best = s
                                }
                            }
                            if (best != null) {
                                selectedStructure = best
                                showSearch = false
                                showGoto = false
                            } else {
                                selectedStructure = null
                            }
                        }
                    },
            ) {
                val w = size.width
                val h = size.height
                val scale = ppb
                if (w <= 0f || h <= 0f || scale <= 0f) return@Canvas
                val cx = centerX
                val cz = centerZ

                // Tuiles de biomes réelles.
                for (tile in dimTiles) {
                    val left = ((tile.blockX - cx) * scale + w / 2.0)
                    val top = ((tile.blockZ - cz) * scale + h / 2.0)
                    val bs = tile.blockSize * scale
                    val x0 = floor(left).toInt()
                    val y0 = floor(top).toInt()
                    val x1 = floor(left + bs).toInt()
                    val y1 = floor(top + bs).toInt()
                    if (x1 < 0 || y1 < 0 || x0 > w || y0 > h) continue
                    val dstW = (x1 - x0).coerceAtLeast(1)
                    val dstH = (y1 - y0).coerceAtLeast(1)
                    val image = seedBitmapCache.getOrPut(tile) { tile.toBitmap().asImageBitmap() }
                    drawImage(
                        image = image,
                        dstOffset = IntOffset(x0, y0),
                        dstSize = IntSize(dstW, dstH),
                        filterQuality = FilterQuality.None,
                    )
                    if (bs > 24f && ppb < 0.5f) {
                        drawRect(
                            color = Color(0x18FFFFFF),
                            topLeft = Offset(x0.toFloat(), y0.toFloat()),
                            size = Size(dstW.toFloat(), dstH.toFloat()),
                            style = Stroke(1f),
                        )
                    }
                }

                // Calque Relief (altitudes réelles, hypsométrie + ombrage) par-dessus les biomes.
                if (layerRelief) {
                    for (tile in reliefTiles) {
                        val left = ((tile.blockX - cx) * scale + w / 2.0)
                        val top = ((tile.blockZ - cz) * scale + h / 2.0)
                        val bs = tile.spanBlocks * scale
                        if (left + bs < 0 || top + bs < 0 || left > w || top > h) continue
                        val x0 = floor(left).toInt()
                        val y0 = floor(top).toInt()
                        val x1 = floor(left + bs).toInt()
                        val y1 = floor(top + bs).toInt()
                        val image = reliefBitmapCache.getOrPut(tile) { tile.toBitmap().asImageBitmap() }
                        drawImage(
                            image = image,
                            dstOffset = IntOffset(x0, y0),
                            dstSize = IntSize((x1 - x0).coerceAtLeast(1), (y1 - y0).coerceAtLeast(1)),
                            filterQuality = FilterQuality.Low,
                        )
                    }
                }

                // Terrain détaillé (vraies textures de blocs) par-dessus les biomes uniquement à fort zoom.
                if (scale >= MineSideViewModel.SEED_TERRAIN_MIN_PPB) for (tile in terrainTiles) {
                    val bx0 = tile.chunkX * 16.0
                    val bz0 = tile.chunkZ * 16.0
                    if (bx0 + 16.0 < cx - w / 2.0 / scale || bx0 > cx + w / 2.0 / scale ||
                        bz0 + 16.0 < cz - h / 2.0 / scale || bz0 > cz + h / 2.0 / scale
                    ) continue
                    val left = ((bx0 - cx) * scale + w / 2.0)
                    val top = ((bz0 - cz) * scale + h / 2.0)
                    val x0 = floor(left).toInt()
                    val y0 = floor(top).toInt()
                    val x1 = floor(left + 16.0 * scale).toInt()
                    val y1 = floor(top + 16.0 * scale).toInt()
                    if (x1 < 0 || y1 < 0 || x0 > w || y0 > h) continue
                    val image = terrainBitmapCache.getOrPut(tile) {
                        (MapTextures.chunkBitmap(tile) ?: tile.toBitmap()).asImageBitmap()
                    }
                    drawImage(
                        image = image,
                        dstOffset = IntOffset(x0, y0),
                        dstSize = IntSize((x1 - x0).coerceAtLeast(1), (y1 - y0).coerceAtLeast(1)),
                        filterQuality = FilterQuality.None,
                    )
                }

                // Grille adaptative de coordonnées (pas en blocs choisi selon le zoom).
                if (showGrid) {
                    val minPx = 64.dp.toPx()
                    var step = 1
                    while (step < 32768 && step * scale < minPx) step *= 2
                    val worldLeft = cx - w / 2.0 / scale
                    val worldRight = cx + w / 2.0 / scale
                    val worldTop = cz - h / 2.0 / scale
                    val worldBottom = cz + h / 2.0 / scale
                    val gridColor = Color(0x55FFFFFF)
                    labelPaint.textSize = 9.sp.toPx()
                    labelPaint.textAlign = Paint.Align.LEFT
                    val gx0 = floor(worldLeft / step).toInt() * step
                    var gx = gx0
                    var guard = 0
                    while (gx <= worldRight && guard++ < 160) {
                        val px = ((gx - cx) * scale + w / 2.0).toFloat()
                        drawLine(gridColor, Offset(px, 0f), Offset(px, h), strokeWidth = 1f)
                        drawContext.canvas.nativeCanvas.drawText("X $gx", px + 2.dp.toPx(), 11.sp.toPx(), labelPaint)
                        gx += step
                    }
                    val gz0 = floor(worldTop / step).toInt() * step
                    var gz = gz0
                    guard = 0
                    while (gz <= worldBottom && guard++ < 160) {
                        val py = ((gz - cz) * scale + h / 2.0).toFloat()
                        drawLine(gridColor, Offset(0f, py), Offset(w, py), strokeWidth = 1f)
                        drawContext.canvas.nativeCanvas.drawText("Z $gz", 2.dp.toPx(), py - 2.dp.toPx(), labelPaint)
                        gz += step
                    }
                }

                // Marqueurs des structures déterministes (cellule PC de 512 blocs).
                if (showStructures && drawnStructures.isNotEmpty()) {
                    val rBase = if (ppb >= 1.5f) 6.5.dp.toPx() else 5.dp.toPx()
                    labelPaint.textAlign = Paint.Align.LEFT
                    for (s in drawnStructures) {
                        val sx = ((s.locateX - cx) * scale + w / 2.0).toFloat()
                        val sy = ((s.locateZ - cz) * scale + h / 2.0).toFloat()
                        if (sx < -40f || sy < -30f || sx > w + 40f || sy > h + 30f) continue
                        val st = SeedStructureIcons.styleFor(s)
                        val fill = Color(st.colorArgb)
                        drawCircle(
                            color = Color(0xAA000000),
                            radius = rBase + 1.5.dp.toPx(),
                            center = Offset(sx, sy),
                        )
                        drawCircle(color = fill, radius = rBase, center = Offset(sx, sy))
                        drawCircle(
                            color = Color.White.copy(alpha = 0.9f),
                            radius = rBase,
                            center = Offset(sx, sy),
                            style = Stroke(1.4.dp.toPx()),
                        )
                        drawCircle(
                            color = Color(0xFF10141A),
                            radius = rBase * 0.32f,
                            center = Offset(sx, sy),
                        )
                        if (ppb >= 0.5f) {
                            labelPaint.textSize = 10.sp.toPx()
                            drawContext.canvas.nativeCanvas.drawText(
                                SeedStructureIcons.shortLabel(s),
                                sx + rBase + 3.dp.toPx(),
                                sy + 3.5.dp.toPx(),
                                labelPaint,
                            )
                        }
                        val sel = selectedStructure
                        if (sel != null && sel.id == s.id && sel.chunkX == s.chunkX && sel.chunkZ == s.chunkZ) {
                            drawCircle(
                                color = Color(0xFFFFD54A),
                                radius = rBase + 4.dp.toPx(),
                                center = Offset(sx, sy),
                                style = Stroke(2.dp.toPx()),
                            )
                        }
                    }
                }

                // Résultats de la recherche avancée (losanges numérotés, liaison pour les combos).
                if (map.seedSearch.results.isNotEmpty()) {
                    val hitColor = Color(0xFF35E0D8)
                    labelPaint.textAlign = Paint.Align.CENTER
                    labelPaint.textSize = 10.sp.toPx()
                    map.seedSearch.results.forEachIndexed { idx, hit ->
                        val sx = ((hit.x - cx) * scale + w / 2.0).toFloat()
                        val sy = ((hit.z - cz) * scale + h / 2.0).toFloat()
                        if (hit.x2 != 0 || hit.z2 != 0) {
                            val s2x = ((hit.x2 - cx) * scale + w / 2.0).toFloat()
                            val s2y = ((hit.z2 - cz) * scale + h / 2.0).toFloat()
                            drawLine(
                                hitColor, Offset(sx, sy), Offset(s2x, s2y),
                                strokeWidth = 1.5.dp.toPx(),
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 5f)),
                            )
                            drawCircle(Color(0xFF10141A), 4.dp.toPx(), Offset(s2x, s2y))
                            drawCircle(hitColor, 2.8.dp.toPx(), Offset(s2x, s2y))
                        }
                        if (sx in -30f..w + 30f && sy in -30f..h + 30f) {
                            val rr = 6.5.dp.toPx()
                            val path = Path().apply {
                                moveTo(sx, sy - rr)
                                lineTo(sx + rr, sy)
                                lineTo(sx, sy + rr)
                                lineTo(sx - rr, sy)
                                close()
                            }
                            drawPath(path, hitColor)
                            drawPath(path, Color.White, style = Stroke(1.2.dp.toPx()))
                            drawContext.canvas.nativeCanvas.drawText("${idx + 1}", sx, sy + 3.3.sp.toPx(), labelPaint)
                        }
                    }
                    labelPaint.textAlign = Paint.Align.LEFT
                }

                // Outil de mesure : segment A-B (ligne droite) + trajet Manhattan.
                if (measureMode && !measureAx.isNaN() && !measureAz.isNaN()) {
                    val axPx = ((measureAx - cx) * scale + w / 2.0).toFloat()
                    val ayPx = ((measureAz - cz) * scale + h / 2.0).toFloat()
                    val hasB = !measureBx.isNaN() && !measureBz.isNaN()
                    fun drawPoint(label: String, x: Float, y: Float, color: Color) {
                        drawCircle(Color(0xCC000000), 8.dp.toPx(), Offset(x, y))
                        drawCircle(color, 5.dp.toPx(), Offset(x, y))
                        labelPaint.textAlign = Paint.Align.CENTER
                        labelPaint.textSize = 11.sp.toPx()
                        drawContext.canvas.nativeCanvas.drawText(label, x, y - 10.dp.toPx(), labelPaint)
                        labelPaint.textAlign = Paint.Align.LEFT
                    }
                    if (hasB) {
                        val bxPx = ((measureBx - cx) * scale + w / 2.0).toFloat()
                        val byPx = ((measureBz - cz) * scale + h / 2.0).toFloat()
                        drawLine(
                            Color(0x99FFD54A), Offset(axPx, ayPx), Offset(bxPx, ayPx),
                            strokeWidth = 1.2.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 5f)),
                        )
                        drawLine(
                            Color(0x99FFD54A), Offset(bxPx, ayPx), Offset(bxPx, byPx),
                            strokeWidth = 1.2.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 5f)),
                        )
                        drawLine(
                            Color(0xFFFFD54A), Offset(axPx, ayPx), Offset(bxPx, byPx),
                            strokeWidth = 2.dp.toPx(),
                        )
                        drawPoint("B", bxPx, byPx, Color(0xFF35E0D8))
                    }
                    drawPoint("A", axPx, ayPx, Color(0xFFFF8A3D))
                }

                // Waypoints de la dimension affichée (épingles, nom, distance au joueur).
                val ways = WaypointLogic.mapWaypoints(map.waypoints, map.autoMarks, dimension, map.waypointSets)
                for (wp in ways) {
                    val sx = ((wp.x - cx) * scale + w / 2.0).toFloat()
                    val sy = ((wp.z - cz) * scale + h / 2.0).toFloat()
                    if (sx < -70f || sy < -50f || sx > w + 70f || sy > h + 50f) continue
                    val icon = if (wp.icon.isNotBlank()) {
                        if (!iconCache.containsKey("wp:${wp.icon}")) iconCache["wp:${wp.icon}"] = McAssets.waypointIcon(wp.icon)?.asImageBitmap()
                        iconCache["wp:${wp.icon}"]
                    } else null
                    drawWaypointPin(
                        center = Offset(sx, sy),
                        colorArgb = wp.colorArgb,
                        radius = if (icon != null) 7.dp.toPx() else 5.6.dp.toPx(),
                        icon = icon,
                        selected = wp.id == map.selectedWaypointId,
                        tracked = wp.id == map.trackedWaypointId,
                    )
                    labelPaint.textSize = 12.sp.toPx()
                    drawContext.canvas.nativeCanvas.drawText(
                        wp.name.take(18),
                        sx + 9.dp.toPx(),
                        sy - 1.dp.toPx(),
                        labelPaint,
                    )
                    if (player != null && dimension == world?.dimension) {
                        val d = WaypointLogic.horizontalDistance(wp, player.x, player.z)
                        labelPaint.textSize = 10.sp.toPx()
                        drawContext.canvas.nativeCanvas.drawText(
                            "${String.format(Locale.ROOT, "%.0f", d)} m",
                            sx + 9.dp.toPx(),
                            sy + 10.dp.toPx(),
                            labelPaint,
                        )
                    }
                }
                labelPaint.textSize = 12.sp.toPx()

                // Joueur + flèche de suivi (si la dimension affichée est celle du joueur).
                if (player != null && dimension == world?.dimension) {
                    val psx = ((player.x - cx) * scale + w / 2.0).toFloat()
                    val psy = ((player.z - cz) * scale + h / 2.0).toFloat()
                    val tracked = map.trackedWaypointId?.let { id -> ways.firstOrNull { it.id == id } }
                    if (tracked != null) {
                        val ang = WaypointLogic.screenAngleTo(player.x, player.z, tracked.x, tracked.z)
                        val offPx = 25.dp.toPx()
                        drawArrowMarker(
                            center = Offset(psx + sin(ang) * offPx, psy - cos(ang) * offPx),
                            size = 5.5.dp.toPx(),
                            fill = Color(0xFFFFB020),
                            outline = Color.White,
                            outlineW = 1.4.dp.toPx(),
                            angleRad = ang,
                            halo = false,
                        )
                    }
                    drawArrowMarker(
                        center = Offset(psx, psy),
                        size = 10.dp.toPx(),
                        fill = Color(0xFF2F9BFF),
                        outline = Color.White,
                        outlineW = 2.dp.toPx(),
                        angleRad = Math.toRadians((player.yaw + 180f).toDouble()).toFloat(),
                        halo = true,
                    )
                }

                // Réticule du centre (correspond aux coordonnées et au biome affichés).
                drawCircle(
                    color = Color.White.copy(alpha = 0.55f),
                    radius = 3.dp.toPx(),
                    center = Offset(w / 2f, h / 2f),
                    style = Stroke(1.dp.toPx()),
                )

                if (!unavailable && !unsupported && dimTiles.isEmpty()) {
                    labelPaint.textSize = 13.sp.toPx()
                    labelPaint.textAlign = Paint.Align.CENTER
                    drawContext.canvas.nativeCanvas.drawText(
                        "Chargement des biomes depuis le PC...",
                        w / 2f,
                        h / 2f - 18.dp.toPx(),
                        labelPaint,
                    )
                    labelPaint.textAlign = Paint.Align.LEFT
                }
            }

            if (showLegend) {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(6.dp)
                        .widthIn(max = 260.dp)
                        .background(Color(0xD9000000))
                        .border(1.dp, Color(0xFF3F3F3F))
                        .padding(5.dp),
                ) {
                    McText("BIOMES (${biomeEntries.size})", px = 0.95f, color = McColors.Yellow)
                    McTextField(
                        value = biomeQuery,
                        onValueChange = { if (it.length <= 32) biomeQuery = it },
                        modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                        placeholder = "Rechercher un biome",
                        px = 0.95f,
                    )
                    val q = biomeQuery.trim()
                    val filtered = if (q.isEmpty()) biomeEntries else biomeEntries.filter {
                        prettifyId(it.first).contains(q, ignoreCase = true) || it.first.contains(q, ignoreCase = true)
                    }
                    Column(
                        modifier = Modifier
                            .padding(top = 3.dp)
                            .heightIn(max = 150.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(1.dp),
                    ) {
                        if (filtered.isEmpty()) {
                            McText("Aucun biome", px = 0.9f, color = McColors.TextDim)
                        }
                        filtered.forEach { (id, color) ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Box(
                                    Modifier
                                        .size(10.dp)
                                        .background(Color(color))
                                        .border(1.dp, Color.White.copy(alpha = 0.55f)),
                                )
                                McText(prettifyId(id), px = 0.9f, color = McColors.Text)
                            }
                        }
                    }
                    if (dimStructures.isNotEmpty()) {
                        val fams = remember(dimStructures) {
                            val seen = LinkedHashMap<String, Pair<String, Int>>()
                            for (s in dimStructures) {
                                val st = SeedStructureIcons.styleFor(s)
                                if (st.family !in seen) seen[st.family] = st.label to st.colorArgb
                            }
                            seen.entries.map { Triple(it.key, it.value.first, it.value.second) }
                        }
                        McText("STRUCTURES (${dimStructures.size}) - toucher pour filtrer", px = 0.95f, color = McColors.Yellow, modifier = Modifier.padding(top = 4.dp))
                        Column(
                            modifier = Modifier
                                .heightIn(max = 110.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(1.dp),
                        ) {
                            fams.forEach { (family, label, color) ->
                                val hidden = family in hiddenFamilies
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            hiddenFamilies = if (hidden) hiddenFamilies - family else hiddenFamilies + family
                                        }
                                        .padding(vertical = 1.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Box(
                                        Modifier
                                            .size(9.dp)
                                            .background(if (hidden) Color(color).copy(alpha = 0.3f) else Color(color))
                                            .border(1.dp, Color.White.copy(alpha = 0.55f)),
                                    )
                                    McText(
                                        if (hidden) "$label (masque)" else label,
                                        px = 0.88f,
                                        color = if (hidden) McColors.TextDim else McColors.Text,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Panneaux superposés (un seul à la fois, en haut à gauche).
            Box(Modifier.align(Alignment.TopStart).padding(6.dp)) {
                when {
                    showGoto -> SeedGotoCard(
                        initialX = centerX,
                        initialZ = centerZ,
                        onGo = { x, z ->
                            centerX = x
                            centerZ = z
                            showGoto = false
                        },
                        onClose = { showGoto = false },
                    )
                    showSearch -> SeedSearchPanel(
                        search = map.seedSearch,
                        originX = floor(centerX).toInt(),
                        originZ = floor(centerZ).toInt(),
                        onSearch = { kind, primary, secondary, maxDist, minR, maxR ->
                            vm.searchSeed(
                                kind, dimension, floor(centerX).toInt(), floor(centerZ).toInt(),
                                maxR, primary, secondary, maxDist, minR,
                            )
                        },
                        onClear = { vm.clearSeedSearch() },
                        onGoTo = { x, z ->
                            centerX = x.toDouble()
                            centerZ = z.toDouble()
                        },
                        onClose = {
                            showSearch = false
                            vm.clearSeedSearch()
                        },
                    )
                    selectedStructure != null -> {
                        val s = selectedStructure!!
                        SeedStructureDetailCard(
                            s = s,
                            playerDist = if (player != null && dimension == world?.dimension) {
                                kotlin.math.hypot(player.x - s.locateX, player.z - s.locateZ)
                            } else null,
                            onCenter = {
                                centerX = s.locateX.toDouble()
                                centerZ = s.locateZ.toDouble()
                            },
                            onClose = { selectedStructure = null },
                        )
                    }
                    measureMode -> SeedMeasureCard(
                        ax = measureAx,
                        az = measureAz,
                        bx = measureBx,
                        bz = measureBz,
                        onClear = {
                            measureAx = Double.NaN
                            measureAz = Double.NaN
                            measureBx = Double.NaN
                            measureBz = Double.NaN
                        },
                        onClose = {
                            measureMode = false
                            measureAx = Double.NaN
                            measureAz = Double.NaN
                            measureBx = Double.NaN
                            measureBz = Double.NaN
                        },
                    )
                }
            }

            Column(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
                horizontalAlignment = Alignment.End,
            ) {
                McButton("+", { ppb = (ppb * 1.5f).coerceAtMost(SEED_MAX_PPB) }, height = 28.dp, fontPx = 1.5f)
                McButton("-", { ppb = (ppb / 1.5f).coerceAtLeast(SEED_MIN_PPB) }, height = 28.dp, fontPx = 1.5f)
                McButton(
                    "CENTRER",
                    {
                        player?.let {
                            centerX = it.x
                            centerZ = it.z
                            world?.dimension?.let { d ->
                            dimension = d
                            manualDim = false
                        }
                        }
                    },
                    enabled = player != null,
                    height = 22.dp, fontPx = 0.9f,
                )
            }
        }
    }
}
