package com.masira.mineside.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.masira.mineside.protocol.Messages
import com.masira.mineside.protocol.Protocol
import org.json.JSONObject
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Rendu texturé des chunks de carte (carte principale et terrain de la carte seed) à partir des
 * vraies textures de blocs du jar (dossier assets/mc/block, mapping assets/mc/blocktex.json).
 * Chaque chunk est rendu en 16 blocs x [PX] pixels par bloc, teinté par biome, ombré par le relief,
 * assombri sous l'eau et mis en cache LRU.
 */
object MapTextures {
    private const val PX = 8
    private const val OUT = 16 * PX
    private const val MAX_BITMAPS = 96
    private const val MAX_TEXTURES = 96
    private const val WATER_COLOR = 0xFF2B4E9B.toInt()
    private const val WATER_TINT = 0x3F76E4
    private const val EMPTY_COLOR = 0xFF12151C.toInt()

    private class TexSpec(val top: String?, val side: String?, val tint: String)
    private class TexData(val pixels: IntArray, val w: Int, val h: Int)

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var specs: Map<String, TexSpec>? = null

    private val lock = Any()
    private val texCache = object : LinkedHashMap<String, TexData?>(MAX_TEXTURES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TexData?>?): Boolean = size > MAX_TEXTURES
    }
    private val bitmapCache = object : LinkedHashMap<Long, Bitmap>(MAX_BITMAPS, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Bitmap>?): Boolean = size > MAX_BITMAPS
    }

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    fun clearCache() {
        synchronized(lock) {
            bitmapCache.clear()
        }
    }

    /** Bitmap 128x128 (8 px/bloc) du chunk texturé, ou null si la source est absente. */
    fun chunkBitmap(tile: ChunkTile): Bitmap? {
        val src = tile.source ?: return null
        val cacheKey = (tile.key shl 20) xor (System.identityHashCode(src).toLong() and 0xFFFFFL)
        synchronized(lock) { bitmapCache[cacheKey]?.let { return it } }
        val bmp = render(tile, src)
        if (bmp != null) {
            synchronized(lock) { bitmapCache[cacheKey] = bmp }
        }
        return bmp
    }

    private fun ensureSpecs() {
        if (specs != null) return
        val ctx = appContext ?: return
        val map = HashMap<String, TexSpec>()
        runCatching {
            ctx.assets.open("mc/blocktex.json").bufferedReader().use { rd ->
                val root = JSONObject(rd.readText())
                val keys = root.keys()
                while (keys.hasNext()) {
                    val id = keys.next()
                    val o = root.optJSONObject(id) ?: continue
                    map[id] = TexSpec(
                        top = o.optString("top", "").ifBlank { null },
                        side = o.optString("side", "").ifBlank { null },
                        tint = o.optString("tint", "none"),
                    )
                }
            }
        }
        synchronized(lock) { if (specs == null) specs = map }
    }

    private fun normId(id: String): String = id.removePrefix("minecraft:").lowercase(Locale.ROOT)

    private fun loadTex(path: String?): TexData? {
        if (path.isNullOrBlank()) return null
        synchronized(lock) {
            if (texCache.containsKey(path)) return texCache[path]
        }
        val ctx = appContext ?: return null
        val bmp = runCatching { ctx.assets.open("mc/$path").use { BitmapFactory.decodeStream(it) } }.getOrNull()
        val data = bmp?.let { toFrame(it) }
        bmp?.recycle()
        synchronized(lock) { texCache[path] = data }
        return data
    }

    /** Ne garde que la première frame (les textures animées sont des bandes verticales). */
    private fun toFrame(bmp: Bitmap): TexData {
        var w = bmp.width
        var h = bmp.height
        if (h > w && h % w == 0) h = w
        if (w > h && w % h == 0) w = h
        w = w.coerceAtLeast(1)
        h = h.coerceAtLeast(1)
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        return TexData(px, w, h)
    }

    private fun resolvePath(entry: Messages.PaletteEntry, spec: TexSpec?): String? {
        spec?.top?.let { return it }
        spec?.side?.let { return it }
        val name = normId(entry.blockId)
        val ctx = appContext ?: return null
        val cands = ArrayList<String>()
        when (name) {
            "water" -> cands += "block/water_still.png"
            "lava" -> cands += "block/lava_still.png"
            "grass_block", "grass" -> { cands += "block/grass_block_top.png"; cands += "block/grass_block_side.png" }
            "snow" -> cands += "block/snow.png"
            "ice" -> cands += "block/ice.png"
            "podzol" -> cands += "block/podzol_top.png"
            "mycelium" -> cands += "block/mycelium_top.png"
            "crimson_nylium" -> cands += "block/crimson_nylium.png"
            "warped_nylium" -> cands += "block/warped_nylium.png"
        }
        val base = when {
            name.endsWith("_wall") -> name.removeSuffix("_wall")
            name.endsWith("_slab") -> name.removeSuffix("_slab")
            name.endsWith("_stairs") -> name.removeSuffix("_stairs")
            else -> name
        }
        cands += "block/$name.png"
        cands += "block/${base}_top.png"
        cands += "block/${base}_side.png"
        cands += "block/${base}.png"
        for (c in cands) {
            val ok = runCatching { ctx.assets.open("mc/$c").use { true } }.getOrDefault(false)
            if (ok) return c
        }
        return null
    }

    private fun resolveTint(entry: Messages.PaletteEntry, spec: TexSpec?, texPath: String?): String {
        spec?.tint?.let { if (it.isNotBlank() && it != "none") return it }
        val name = normId(entry.blockId)
        val path = texPath.orEmpty()
        return when {
            name == "water" || path.contains("water") -> "water"
            name == "grass_block" || name == "grass" || path.contains("grass_block_top") -> "grass"
            name.contains("leaves") || name.contains("mangrove_roots") || path.contains("leaves") || path.contains("vine") -> "foliage"
            name.startsWith("lily_pad") || name.startsWith("hanging_roots") -> "foliage"
            else -> "none"
        }
    }

    private fun render(tile: ChunkTile, src: Messages.MapChunk): Bitmap? {
        ensureSpecs()
        val sp = specs ?: emptyMap()
        val palette = src.palette
        val biomes = src.biomes
        val n = palette.size
        val texs = Array(n) { i ->
            val e = palette[i]
            val spec = sp[normId(e.blockId)]
            val path = resolvePath(e, spec)
            loadTex(path) to resolveTint(e, spec, path)
        }
        val buf = IntArray(OUT * OUT)
        val tops = tile.tops
        val cave = src.kind == Protocol.MAP_KIND_CAVE
        val colPi = IntArray(256)
        val colTint = IntArray(256)
        val colFactor = FloatArray(256)
        val colUnder = BooleanArray(256)
        val colEmpty = BooleanArray(256)

        for (i in 0 until Protocol.MAP_COLUMNS) {
            val pi = src.paletteIndex(i)
            val bi = src.biomeIndex(i)
            val flags = src.colFlags(i)
            val emptyCol = flags and Protocol.MAP_COL_EMPTY != 0 || pi !in 0 until n
            colPi[i] = if (emptyCol) -1 else pi
            colEmpty[i] = emptyCol
            val biome = biomes.getOrNull(bi)
            val br = biome?.r ?: 255
            val bg = biome?.g ?: 255
            val bb = biome?.b ?: 255
            var tr = 255
            var tg = 255
            var tb = 255
            if (!emptyCol) {
                val e = palette[pi]
                val tint = texs[pi].second
                when (tint) {
                    "grass" -> { tr = br; tg = bg; tb = bb }
                    "foliage" -> { tr = br; tg = bg; tb = bb }
                    "water" -> { tr = (WATER_TINT shr 16) and 0xFF; tg = (WATER_TINT shr 8) and 0xFF; tb = WATER_TINT and 0xFF }
                    "constant" -> { tr = e.r; tg = e.g; tb = e.b }
                    else -> if (tint.startsWith("#") && tint.length == 7) {
                        runCatching {
                            tr = tint.substring(1, 3).toInt(16)
                            tg = tint.substring(3, 5).toInt(16)
                            tb = tint.substring(5, 7).toInt(16)
                        }
                    }
                }
            }
            colTint[i] = (tr shl 16) or (tg shl 8) or tb
            colUnder[i] = flags and Protocol.MAP_COL_UNDERWATER != 0
        }

        for (z in 0 until 16) {
            for (x in 0 until 16) {
                val i = z * 16 + x
                val pi = colPi[i]
                if (pi < 0) {
                    fillBlock(buf, x, z, EMPTY_COLOR, 0f)
                    continue
                }
                val flags = src.colFlags(i)
                var factor = 1f
                if (cave) {
                    factor = if (flags and Protocol.MAP_COL_CAVE != 0) 0.90f else 0.38f
                } else {
                    var sum = 0
                    var cnt = 0
                    if (x > 0 && !colEmpty[i - 1]) { sum += tops[i - 1]; cnt++ }
                    if (x < 15 && !colEmpty[i + 1]) { sum += tops[i + 1]; cnt++ }
                    if (z > 0 && !colEmpty[i - 16]) { sum += tops[i - 16]; cnt++ }
                    if (z < 15 && !colEmpty[i + 16]) { sum += tops[i + 16]; cnt++ }
                    factor = if (cnt == 0) 1f else {
                        val avg = sum.toFloat() / cnt
                        (1.0f + (tops[i] - avg) * 0.035f).coerceIn(0.70f, 1.30f)
                    }
                    if (flags and Protocol.MAP_COL_UNDERWATER != 0) factor *= 0.92f
                    if (palette[pi].kindFlags and Protocol.MAP_BLOCK_ORE != 0) factor *= 1.12f
                }
                val tint = colTint[i]
                val tr = ((tint shr 16) and 0xFF) / 255f
                val tg = ((tint shr 8) and 0xFF) / 255f
                val tb = (tint and 0xFF) / 255f
                val under = !cave && colUnder[i]
                val data = texs[pi].first
                if (data == null) {
                    val e = palette[pi]
                    val r = (e.r * tr * factor).roundToInt().coerceIn(0, 255)
                    val g = (e.g * tg * factor).roundToInt().coerceIn(0, 255)
                    val b = (e.b * tb * factor).roundToInt().coerceIn(0, 255)
                    var c = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    if (under) c = blend(c, WATER_COLOR, 0.30f)
                    fillBlock(buf, x, z, c, 0f)
                } else {
                    fillBlockTex(buf, x, z, data, tr, tg, tb, factor, under)
                }
            }
        }
        return Bitmap.createBitmap(buf, OUT, OUT, Bitmap.Config.ARGB_8888)
    }

    private fun fillBlock(buf: IntArray, bx: Int, bz: Int, color: Int, unused: Float) {
        val ox = bx * PX
        val oz = bz * PX
        for (dy in 0 until PX) {
            val row = (oz + dy) * OUT + ox
            for (dx in 0 until PX) buf[row + dx] = color
        }
    }

    private fun fillBlockTex(
        buf: IntArray, bx: Int, bz: Int, tex: TexData,
        tr: Float, tg: Float, tb: Float, factor: Float, underwater: Boolean,
    ) {
        val ox = bx * PX
        val oz = bz * PX
        for (dy in 0 until PX) {
            val ty = (dy * tex.h) / PX
            val row = (oz + dy) * OUT + ox
            for (dx in 0 until PX) {
                val tx = (dx * tex.w) / PX
                val p = tex.pixels[ty * tex.w + tx]
                val a = (p ushr 24) and 0xFF
                val r = (((p shr 16) and 0xFF) * tr * factor).roundToInt().coerceIn(0, 255)
                val g = (((p shr 8) and 0xFF) * tg * factor).roundToInt().coerceIn(0, 255)
                val b = ((p and 0xFF) * tb * factor).roundToInt().coerceIn(0, 255)
                var c = (a shl 24) or (r shl 16) or (g shl 8) or b
                if (underwater) c = blend(c, WATER_COLOR, 0.30f)
                buf[row + dx] = c
            }
        }
    }

    private fun blend(a: Int, b: Int, t: Float): Int {
        val u = 1f - t
        val ar = (a shr 16) and 0xFF
        val ag = (a shr 8) and 0xFF
        val ab = a and 0xFF
        val br = (b shr 16) and 0xFF
        val bg = (b shr 8) and 0xFF
        val bb = b and 0xFF
        return (0xFF shl 24) or
            (((ar * u + br * t).roundToInt().coerceIn(0, 255)) shl 16) or
            (((ag * u + bg * t).roundToInt().coerceIn(0, 255)) shl 8) or
            ((ab * u + bb * t).roundToInt().coerceIn(0, 255))
    }
}
