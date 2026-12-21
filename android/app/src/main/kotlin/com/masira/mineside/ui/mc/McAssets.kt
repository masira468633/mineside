package com.masira.mineside.ui.mc

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale

/**
 * Ressources Minecraft embarquées (extraites du jar 26.4.1 par tools/extract-mc-assets.ps1) :
 * icônes d'objets/blocs, sprites GUI, police pixélisée et noms français des objets.
 */
object McAssets {
    @Volatile
    private var appContext: Context? = null
    private val cache = HashMap<String, Bitmap?>()
    private val lock = Any()

    @Volatile
    private var lang: Map<String, String>? = null

    @Volatile
    private var icons: Map<String, String>? = null

    private val DIACRITICS = Regex("\\p{M}+")

    fun init(context: Context) {
        if (appContext == null) appContext = context.applicationContext
    }

    /** Précharge police, sprites et langue (à appeler sur un thread IO). */
    fun warmup() {
        fontBitmap()
        ensureLang()
        ensureIcons()
        listOf(
            "slot", "slot_frame", "button", "button_highlighted", "button_disabled",
            "heart_full", "heart_half", "heart_empty",
            "armor_full", "armor_half", "armor_empty",
            "food_full", "food_half", "food_empty",
        ).forEach { gui(it) }
    }

    private fun open(name: String): Bitmap? {
        val ctx = appContext ?: return null
        return try {
            ctx.assets.open("mc/$name").use { BitmapFactory.decodeStream(it) }
        } catch (_: Exception) {
            null
        }
    }

    private fun asset(name: String): Bitmap? = synchronized(cache) {
        if (cache.containsKey(name)) return cache[name]
        val bmp = open(name)
        cache[name] = bmp
        bmp
    }

    fun gui(name: String): Bitmap? = asset("gui/$name.png")

    fun fontBitmap(): Bitmap? = asset("font/ascii.png")

    /** Icône 16x16/16x16 d'un objet ou d'un bloc Minecraft (null si introuvable). */
    fun itemIcon(itemId: String): Bitmap? {
        val trimmed = itemId.trim()
        if (trimmed.isEmpty()) return null
        val namespace = trimmed.substringBefore(':', "minecraft")
        if (namespace != "minecraft") return null
        val path = trimmed.substringAfter(':', trimmed)
        val key = "icon:$path"
        synchronized(cache) {
            if (cache.containsKey(key)) return cache[key]
            ensureIcons()
            var found: Bitmap? = null
            // Table générée par l'extraction : couvre tous les objets (bouclier, lits, bannières, coffres...).
            icons?.get(path)?.let { mapped ->
                found = open(mapped)
            }
            if (found == null) {
                for (cand in iconCandidates(path)) {
                    found = open(cand)
                    if (found != null) break
                }
            }
            cache[key] = found
            return found
        }
    }

    /** Tête/visage 16x16 d'une entité (recadré de la texture entité du jar) pour le radar et les waypoints. */
    fun entityFace(typeId: String): Bitmap? {
        val path = typeId.trim().removePrefix("minecraft:").lowercase(Locale.ROOT)
        if (path.isEmpty()) return null
        val key = "face:$path"
        synchronized(cache) {
            if (cache.containsKey(key)) return cache[key]
            var found: Bitmap? = null
            val candidates = ArrayList<String>()
            candidates += entityTextureCandidates(path)
            candidates += "special/head_$path.png"
            for (c in candidates) {
                val tex = open(c) ?: continue
                found = if (tex.width >= 16 && tex.height >= 16) {
                    val crop = Bitmap.createBitmap(tex, 8, 8, 10.coerceAtMost(tex.width - 8), 10.coerceAtMost(tex.height - 8))
                    val face = Bitmap.createBitmap(crop, 0, 0, 8, 8)
                    if (crop !== face) crop.recycle()
                    val scaled = Bitmap.createScaledBitmap(face, 16, 16, false)
                    if (scaled !== face) face.recycle()
                    scaled
                } else {
                    tex
                }
                break
            }
            cache[key] = found
            return found
        }
    }

    private fun entityTextureCandidates(path: String): List<String> {
        val out = ArrayList<String>()
        out += "entity/$path/$path.png"
        out += "entity/$path.png"
        val alias = when (path) {
            "ender_dragon" -> listOf("entity/enderdragon/dragon.png")
            "zombie_villager" -> listOf("entity/zombie_villager/zombie_villager.png", "entity/zombie_villager.png")
            "iron_golem" -> listOf("entity/iron_golem/iron_golem.png", "entity/iron_golem.png")
            "snow_golem" -> listOf("entity/snow_golem.png")
            "wither" -> listOf("entity/wither/wither.png", "entity/wither.png")
            "evoker", "vindicator", "pillager", "illusioner", "ravager" ->
                listOf("entity/illager/$path.png", "entity/illager.png")
            "witch" -> listOf("entity/witch.png")
            "vex" -> listOf("entity/vex/vex.png", "entity/vex.png")
            "wandering_trader" -> listOf("entity/wandering_trader.png")
            "trader_llama" -> listOf("entity/llama/trader_llama.png")
            "mooshroom" -> listOf("entity/cow/red_mooshroom.png", "entity/cow/mooshroom.png")
            "brown_mooshroom" -> listOf("entity/cow/brown_mooshroom.png")
            "zombie_horse" -> listOf("entity/horse/zombie_horse.png")
            "skeleton_horse" -> listOf("entity/horse/skeleton_horse.png")
            "donkey" -> listOf("entity/horse/donkey.png")
            "mule" -> listOf("entity/horse/mule.png")
            "horse" -> listOf("entity/horse/horse_white.png", "entity/horse/horse_brown.png")
            "player" -> listOf("special/head_player.png")
            "item" -> listOf("item/stone.png")
            else -> emptyList()
        }
        out += alias
        return out.distinct()
    }

    /** Icône de waypoint : noms symboliques, id d'objet ou id d'entité (visage). */
    fun waypointIcon(icon: String): Bitmap? {
        val key = icon.trim()
        if (key.isEmpty()) return null
        return when (key) {
            "skull" -> itemIcon("minecraft:skeleton_skull")
            "bed" -> itemIcon("minecraft:red_bed")
            "portal" -> itemIcon("minecraft:obsidian")
            "banner", "flag" -> itemIcon("minecraft:white_banner")
            "lodestone" -> itemIcon("minecraft:lodestone")
            "star" -> itemIcon("minecraft:nether_star")
            "home" -> itemIcon("minecraft:compass")
            "shield" -> itemIcon("minecraft:shield")
            else -> if (key.contains(':')) {
                val ns = key.substringBefore(':')
                if (ns == "minecraft") {
                    val p = key.substringAfter(':')
                    if (p.contains("_head") || p == "player_head" || p == "skeleton_skull" || p == "wither_skeleton_skull") itemIcon(key) ?: entityFace(p)
                    else entityFace(key)
                } else itemIcon(key) ?: entityFace(key)
            } else {
                itemIcon("minecraft:$key")
            }
        }
    }

    /** Table des 1686 icônes (path d'objet -> fichier PNG embarqué), générée par tools/extract-mc-assets.ps1. */
    private fun ensureIcons() {
        if (icons != null) return
        synchronized(lock) {
            if (icons != null) return
            val map = HashMap<String, String>(2048)
            try {
                val ctx = appContext
                if (ctx != null) {
                    val txt = ctx.assets.open("mc/icons.json")
                        .bufferedReader(Charsets.UTF_8)
                        .use { it.readText() }
                    val obj = JSONObject(txt)
                    val keys = obj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        map[k] = obj.optString(k, "")
                    }
                }
            } catch (_: Exception) {
                // pas de table : repli sur les candidats heuristiques
            }
            icons = map
        }
    }

    private fun iconCandidates(path: String): List<String> {
        val bases = LinkedHashSet<String>()
        bases += path
        val suffixes = listOf(
            "_slab", "_stairs", "_wall", "_fence_gate", "_fence", "_trapdoor", "_door",
            "_button", "_pressure_plate", "_sign", "_hanging_sign",
        )
        for (s in suffixes) if (path.endsWith(s)) bases += path.removeSuffix(s)
        val out = ArrayList<String>()
        out += "item/$path.png"
        for (b in bases) {
            out += "block/$b.png"
            out += "block/${b}_side.png"
            out += "block/${b}_top.png"
            out += "block/${b}_front.png"
            out += "block/${b}_planks.png"
        }
        return out.distinct()
    }

    /** Nom français officiel d'un objet/bloc (repli : identifiant lisible). */
    fun itemName(itemId: String): String {
        val path = itemId.substringAfter(':', itemId)
        if (path.isBlank()) return itemId
        ensureLang()
        val map = lang
        if (map != null) {
            map["item.minecraft.$path"]?.let { return it }
            map["block.minecraft.$path"]?.let { return it }
        }
        return path.split('_')
            .filter { it.isNotEmpty() }
            .joinToString(" ") { w -> w.replaceFirstChar { it.titlecase(Locale.ROOT) } }
    }

    private fun ensureLang() {
        if (lang != null) return
        synchronized(lock) {
            if (lang != null) return
            val map = HashMap<String, String>(6000)
            try {
                val ctx = appContext
                if (ctx != null) {
                    val txt = ctx.assets.open("mc/lang/fr_fr.json")
                        .bufferedReader(Charsets.UTF_8)
                        .use { it.readText() }
                    val obj = JSONObject(txt)
                    val keys = obj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val v = obj.optString(k, "")
                        if (v.isNotEmpty()) map[k] = v
                    }
                }
            } catch (_: Exception) {
                // pas de noms traduits : repli sur les identifiants
            }
            lang = map
        }
    }

    /**
     * Rend une chaîne affichable par la police ASCII 128x128 de Minecraft :
     * accents retirés, ponctuation typographique convertie.
     */
    fun sanitize(input: String): String {
        if (input.isEmpty()) return ""
        val noFormat = if (input.indexOf('§') >= 0) input.replace(Regex("§."), "") else input
        val decomposed = Normalizer.normalize(noFormat, Normalizer.Form.NFD).replace(DIACRITICS, "")
        val sb = StringBuilder(decomposed.length + 4)
        for (ch in decomposed) {
            when {
                ch.code in 32..126 -> sb.append(ch)
                ch == 'œ' || ch == 'Œ' -> sb.append(if (ch == 'œ') "oe" else "OE")
                ch == 'æ' || ch == 'Æ' -> sb.append(if (ch == 'æ') "ae" else "AE")
                ch == '·' -> sb.append('-')
                ch == '—' || ch == '–' || ch == '−' -> sb.append('-')
                ch == '’' || ch == '‘' -> sb.append('\'')
                ch == '“' || ch == '”' || ch == '«' || ch == '»' -> sb.append('"')
                ch == '…' -> sb.append("...")
                ch == '×' -> sb.append('x')
                ch == '°' -> sb.append(" deg")
                ch == '\n' || ch == '\t' -> sb.append(' ')
                else -> sb.append('?')
            }
        }
        return sb.toString()
    }
}
