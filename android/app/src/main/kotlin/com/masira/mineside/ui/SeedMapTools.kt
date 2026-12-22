package com.masira.mineside.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.masira.mineside.map.SeedSearchHit
import com.masira.mineside.map.SeedSearchUi
import com.masira.mineside.map.SeedStructure
import com.masira.mineside.protocol.Protocol
import com.masira.mineside.ui.mc.McButton
import com.masira.mineside.ui.mc.McColors
import com.masira.mineside.ui.mc.McText
import com.masira.mineside.ui.mc.McTextField
import java.util.Locale
import kotlin.math.abs

private val STRUCTURE_CHIPS = listOf(
    "village", "stronghold", "fortress", "bastion", "end_city", "mansion",
    "monument", "ancient_city", "trial_chambers", "mineshaft", "shipwreck", "ruined_portal",
)

private val BIOME_CHIPS = listOf(
    "plains", "desert", "jungle", "mushroom_fields", "cherry_grove", "ice_spikes",
    "swamp", "badlands", "taiga", "savanna", "ocean", "river",
)

@Composable
fun SeedStructureDetailCard(
    s: SeedStructure,
    playerDist: Double?,
    onCenter: () -> Unit,
    onClose: () -> Unit,
) {
    val st = SeedStructureIcons.styleFor(s)
    Column(
        modifier = Modifier
            .widthIn(max = 300.dp)
            .background(Color(0xF2000000))
            .border(1.dp, Color(0xFF4A4A4A))
            .padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Box(
                Modifier
                    .size(10.dp)
                    .background(Color(st.colorArgb))
                    .border(1.dp, Color.White.copy(alpha = 0.6f)),
            )
            McText(st.label, px = 1.2f, color = McColors.Yellow)
        }
        McText(s.shortName, px = 0.85f, color = McColors.TextDim, maxWidthDp = 282f)
        McText("Position X ${s.locateX} Z ${s.locateZ}  |  chunk ${s.chunkX} ${s.chunkZ}", px = 0.85f, color = McColors.Text, maxWidthDp = 282f)
        McText("Zone X ${s.minX}..${s.maxX}  Z ${s.minZ}..${s.maxZ}  Y ${s.minY}..${s.maxY}", px = 0.85f, color = McColors.Text, maxWidthDp = 282f)
        if (playerDist != null) {
            McText("Distance joueur : ${playerDist.toInt()} blocs", px = 0.85f, color = McColors.Aqua)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.padding(top = 3.dp)) {
            McButton("CENTRER", onCenter, height = 22.dp, fontPx = 0.9f)
            McButton("FERMER", onClose, height = 22.dp, fontPx = 0.9f)
        }
    }
}

@Composable
fun SeedGotoCard(
    initialX: Double,
    initialZ: Double,
    onGo: (Double, Double) -> Unit,
    onClose: () -> Unit,
) {
    var xs by remember { mutableStateOf(String.format(Locale.ROOT, "%.0f", initialX)) }
    var zs by remember { mutableStateOf(String.format(Locale.ROOT, "%.0f", initialZ)) }
    var error by remember { mutableStateOf("") }
    Column(
        modifier = Modifier
            .widthIn(max = 280.dp)
            .background(Color(0xF2000000))
            .border(1.dp, Color(0xFF4A4A4A))
            .padding(7.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        McText("ALLER A DES COORDONNEES", px = 1.05f, color = McColors.Yellow)
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            McText("X", px = 0.95f, color = McColors.TextDim)
            McTextField(
                value = xs,
                onValueChange = { if (it.length <= 9) xs = it.replace(',', '.') },
                modifier = Modifier.width(100.dp),
                placeholder = "X",
                px = 1.0f,
                keyboardType = KeyboardType.Decimal,
            )
            McText("Z", px = 0.95f, color = McColors.TextDim)
            McTextField(
                value = zs,
                onValueChange = { if (it.length <= 9) zs = it.replace(',', '.') },
                modifier = Modifier.width(100.dp),
                placeholder = "Z",
                px = 1.0f,
                keyboardType = KeyboardType.Decimal,
            )
        }
        if (error.isNotEmpty()) McText(error, px = 0.85f, color = McColors.Yellow)
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            McButton(
                "ALLER",
                {
                    val x = xs.trim().toDoubleOrNull()
                    val z = zs.trim().toDoubleOrNull()
                    if (x != null && z != null && x.isFinite() && z.isFinite() &&
                        abs(x) <= 30_000_000.0 && abs(z) <= 30_000_000.0
                    ) {
                        onGo(x, z)
                    } else {
                        error = "Coordonnees invalides"
                    }
                },
                height = 24.dp, fontPx = 0.95f,
            )
            McButton("ANNULER", onClose, height = 24.dp, fontPx = 0.95f)
        }
    }
}

@Composable
fun SeedMeasureCard(
    ax: Double,
    az: Double,
    bx: Double,
    bz: Double,
    onClear: () -> Unit,
    onClose: () -> Unit,
) {
    val hasA = !ax.isNaN() && !az.isNaN()
    val hasB = !bx.isNaN() && !bz.isNaN()
    fun fmt(v: Double) = String.format(Locale.ROOT, "%.0f", v)
    Column(
        modifier = Modifier
            .widthIn(max = 280.dp)
            .background(Color(0xF2000000))
            .border(1.dp, Color(0xFF4A4A4A))
            .padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            McText("MESURE", px = 1.05f, color = McColors.Yellow)
            McButton("X", onClose, height = 20.dp, fontPx = 0.9f)
        }
        if (!hasA) {
            McText("Touche la carte pour placer le point A.", px = 0.9f, color = McColors.Text)
        } else {
            McText("A : X ${fmt(ax)}  Z ${fmt(az)}", px = 0.9f, color = Color(0xFFFF8A3D))
            if (!hasB) {
                McText("Touche la carte pour placer le point B.", px = 0.9f, color = McColors.Aqua)
            } else {
                McText("B : X ${fmt(bx)}  Z ${fmt(bz)}", px = 0.9f, color = Color(0xFF35E0D8))
                val dx = bx - ax
                val dz = bz - az
                McText("ΔX ${fmt(dx)}   ΔZ ${fmt(dz)}", px = 0.9f, color = McColors.Text)
                McText("Ligne droite : ${String.format(Locale.ROOT, "%.0f", kotlin.math.hypot(dx, dz))} blocs", px = 0.95f, color = McColors.Yellow)
                McText("Manhattan : ${fmt(abs(dx) + abs(dz))} blocs", px = 0.95f, color = McColors.Aqua)
                McText("3e toucher = nouveau point A", px = 0.78f, color = McColors.TextDim)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.padding(top = 2.dp)) {
            McButton("EFFACER", onClear, height = 22.dp, fontPx = 0.9f)
        }
    }
}

private fun hitLabel(kind: Int, hit: SeedSearchHit): String = when (kind) {
    Protocol.SEED_SEARCH_NEAREST_STRUCTURE, Protocol.SEED_SEARCH_NEAREST_BIOME ->
        "${prettifyId(hit.id)} a ${hit.distance} blocs (X ${hit.x} Z ${hit.z})"
    Protocol.SEED_SEARCH_STRUCTURE_COMBO ->
        "${prettifyId(hit.id)} + ${prettifyId(hit.id2)} : ${hit.extra} blocs, a ${hit.distance} blocs " +
            "(X ${hit.x} Z ${hit.z} / X ${hit.x2} Z ${hit.z2})"
    else ->
        "${prettifyId(hit.id)} plat (ecart ${hit.extra}) a ${hit.distance} blocs (X ${hit.x} Z ${hit.z})"
}

@Composable
fun SeedSearchPanel(
    search: SeedSearchUi,
    originX: Int,
    originZ: Int,
    onSearch: (kind: Int, primary: String, secondary: String, maxDistance: Int, minRadius: Int, maxRadius: Int) -> Unit,
    onClear: () -> Unit,
    onGoTo: (Int, Int) -> Unit,
    onClose: () -> Unit,
) {
    var kind by rememberSaveable { mutableStateOf(Protocol.SEED_SEARCH_NEAREST_STRUCTURE) }
    var primary by rememberSaveable { mutableStateOf("") }
    var secondary by rememberSaveable { mutableStateOf("") }
    var maxDist by rememberSaveable { mutableStateOf("5") }
    var comboDist by rememberSaveable { mutableStateOf("256") }
    var flatRadius by rememberSaveable { mutableStateOf("48") }
    var radius by rememberSaveable { mutableStateOf("8000") }

    Column(
        modifier = Modifier
            .widthIn(max = 300.dp)
            .background(Color(0xF2000000))
            .border(1.dp, Color(0xFF3F3F3F))
            .padding(6.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            McText("RECHERCHE AVANCEE", px = 1.05f, color = McColors.Yellow)
            McButton("X", onClose, height = 20.dp, fontPx = 0.9f)
        }
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            listOf(
                Protocol.SEED_SEARCH_NEAREST_STRUCTURE to "STRUCTURE",
                Protocol.SEED_SEARCH_NEAREST_BIOME to "BIOME",
                Protocol.SEED_SEARCH_STRUCTURE_COMBO to "COMBO",
                Protocol.SEED_SEARCH_TERRAIN to "TERRAIN",
            ).forEach { (k, label) ->
                McButton(label, { kind = k }, active = kind == k, height = 22.dp, fontPx = 0.85f)
            }
        }
        when (kind) {
            Protocol.SEED_SEARCH_NEAREST_STRUCTURE -> {
                McText("Structure (mot-cle)", px = 0.85f, color = McColors.TextDim)
                McTextField(primary, { if (it.length <= 40) primary = it }, Modifier.fillMaxWidth(), placeholder = "village, stronghold...", px = 1.0f)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    STRUCTURE_CHIPS.forEach { c ->
                        McButton(c, { primary = c }, active = primary == c, height = 20.dp, fontPx = 0.78f)
                    }
                }
            }
            Protocol.SEED_SEARCH_NEAREST_BIOME -> {
                McText("Biome", px = 0.85f, color = McColors.TextDim)
                McTextField(primary, { if (it.length <= 40) primary = it }, Modifier.fillMaxWidth(), placeholder = "plains, desert...", px = 1.0f)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    BIOME_CHIPS.forEach { c ->
                        McButton(c, { primary = c }, active = primary == c, height = 20.dp, fontPx = 0.78f)
                    }
                }
            }
            Protocol.SEED_SEARCH_STRUCTURE_COMBO -> {
                McText("Structure A", px = 0.85f, color = McColors.TextDim)
                McTextField(primary, { if (it.length <= 40) primary = it }, Modifier.fillMaxWidth(), placeholder = "village...", px = 1.0f)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    STRUCTURE_CHIPS.forEach { c ->
                        McButton(c, { primary = c }, active = primary == c, height = 20.dp, fontPx = 0.78f)
                    }
                }
                McText("Structure B", px = 0.85f, color = McColors.TextDim)
                McTextField(secondary, { if (it.length <= 40) secondary = it }, Modifier.fillMaxWidth(), placeholder = "stronghold...", px = 1.0f)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    STRUCTURE_CHIPS.take(9).forEach { c ->
                        McButton(c, { secondary = c }, active = secondary == c, height = 20.dp, fontPx = 0.78f)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    McText("Distance max", px = 0.85f, color = McColors.TextDim)
                    McTextField(comboDist, { if (it.length <= 7) comboDist = it.filter { ch -> ch.isDigit() } }, Modifier.width(80.dp), px = 1.0f, keyboardType = KeyboardType.Number)
                }
            }
            Protocol.SEED_SEARCH_TERRAIN -> {
                McText("Biome (vide = peu importe)", px = 0.85f, color = McColors.TextDim)
                McTextField(primary, { if (it.length <= 40) primary = it }, Modifier.fillMaxWidth(), placeholder = "plains...", px = 1.0f)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    BIOME_CHIPS.take(8).forEach { c ->
                        McButton(c, { primary = c }, active = primary == c, height = 20.dp, fontPx = 0.78f)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    McText("Rayon plat", px = 0.85f, color = McColors.TextDim)
                    McTextField(flatRadius, { if (it.length <= 5) flatRadius = it.filter { ch -> ch.isDigit() } }, Modifier.width(64.dp), px = 1.0f, keyboardType = KeyboardType.Number)
                    McText("Ecart max", px = 0.85f, color = McColors.TextDim)
                    McTextField(maxDist, { if (it.length <= 4) maxDist = it.filter { ch -> ch.isDigit() } }, Modifier.width(52.dp), px = 1.0f, keyboardType = KeyboardType.Number)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            McText("Rayon", px = 0.85f, color = McColors.TextDim)
            McTextField(radius, { if (it.length <= 7) radius = it.filter { ch -> ch.isDigit() } }, Modifier.width(78.dp), px = 1.0f, keyboardType = KeyboardType.Number)
            McText("Origine $originX / $originZ", px = 0.82f, color = McColors.TextDim)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            McButton(
                "CHERCHER",
                {
                    val r = (radius.toIntOrNull() ?: 8000).coerceIn(1, Protocol.SEED_SEARCH_MAX_RADIUS)
                    val md = when (kind) {
                        Protocol.SEED_SEARCH_STRUCTURE_COMBO -> (comboDist.toIntOrNull() ?: 256).coerceIn(0, Protocol.SEED_SEARCH_MAX_RADIUS)
                        else -> (maxDist.toIntOrNull() ?: 5).coerceIn(0, 128)
                    }
                    val mr = if (kind == Protocol.SEED_SEARCH_TERRAIN) {
                        (flatRadius.toIntOrNull() ?: 48).coerceIn(8, 256)
                    } else 0
                    onSearch(
                        kind,
                        primary.trim(),
                        if (kind == Protocol.SEED_SEARCH_STRUCTURE_COMBO) secondary.trim() else "",
                        md, mr, r,
                    )
                },
                active = search.loading,
                enabled = !search.loading,
                height = 24.dp, fontPx = 0.95f,
            )
            McButton("EFFACER", onClear, height = 24.dp, fontPx = 0.95f)
        }
        if (search.loading) McText("Recherche en cours sur le PC...", px = 0.85f, color = McColors.Aqua)
        if (!search.loading && search.message.isNotEmpty()) {
            McText(search.message, px = 0.85f, color = McColors.Yellow, maxWidthDp = 282f)
        }
        if (search.results.isNotEmpty()) {
            Column(
                modifier = Modifier.heightIn(max = 150.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                search.results.forEachIndexed { idx, hit ->
                    McText(
                        "${idx + 1}. ${hitLabel(search.kind, hit)}",
                        px = 0.85f,
                        color = McColors.Text,
                        maxWidthDp = 282f,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onGoTo(hit.x, hit.z) }
                            .padding(vertical = 2.dp),
                    )
                }
            }
            McText("Toucher un resultat pour centrer la carte.", px = 0.78f, color = McColors.TextDim)
        }
    }
}
