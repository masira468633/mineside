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
    /** Message source (palette de blocs, biomes, colonnes) gardé pour le rendu texturé. */
    val source: Messages.MapChunk? = null,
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
            if (cave) return ChunkTile(mc.chunkX, mc.chunkZ, colors, tops, mc.kind, mc.y, mc)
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
            return ChunkTile(mc.chunkX, mc.chunkZ, shaded, tops, mc.kind, mc.y, mc)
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
    /** Largeur de la mini-carte en blocs (64..384). */
    val minimapBlocks: Int = 128,
)

/** Clé d'une tuile de carte seed (dimension + origine en quarts + taille/étendue LOD). */
data class SeedKey(
    val dimension: String,
    val quartX: Int,
    val quartZ: Int,
    val quartY: Int,
    val size: Int = Protocol.SEED_MAP_DEFAULT_SIZE,
    val spanQuarts: Int = size,
)

/**
 * Tuile de biomes calculée côté PC depuis la graine réelle (1 quart = 4 blocs).
 * indices = size*size octets row-major (z * size + x) dans palette (<= 256), biomeIds aligné sur palette.
 */
class SeedTile(
    val dimension: String,
    val quartX: Int,
    val quartZ: Int,
    val quartY: Int,
    val size: Int,
    val palette: IntArray,
    val biomeIds: List<String>,
    val indices: ByteArray,
    /** �tendue r�elle de la tuile en quarts (multiple de size ; size = LOD 0). */
    val spanQuarts: Int = size,
) {
    val key: SeedKey get() = SeedKey(dimension, quartX, quartZ, quartY, size, spanQuarts)

    val blockX: Int get() = quartX * 4
    val blockZ: Int get() = quartZ * 4
    val blockSize: Int get() = spanQuarts * 4
    val stepQuarts: Int get() = if (size > 0) (spanQuarts / size).coerceAtLeast(1) else 1

    fun covers(quartX: Int, quartZ: Int): Boolean =
        quartX >= this.quartX && quartX < this.quartX + spanQuarts &&
            quartZ >= this.quartZ && quartZ < this.quartZ + spanQuarts

    fun paletteIndexAt(quartLocalX: Int, quartLocalZ: Int): Int {
        if (size <= 0 || quartLocalX !in 0 until size || quartLocalZ !in 0 until size) return -1
        val i = quartLocalZ * size + quartLocalX
        if (i !in indices.indices) return -1
        return indices[i].toInt() and 0xFF
    }

    /** Indice de palette pour une position quart absolue (tient compte du pas LOD). */
    fun paletteIndexAtAbsolute(quartX: Int, quartZ: Int): Int {
        val step = stepQuarts
        val ix = Math.floorDiv(quartX - this.quartX, step)
        val iz = Math.floorDiv(quartZ - this.quartZ, step)
        return paletteIndexAt(ix, iz)
    }

    fun biomeIdAt(quartX: Int, quartY: Int, quartZ: Int): String? {
        if (quartY != this.quartY) return null
        val pi = paletteIndexAtAbsolute(quartX, quartZ)
        if (pi < 0 || pi >= palette.size) return null
        return biomeIds.getOrNull(pi)
    }

    fun colorAt(px: Int, pz: Int): Int {
        if (size <= 0 || px !in 0 until size || pz !in 0 until size) return EMPTY_COLOR
        val pi = paletteIndexAt(px, pz)
        return if (pi in palette.indices) palette[pi] else EMPTY_COLOR
    }

    /** Bitmap ARGB size x size (un pixel = un quart) sans interpolation. */
    fun toBitmap(): Bitmap {
        val n = size.coerceAtLeast(0)
        val pixels = IntArray(n * n) { i ->
            val pi = if (i < indices.size) indices[i].toInt() and 0xFF else -1
            if (pi in palette.indices) palette[pi] else EMPTY_COLOR
        }
        return Bitmap.createBitmap(pixels, n.coerceAtLeast(1), n.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SeedTile) return false
        return dimension == other.dimension && quartX == other.quartX && quartZ == other.quartZ &&
            quartY == other.quartY && size == other.size && spanQuarts == other.spanQuarts &&
            palette.contentEquals(other.palette) &&
            biomeIds == other.biomeIds && indices.contentEquals(other.indices)
    }

    override fun hashCode(): Int {
        var r = dimension.hashCode()
        r = 31 * r + quartX
        r = 31 * r + quartZ
        r = 31 * r + quartY
        r = 31 * r + size
        r = 31 * r + spanQuarts
        r = 31 * r + palette.contentHashCode()
        r = 31 * r + biomeIds.hashCode()
        r = 31 * r + indices.contentHashCode()
        return r
    }

    companion object {
        const val EMPTY_COLOR: Int = 0xFF12151C.toInt()

        fun from(mc: Messages.SeedMapTile): SeedTile {
            val palette = IntArray(mc.palette.size) { i ->
                val b = mc.palette[i]
                (0xFF shl 24) or ((b.r and 0xFF) shl 16) or ((b.g and 0xFF) shl 8) or (b.b and 0xFF)
            }
            val ids = mc.palette.map { it.id }
            val span = if (mc.spanQuarts >= mc.size && mc.spanQuarts % mc.size == 0) mc.spanQuarts else mc.size
            return SeedTile(mc.dimension, mc.quartX, mc.quartZ, mc.quartY, mc.size, palette, ids, mc.indices, span)
        }
    }
}

/** Structure d�terministe de la carte seed (coordonn�es en blocs). */
data class SeedStructure(
    val id: String,
    val chunkX: Int,
    val chunkZ: Int,
    val locateX: Int,
    val locateZ: Int,
    val minX: Int,
    val minY: Int,
    val minZ: Int,
    val maxX: Int,
    val maxY: Int,
    val maxZ: Int,
) {
    val shortName: String get() = id.removePrefix("minecraft:")

    companion object {
        fun from(e: Messages.StructureEntry) = SeedStructure(
            e.id, e.chunkX, e.chunkZ, e.locateX, e.locateZ,
            e.minX, e.minY, e.minZ, e.maxX, e.maxY, e.maxZ,
        )
    }
}

/** Cellule de structures (512 blocs) charg�e : liste vide = aucune structure dans la cellule. */
data class SeedStructureCell(val cellX: Int, val cellZ: Int, val structures: List<SeedStructure>)

fun seedTerrainKey(dimension: String, chunkX: Int, chunkZ: Int): String = "$dimension|$chunkX|$chunkZ"

/** Convertit un terrain seed (même format que MAP_CHUNK) en tuile de carte rendue/texturée. */
fun seedTerrainTile(mc: Messages.SeedTerrainChunk): ChunkTile = ChunkTile.from(
    Messages.MapChunk(
        mc.dimension, mc.chunkX, mc.chunkZ, Protocol.MAP_KIND_SURFACE,
        mc.palette, mc.biomes, mc.columns,
    ),
)

/** Réglages du radar d'entités. */
fun reliefKey(dimension: String, blockX: Int, blockZ: Int, spanBlocks: Int): String =
    "$dimension|$blockX|$blockZ|$spanBlocks"

/**
 * Tuile de relief (calque Elevation) : hauteurs reelles Y en blocs, grille size x size repartie
 * sur spanBlocks blocs (1 point = stepBlocks). Rendu hypsometrique + ombrage directionnel.
 */
class SeedReliefTile(
    val dimension: String,
    val blockX: Int,
    val blockZ: Int,
    val spanBlocks: Int,
    val size: Int,
    val minY: Int,
    val maxY: Int,
    val heights: ShortArray,
) {
    val key: String get() = reliefKey(dimension, blockX, blockZ, spanBlocks)
    val stepBlocks: Int get() = if (size > 0) (spanBlocks / size).coerceAtLeast(1) else 1

    fun heightAtLocal(ix: Int, iz: Int): Int {
        if (size <= 0) return 0
        val x = ix.coerceIn(0, size - 1)
        val z = iz.coerceIn(0, size - 1)
        val i = z * size + x
        return if (i in heights.indices) heights[i].toInt() else minY
    }

    /** Hauteur approximative au point monde (blocs), sans interpolation. */
    fun heightAt(worldX: Int, worldZ: Int): Int {
        val ix = Math.floorDiv(worldX - blockX, stepBlocks)
        val iz = Math.floorDiv(worldZ - blockZ, stepBlocks)
        return heightAtLocal(ix, iz)
    }

    fun toBitmap(): Bitmap {
        val n = size.coerceAtLeast(1)
        val pixels = IntArray(n * n)
        val step = stepBlocks.toFloat().coerceAtLeast(1f)
        for (z in 0 until n) {
            for (x in 0 until n) {
                val h = heightAtLocal(x, z)
                val base = elevationColor(h)
                val hL = heightAtLocal(x - 1, z)
                val hR = heightAtLocal(x + 1, z)
                val hU = heightAtLocal(x, z - 1)
                val hD = heightAtLocal(x, z + 1)
                val sx = (hR - hL) / (2f * step)
                val sz = (hD - hU) / (2f * step)
                val shade = (1.0f - (sx + sz) * 0.9f).coerceIn(0.52f, 1.38f)
                val r = (((base shr 16) and 0xFF) * shade).toInt().coerceIn(0, 255)
                val g = (((base shr 8) and 0xFF) * shade).toInt().coerceIn(0, 255)
                val b = ((base and 0xFF) * shade).toInt().coerceIn(0, 255)
                pixels[z * n + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return Bitmap.createBitmap(pixels, n, n, Bitmap.Config.ARGB_8888)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SeedReliefTile) return false
        return dimension == other.dimension && blockX == other.blockX && blockZ == other.blockZ &&
            spanBlocks == other.spanBlocks && size == other.size && minY == other.minY &&
            maxY == other.maxY && heights.contentEquals(other.heights)
    }

    override fun hashCode(): Int {
        var r = dimension.hashCode()
        r = 31 * r + blockX
        r = 31 * r + blockZ
        r = 31 * r + spanBlocks
        r = 31 * r + size
        r = 31 * r + minY
        r = 31 * r + maxY
        r = 31 * r + heights.contentHashCode()
        return r
    }

    companion object {
        private val STOPS = arrayOf(
            63 to 0xFF3E7A3A.toInt(),
            80 to 0xFF5E9B4A.toInt(),
            100 to 0xFF8FAE55.toInt(),
            130 to 0xFFB79C5E.toInt(),
            170 to 0xFF9A7A56.toInt(),
            210 to 0xFFB8B0A8.toInt(),
            280 to 0xFFF0F0F4.toInt(),
        )

        fun elevationColor(h: Int): Int {
            if (h <= 62) {
                val t = ((h + 64) / 126f).coerceIn(0f, 1f)
                return lerpColor(0xFF0B2A52.toInt(), 0xFF2E7BC4.toInt(), t)
            }
            if (h >= STOPS.last().first) return STOPS.last().second
            for (i in 0 until STOPS.size - 1) {
                val (h0, c0) = STOPS[i]
                val (h1, c1) = STOPS[i + 1]
                if (h <= h1) {
                    val t = ((h - h0) / (h1 - h0).toFloat()).coerceIn(0f, 1f)
                    return lerpColor(c0, c1, t)
                }
            }
            return STOPS.last().second
        }

        private fun lerpColor(a: Int, b: Int, t: Float): Int {
            val ar = (a shr 16) and 0xFF
            val ag = (a shr 8) and 0xFF
            val ab = a and 0xFF
            val br = (b shr 16) and 0xFF
            val bg = (b shr 8) and 0xFF
            val bb = b and 0xFF
            val r = (ar + (br - ar) * t).toInt().coerceIn(0, 255)
            val g = (ag + (bg - ag) * t).toInt().coerceIn(0, 255)
            val bl = (ab + (bb - ab) * t).toInt().coerceIn(0, 255)
            return (0xFF shl 24) or (r shl 16) or (g shl 8) or bl
        }

        fun from(mc: Messages.SeedRelief): SeedReliefTile = SeedReliefTile(
            mc.dimension, mc.blockX, mc.blockZ, mc.spanBlocks, mc.size, mc.minY, mc.maxY, mc.heights,
        )
    }
}

/** Resultat d'une recherche avancee de la carte seed. */
data class SeedSearchHit(
    val x: Int,
    val z: Int,
    val x2: Int,
    val z2: Int,
    val distance: Int,
    val id: String,
    val id2: String,
    val extra: Int,
) {
    companion object {
        fun from(e: Messages.SearchResult) = SeedSearchHit(e.x, e.z, e.x2, e.z2, e.distance, e.id, e.id2, e.extra)
    }
}

/** Etat de la derniere recherche avancee (chargement, resultats, message). */
data class SeedSearchUi(
    val kind: Int = 0,
    val loading: Boolean = false,
    val results: List<SeedSearchHit> = emptyList(),
    val message: String = "",
    val originX: Int = 0,
    val originZ: Int = 0,
)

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
    /** Tuiles de carte seed (biomes réels de la graine) chargées en mémoire. */
    val seedTiles: Map<SeedKey, SeedTile> = emptyMap(),
    /** Le PC a signalé que la graine n'est pas disponible (multi / mod ancien). */
    val seedUnavailable: Boolean = false,
    /** Structures déterministes chargées, indexées par "$dimension|cellX|cellZ". */
    val seedStructures: Map<String, List<SeedStructure>> = emptyMap(),
    /** Cellules de structures déjà demandées (même vide) pour la dimension courante. */
    val seedStructureCells: Set<String> = emptySet(),
    /** Terrain de surface (textures) des chunks de la carte seed, indexé par "$dimension|cx|cz". */
    val seedTerrain: Map<String, ChunkTile> = emptyMap(),
    /** Tuiles de relief (calque Elevation) de la carte seed, indexees par "$dimension|bx|bz|span". */
    val seedRelief: Map<String, SeedReliefTile> = emptyMap(),
    /** Derniere recherche avancee (structure/biome le plus proche, combinaison, terrain). */
    val seedSearch: SeedSearchUi = SeedSearchUi(),
    /** Waypoint actuellement sélectionné (fiche détail) et waypoint suivi (flèche + distance). */
    val selectedWaypointId: Long? = null,
    val trackedWaypointId: Long? = null,
)
