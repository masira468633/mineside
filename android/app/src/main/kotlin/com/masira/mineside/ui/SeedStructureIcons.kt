package com.masira.mineside.ui

import com.masira.mineside.map.SeedStructure

/**
 * Apparence des marqueurs de structures déterministes sur la carte seed :
 * couleur par famille, libellé français court et clé de légende (regroupement).
 */
object SeedStructureIcons {
    data class Style(val label: String, val colorArgb: Int, val family: String)

    private fun style(label: String, color: Int, family: String) = Style(label, color, family)

    private val STYLES: List<Pair<String, Style>> = listOf(
        "village" to style("Village", 0xFFE0A84A.toInt(), "village"),
        "pillager_outpost" to style("Avant-poste pillard", 0xFF9C9C9C.toInt(), "pillager"),
        "mansion" to style("Manoir", 0xFF7A4A2A.toInt(), "mansion"),
        "stronghold" to style("Stronghold", 0xFF4FD1C5.toInt(), "stronghold"),
        "fortress" to style("Forteresse", 0xFFD9534F.toInt(), "fortress"),
        "bastion_remnant" to style("Bastion", 0xFFB8860B.toInt(), "bastion"),
        "end_city" to style("Cité de l'End", 0xFFC48CE8.toInt(), "end_city"),
        "monument" to style("Monument", 0xFF3AA6B9.toInt(), "monument"),
        "trial_chambers" to style("Chambres d'épreuve", 0xFFB07A4A.toInt(), "trial"),
        "ancient_city" to style("Cité antique", 0xFF6FA8DC.toInt(), "ancient_city"),
        "desert_pyramid" to style("Pyramide", 0xFFE8CF6A.toInt(), "pyramid"),
        "jungle_temple" to style("Temple jungle", 0xFF5FA84A.toInt(), "jungle_temple"),
        "swamp_hut" to style("Hutte marais", 0xFF6F8A4A.toInt(), "swamp_hut"),
        "igloo" to style("Igloo", 0xFFBFE8F5.toInt(), "igloo"),
        "shipwreck" to style("Épave", 0xFF8A6A4A.toInt(), "shipwreck"),
        "ocean_ruin" to style("Ruines océaniques", 0xFF4A8AB8.toInt(), "ocean_ruin"),
        "ruined_portal" to style("Portail ruiné", 0xFF9B59B6.toInt(), "ruined_portal"),
        "buried_treasure" to style("Trésor", 0xFFFFD700.toInt(), "buried_treasure"),
        "mineshaft" to style("Mine", 0xFFA0835A.toInt(), "mineshaft"),
        "desert_well" to style("Puits du désert", 0xFFD9C27A.toInt(), "desert_well"),
        "geode" to style("Géode", 0xFF7C5CBF.toInt(), "geode"),
        "nether_fossil" to style("Fossile", 0xFFC2B280.toInt(), "nether_fossil"),
        "trail_ruins" to style("Ruines de sentier", 0xFFC9A86A.toInt(), "trail_ruins"),
        "pool" to style("Piscine", 0xFF48B8D0.toInt(), "pool"),
        "fossil" to style("Fossile", 0xFFC2B280.toInt(), "nether_fossil"),
    )

    private val cache = HashMap<String, Style>()

    fun styleFor(s: SeedStructure): Style = styleForId(s.id)

    fun styleForId(id: String): Style {
        val key = id.removePrefix("minecraft:")
        synchronized(cache) { cache[key]?.let { return it } }
        var st: Style? = null
        for ((k, v) in STYLES) {
            if (key == k || key.startsWith(k) || key.endsWith("_$k") || key.contains("$k/") || key.contains(k)) {
                st = v
                break
            }
        }
        if (st == null) {
            val h = key.hashCode()
            val hue = (h and 0x7FFFFFFF) % 360
            val color = android.graphics.Color.HSVToColor(floatArrayOf(hue.toFloat(), 0.55f, 0.92f))
            val label = key.replace('_', ' ').replaceFirstChar { it.uppercase() }
            st = Style(label, color, key)
        }
        synchronized(cache) { cache[key] = st }
        return st
    }

    /** Libellé court pour l'affichage sous un marqueur. */
    fun shortLabel(s: SeedStructure): String {
        val st = styleFor(s)
        return if (st.label.length > 14) st.label.take(13) + "…" else st.label
    }

    /** Clé de regroupement pour la légende (famille). */
    fun family(s: SeedStructure): String = styleFor(s).family
}
