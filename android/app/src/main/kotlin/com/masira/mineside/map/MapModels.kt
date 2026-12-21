package com.masira.mineside.map

import android.graphics.Bitmap
import com.masira.mineside.protocol.Messages
import com.masira.mineside.protocol.Protocol
import kotlin.math.roundToInt

/** Chunk de carte décodé en pixels 16x16 + hauteurs de surface (index z*16+x). */
class ChunkTile(
    val chunkX: Int,
    val chunkZ: Int,
    val colors: IntArray,
    val tops: ShortArray,
    val kind: Int = Protocol.MAP_KIND_SURFACE,
    /** Tranche Y d'origine pour les cartes de grotte (0 pour la surface). */
    val sliceY: Int = 0,
) {
    val key: Long get() = keyOf(chunkX, chunkZ)

    fun topY(i: Int): Int = tops[i].toInt()

    fun toBitmap(): Bitmap = Bitmap.createBitmap(colors, 16, 16, Bitmap.Config.ARGB_8888)

    companion object {
        /** Même clé que le protocole : (chunkX, chunkZ) empaquetés sur 64 bits. */
        fun keyOf(cx: Int, cz: Int): Long = (cx.toLong() shl 32) or (cz.toLong() and 0xFFFFFFFFL)

        fun from(mc: Messages.MapChunk): ChunkTile {
            val cave = mc.kind == Protocol.MAP_KIND_CAVE
            val paletteColors = IntArray(mc.palette.size) { i ->
                val p = mc.palette[i]
                argb(p.r, p.g, p.b)
            }
            val paletteKinds = IntArray(mc.palette.size) { mc.palette[it].kindFlags }
            val biomeColors = IntArray(mc.biomes.size) { i ->
                val b = mc.biomes[i]
                argb(b.r, b.g, b.b)
            }
            val colors = IntArray(Protocol.MAP_COLUMNS)
            val tops = ShortArray(Protocol.MAP_COLUMNS)
            val empty = BooleanArray(Protocol.MAP_COLUMNS)
            for (i in 0 until Protocol.MAP_COLUMNS) {
                val top = mc.topY(i)
                tops[i] = top.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                val pi = mc.paletteIndex(i)
                val bi = mc.biomeIndex(i)
                val flags = mc.colFlags(i)
                if (flags and Protocol.MAP_COL_EMPTY != 0 || pi !in paletteColors.indices) {
                    empty[i] = true
                    colors[i] = if (cave) CAVE_EMPTY_COLOR else EMPTY_COLOR
                    continue
                }
                val base = paletteColors[pi]
                if (cave) {
                    // Carte des grottes : paroi/plafond au niveau du joueur = sombre ; cavité ouverte = éclaircie.
                    colors[i] = if (flags and Protocol.MAP_COL_CAVE != 0) {
                        blend(shade(base, 0.85f), CAVE_OPEN_COLOR, 0.55f)
                    } else {
                        shade(base, 0.38f)
                    }
                    continue
                }
                var c = base
                val kind = paletteKinds[pi]
                if (kind and Protocol.MAP_BLOCK_VEGETATION != 0 && bi in biomeColors.indices) {
                    c = tint(c, biomeColors[bi])
                }
                if (flags and Protocol.MAP_COL_UNDERWATER != 0) {
                    c = blend(c, WATER_COLOR, 0.30f)
                }
                if (kind and Protocol.MAP_BLOCK_ORE != 0) {
                    c = shade(c, 1.12f)
                }
                colors[i] = c
            }
            // Relief : éclaircit/assombrit selon l'écart de hauteur avec les colonnes voisines (surface uniquement).
            if (cave) return ChunkTile(mc.chunkX, mc.chunkZ, colors, tops, mc.kind, mc.y)
            val shaded = IntArray(Protocol.MAP_COLUMNS)
            for (z in 0 until 16) {
                for (x in 0 until 16) {
                    val i = z * 16 + x
                    if (empty[i]) {
                        shaded[i] = colors[i]
                        continue
                    }
                    var sum = 0
                    var n = 0
                    if (x > 0 && !empty[i - 1]) { sum += tops[i - 1]; n++ }
                    if (x < 15 && !empty[i + 1]) { sum += tops[i + 1]; n++ }
                    if (z > 0 && !empty[i - 16]) { sum += tops[i - 16]; n++ }
                    if (z < 15 && !empty[i + 16]) { sum += tops[i + 16]; n++ }
                    val factor = if (n == 0) 1.0f else {
                        val avg = sum.toFloat() / n
                        (1.0f + (tops[i] - avg) * 0.035f).coerceIn(0.70f, 1.30f)
                    }
                    shaded[i] = shade(colors[i], factor)
                }
            }
            return ChunkTile(mc.chunkX, mc.chunkZ, shaded, tops, mc.kind, mc.y)
        }

        private const val EMPTY_COLOR = 0xFF12151C.toInt()
        private const val CAVE_EMPTY_COLOR = 0xFF06080C.toInt()
        private const val CAVE_OPEN_COLOR = 0xFF6F7F95.toInt()
        private const val WATER_COLOR = 0xFF2B4E9B.toInt()

        private fun argb(r: Int, g: Int, b: Int): Int =
            (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

        /** Teinte de biome (herbe/feuillage) modulée par la luminosité du bloc. */
        private fun tint(base: Int, biome: Int): Int {
            val lum = ((red(base) + green(base) + blue(base)) / 3f) / 255f
            val f = 0.55f + 0.45f * lum
            return argb((red(biome) * f).roundToInt(), (green(biome) * f).roundToInt(), (blue(biome) * f).roundToInt())
        }

        private fun blend(a: Int, b: Int, t: Float): Int {
            val u = 1f - t
            return argb(
                (red(a) * u + red(b) * t).roundToInt(),
                (green(a) * u + green(b) * t).roundToInt(),
                (blue(a) * u + blue(b) * t).roundToInt(),
            )
        }

        private fun shade(c: Int, factor: Float): Int = argb(
            (red(c) * factor).roundToInt().coerceIn(0, 255),
            (green(c) * factor).roundToInt().coerceIn(0, 255),
            (blue(c) * factor).roundToInt().coerceIn(0, 255),
        )

        private fun red(c: Int): Int = (c shr 16) and 0xFF
        private fun green(c: Int): Int = (c shr 8) and 0xFF
        private fun blue(c: Int): Int = c and 0xFF
    }
}

/** Waypoint (ou marqueur de mort, kind = 1) ancré à un monde et une dimension. */
data class Waypoint(
    val id: Long,
    val worldKey: String,
    val dimension: String,
    val x: Double,
    val y: Double,
    val z: Double,
    val name: String,
    val colorArgb: Int,
    val kind: Int = 0,
    /** Icône choisie : "", "flag", "skull", "home", "portal", "banner", "lodestone", "star" ou id d'entité. */
    val icon: String = "",
    /** Groupe libre (tri / affichage). */
    val group: String = "",
    /** Jeu de waypoints (sets activables séparément). */
    val setName: String = "default",
    /** Waypoint temporaire : supprimé automatiquement à l'arrivée. */
    val temporary: Boolean = false,
)

/** Jeu de waypoints activable/désactivable indépendamment. */
data class WaypointSet(
    val name: String,
    val enabled: Boolean = true,
)

/** Entité proche du joueur affichée sur la carte (radar). flags = Protocol.ENTITY_*. */
data class EntityMark(
    val id: Int,
    val x: Double,
    val y: Double,
    val z: Double,
    val typeId: String,
    val flags: Int,
    val name: String,
    /** Couleur d'équipe (0xFFFFFF si aucune) pour les joueurs. */
    val teamColor: Int = 0xFFFFFF,
    /** Détail : id d'objet pour les objets au sol (nom au toucher). */
    val detail: String = "",
)

/** Réglages d'apparence de la carte (style de couleurs, cadres, opacité...). */
data class MapAppearance(
    /** 0 = Minecraft, 1 = Atlas, 2 = Satellite, 3 = Nuit. */
    val style: Int = 0,
    val round: Boolean = true,
    /** Facteur de taille de la mini-carte (0.7 à 1.0). */
    val minimapSize: Float = 1.0f,
    val opacity: Float = 1.0f,
    val textScale: Float = 1.0f,
    val antialias: Boolean = true,
    /** Couleur du cadre (ARGB). */
    val frameColorArgb: Int = 0xFFFFFFFF.toInt(),
    /** Masquer la mini-carte dans les menus du compagnon. */
    val hideInMenus: Boolean = false,
    /** Prévisualisation atténuée du terrain non exploré à partir de la graine. */
    val previewTerrain: Boolean = true,
)

/** Réglages du radar d'entités. */
data class RadarSettings(
    val players: Boolean = true,
    val hostiles: Boolean = true,
    val passives: Boolean = true,
    val items: Boolean = true,
    val maxCount: Int = 64,
    /** Atténue la taille/opacité des entités selon l'écart de hauteur avec le joueur. */
    val heightFade: Boolean = true,
)

/** État carte exposé à l'UI : chunks du mode courant (surface ou grotte), entités et waypoints. */
data class MapUi(
    val worldKey: String = "",
    val dimension: String = "minecraft:overworld",
    /** Mode effectif affiché : MAP_KIND_SURFACE ou MAP_KIND_CAVE. */
    val mode: Int = Protocol.MAP_KIND_SURFACE,
    val chunks: Map<Long, ChunkTile> = emptyMap(),
    val live: Set<Long> = emptySet(),
    val waypoints: List<Waypoint> = emptyList(),
    val entities: List<EntityMark> = emptyList(),
    val entitiesEnabled: Boolean = true,
    val revision: Long = 0L,
    /** Mode demandé au PC : SURFACE, CAVE ou AUTO (bascule selon le ciel visible). */
    val requestedMode: Int = Protocol.MAP_KIND_SURFACE,
    /** Tranche Y demandée en mode grotte (MAP_Y_AUTO = suit le joueur). */
    val mapY: Int = Protocol.MAP_Y_AUTO,
    /** Tranche Y effective affichée (multiple de 16, 0 en surface). */
    val sliceY: Int = 0,
    /** Points automatiques envoyés par le PC (morts, lits, portails, bannières, magnétites). */
    val autoMarks: List<Waypoint> = emptyList(),
    val radar: RadarSettings = RadarSettings(),
    val appearance: MapAppearance = MapAppearance(),
    val waypointSets: List<WaypointSet> = emptyList(),
    val waypointSearch: String = "",
    /** 0 = nom, 1 = distance, 2 = groupe. */
    val waypointSort: Int = 0,
    /** Dernier waypoint supprimé (pour annuler la suppression). */
    val deletedWaypoint: Waypoint? = null,
    /** Statistiques de stockage (base SQLite locale). */
    val storedChunks: Int = 0,
    val storeBytes: Long = 0L,
)
