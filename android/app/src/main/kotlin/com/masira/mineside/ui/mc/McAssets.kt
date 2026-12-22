package com.masira.mineside.ui.mc

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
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
    /** Cache LRU des badges d'entité arrondis, clé = "type@taillePx" (32/64 px). */
    private val faceBadgeLru = object : LinkedHashMap<String, Bitmap?>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap?>?): Boolean = size > 128
    }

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
        prewarmEntityFaces()
    }

    private val PREWARM_ENTITIES = listOf(
        "player", "zombie", "skeleton", "creeper", "spider", "enderman", "villager",
        "zombie_villager", "cow", "pig", "sheep", "chicken", "wolf", "cat", "horse", "slime",
    )

    private fun prewarmEntityFaces() {
        for (id in PREWARM_ENTITIES) {
            try {
                entityFace(id)
            } catch (_: Exception) {
                // texture absente : le fallback sera tenté à l'affichage
            }
        }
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
        if (appContext == null) return null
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
        if (appContext == null) return null
        val key = "face:$path"
        synchronized(cache) {
            if (cache.containsKey(key)) return cache[key]
            var found: Bitmap? = null
            val spec = FACE_SPECS[path]
            if (spec != null) {
                val files = listOf(spec.file) + (FACE_ALIAS_FILES[path] ?: emptyList())
                for (file in files) {
                    val tex = open(file) ?: continue
                    // Une tete speciale generee (16x16) est deja un visage pret : ne pas la recadrer avec les UV d'une texture 64x64.
                    if (file.startsWith("special/head_") && tex.width == 16 && tex.height == 16) {
                        found = Bitmap.createScaledBitmap(tex, FACE_SIZE, FACE_SIZE, false)
                    } else {
                        found = cropFace(tex, spec.x, spec.y, spec.w, spec.h)
                    }
                    if (found != null) break
                }
            }
            if (found == null) {
                // Tetes speciales generees en 16x16 (player, wither, dragon...) : deja pretes.
                val head = open("special/head_$path.png")
                if (head != null) {
                    found = if (head.width == 16 && head.height == 16) {
                        Bitmap.createScaledBitmap(head, FACE_SIZE, FACE_SIZE, false)
                    } else {
                        cropFace(head, 8, 8, 8, 8)
                    }
                }
            }
            if (found == null) {
                for (c in entityTextureCandidates(path)) {
                    val tex = open(c) ?: continue
                    found = if (c.startsWith("special/head_") && tex.width == 16 && tex.height == 16) {
                        Bitmap.createScaledBitmap(tex, FACE_SIZE, FACE_SIZE, false)
                    } else {
                        cropFace(tex, 8, 8, 8, 8)
                    }
                    if (found != null) break
                }
            }
            cache[key] = found
            return found
        }
    }

    /** Recadre le visage (region UV du cube de tete) et le met a l'echelle 32x32 sans lissage (net sur ecrans haute densite). */
    private fun cropFace(tex: Bitmap, x: Int, y: Int, w: Int, h: Int): Bitmap? {
        if (w <= 0 || h <= 0 || tex.width < 2 || tex.height < 2) return null
        // Région entièrement dans la texture, sinon null (laisse tenter l'alias/fallback suivant).
        if (x < 0 || y < 0 || x + w > tex.width || y + h > tex.height) return null
        val crop = if (x == 0 && y == 0 && w == tex.width && h == tex.height) tex else Bitmap.createBitmap(tex, x, y, w, h)
        val scaled = Bitmap.createScaledBitmap(crop, FACE_SIZE, FACE_SIZE, false)
        if (scaled !== crop && crop !== tex) crop.recycle()
        return scaled
    }

    /** Cote du bitmap de visage d'entite : 32x32 (source 8x8/16x16 agrandie sans lissage). */
    private const val FACE_SIZE = 32

    /** Region UV du visage (x, y, largeur, hauteur) pour chaque entite, d'apres les modeles reels du jar 26.4.1. */
    private data class FaceSpec(val file: String, val x: Int, val y: Int, val w: Int, val h: Int)

    private val FACE_SPECS: Map<String, FaceSpec> = HashMap<String, FaceSpec>().apply {
        fun put(path: String, file: String, x: Int, y: Int, w: Int, h: Int) {
            this[path] = FaceSpec("entity/$file", x, y, w, h)
        }
        // Humains / humanoides (cube de tete 8x8x8 a l'origine -> visage en 8,8).
        put("player", "player/wide/steve.png", 8, 8, 8, 8)
        put("zombie", "zombie/zombie.png", 8, 8, 8, 8)
        put("husk", "zombie/husk.png", 8, 8, 8, 8)
        put("drowned", "zombie/drowned.png", 8, 8, 8, 8)
        put("frostbite", "zombie/frostbite.png", 8, 8, 8, 8)
        put("giant", "zombie/zombie.png", 8, 8, 8, 8)
        put("skeleton", "skeleton/skeleton.png", 8, 8, 8, 8)
        put("stray", "skeleton/stray.png", 8, 8, 8, 8)
        put("bogged", "skeleton/bogged.png", 8, 8, 8, 8)
        put("wither_skeleton", "skeleton/wither_skeleton.png", 8, 8, 8, 8)
        put("parched", "skeleton/parched.png", 8, 8, 8, 8)
        put("creeper", "creeper/creeper.png", 8, 8, 8, 8)
        put("enderman", "enderman/enderman.png", 8, 8, 8, 8)
        put("blaze", "blaze/blaze.png", 8, 8, 8, 8)
        put("breeze", "breeze/breeze.png", 8, 8, 8, 8)
        put("snow_golem", "snow_golem/snow_golem.png", 8, 8, 8, 8)
        put("allay", "allay/allay.png", 5, 5, 5, 5)
        put("vex", "illager/vex.png", 5, 5, 5, 5)
        // Villageois / illagers / golems (tete 8x10).
        put("villager", "villager/type/plains.png", 8, 8, 8, 10)
        put("wandering_trader", "wandering_trader/wandering_trader.png", 8, 8, 8, 10)
        put("evoker", "illager/evoker.png", 8, 8, 8, 10)
        put("vindicator", "illager/vindicator.png", 8, 8, 8, 10)
        put("pillager", "illager/pillager.png", 8, 8, 8, 10)
        put("illusioner", "illager/illusioner.png", 8, 8, 8, 10)
        put("ravager", "illager/ravager.png", 16, 16, 16, 20)
        put("witch", "witch/witch.png", 8, 8, 8, 10)
        put("iron_golem", "iron_golem/iron_golem.png", 8, 8, 8, 10)
        put("zombie_villager", "zombie_villager/type/plains.png", 8, 8, 8, 8)
        put("piglin", "piglin/piglin.png", 8, 8, 10, 8)
        put("piglin_brute", "piglin/piglin_brute.png", 8, 8, 10, 8)
        put("zombified_piglin", "piglin/zombified_piglin.png", 8, 8, 10, 8)
        put("copper_golem", "copper_golem/copper_golem.png", 10, 10, 8, 5)
        put("creaking", "creaking/creaking.png", 6, 6, 6, 10)
        put("warden", "warden/warden.png", 10, 42, 16, 16)
        put("guardian", "guardian/guardian.png", 16, 16, 12, 12)
        put("elder_guardian", "guardian/guardian_elder.png", 16, 16, 12, 12)
        put("shulker", "shulker/shulker_purple.png", 6, 58, 6, 6)
        // Animaux de ferme / compagnie.
        put("cow", "cow/cow_temperate.png", 6, 6, 8, 8)
        put("mooshroom", "cow/mooshroom_red.png", 6, 6, 8, 8)
        put("brown_mooshroom", "cow/mooshroom_brown.png", 6, 6, 8, 8)
        put("sheep", "sheep/sheep.png", 8, 8, 6, 6)
        put("pig", "pig/pig_temperate.png", 8, 8, 8, 8)
        put("chicken", "chicken/chicken_temperate.png", 3, 3, 4, 6)
        put("rabbit", "rabbit/rabbit_brown.png", 5, 21, 5, 5)
        put("wolf", "wolf/wolf.png", 4, 4, 6, 6)
        put("cat", "cat/cat_black.png", 4, 4, 7, 5)
        put("ocelot", "cat/ocelot.png", 4, 4, 7, 5)
        put("fox", "fox/fox.png", 7, 11, 8, 6)
        put("panda", "panda/panda.png", 9, 15, 13, 10)
        put("polar_bear", "bear/polarbear.png", 7, 7, 7, 7)
        put("llama", "llama/llama_creamy.png", 9, 9, 4, 4)
        put("trader_llama", "llama/llama_creamy.png", 9, 9, 4, 4)
        put("camel", "camel/camel.png", 28, 7, 7, 14)
        put("goat", "goat/goat.png", 44, 56, 5, 7)
        put("horse", "horse/horse_brown.png", 0, 20, 7, 5)
        put("donkey", "horse/donkey.png", 0, 20, 7, 5)
        put("mule", "horse/mule.png", 0, 20, 7, 5)
        put("zombie_horse", "horse/horse_zombie.png", 0, 20, 7, 5)
        put("skeleton_horse", "horse/horse_skeleton.png", 0, 20, 7, 5)
        put("bat", "bat/bat.png", 2, 9, 4, 3)
        put("parrot", "parrot/parrot_red_blue.png", 4, 4, 2, 3)
        put("bee", "bee/bee.png", 10, 10, 7, 7)
        put("armadillo", "armadillo/armadillo.png", 45, 17, 3, 5)
        put("sniffer", "sniffer/sniffer.png", 8, 26, 11, 18)
        put("nautilus", "nautilus/nautilus.png", 58, 58, 10, 4)
        // Creatures du Nether / End / ocean.
        put("ghast", "ghast/ghast.png", 16, 16, 16, 16)
        put("happy_ghast", "ghast/happy_ghast.png", 16, 16, 16, 16)
        put("hoglin", "hoglin/hoglin.png", 80, 20, 14, 6)
        put("zoglin", "hoglin/zoglin.png", 80, 20, 14, 6)
        put("strider", "strider/strider.png", 16, 16, 16, 14)
        put("phantom", "phantom/phantom.png", 5, 5, 7, 3)
        put("squid", "squid/squid.png", 12, 12, 12, 16)
        put("glow_squid", "squid/glow_squid.png", 12, 12, 12, 16)
        put("dolphin", "dolphin/dolphin.png", 6, 6, 8, 7)
        put("axolotl", "axolotl/axolotl_lucy.png", 5, 6, 8, 5)
        put("frog", "frog/frog_temperate.png", 9, 22, 7, 3)
        put("turtle", "turtle/turtle.png", 9, 6, 6, 5)
        put("ender_dragon", "enderdragon/dragon.png", 128, 46, 16, 16)
        put("cod", "fish/cod.png", 14, 3, 2, 4)
        put("salmon", "fish/salmon.png", 25, 3, 2, 4)
        put("pufferfish", "fish/pufferfish.png", 8, 8, 8, 8)
        put("tropical_fish", "fish/tropical_a.png", 8, 8, 8, 8)
    }

    /** Textures de repli par entite (variantes absentes de l'extraction ou nommees autrement). */
    private val FACE_ALIAS_FILES: Map<String, List<String>> = mapOf(
        "mooshroom" to listOf("entity/cow/mooshroom_red.png", "entity/cow/cow_temperate.png"),
        "brown_mooshroom" to listOf("entity/cow/mooshroom_brown.png", "entity/cow/cow_temperate.png"),
        "trader_llama" to listOf("entity/llama/llama_creamy.png"),
        "ocelot" to listOf("entity/cat/ocelot.png", "entity/cat/cat_black.png"),
        "zombie_horse" to listOf("entity/horse/horse_zombie.png", "entity/horse/horse_brown.png"),
        "skeleton_horse" to listOf("entity/horse/horse_skeleton.png", "entity/horse/horse_brown.png"),
        "ender_dragon" to listOf("entity/enderdragon/dragon.png"),
        "player" to listOf("special/head_player.png", "entity/player/wide/steve.png"),
        "wither" to listOf("special/head_wither.png"),
    )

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
