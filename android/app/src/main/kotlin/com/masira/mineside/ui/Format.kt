package com.masira.mineside.ui

import com.masira.mineside.protocol.Protocol
import java.util.Locale

fun prettifyId(id: String): String {
    val path = id.substringAfter(':', id).substringAfterLast('/')
    if (path.isBlank()) return id
    return path.split('_').filter { it.isNotEmpty() }.joinToString(" ") { word ->
        word.replaceFirstChar { c -> if (c.isLowerCase()) c.titlecase(Locale.ROOT) else c.toString() }
    }
}

fun dimensionLabel(id: String): String = when (id) {
    "minecraft:overworld" -> "Surface (Overworld)"
    "minecraft:the_nether" -> "Nether"
    "minecraft:the_end" -> "End"
    else -> prettifyId(id)
}

fun difficultyLabel(d: Int): String = when (d) {
    0 -> "Paisible"
    1 -> "Facile"
    2 -> "Normal"
    3 -> "Difficile"
    else -> d.toString()
}

fun weatherLabel(flags: Int): String = when {
    flags and Protocol.WORLD_THUNDER != 0 -> "Orage"
    flags and Protocol.WORLD_RAIN != 0 -> "Pluie"
    else -> "Ensoleillé"
}

fun worldTimeLabel(dayTime: Long): String {
    val t = ((dayTime % 24000L) + 24000L) % 24000L
    val totalMinutes = ((t * 60L / 1000L + 6L * 60L) % 1440L).toInt()
    return String.format(Locale.ROOT, "%02d:%02d", totalMinutes / 60, totalMinutes % 60)
}

fun dayCount(dayTime: Long): Long = Math.floorDiv(dayTime, 24000L) + 1

fun directionLabel(yaw: Float): String {
    val norm = ((yaw % 360f) + 360f) % 360f
    val index = (((norm + 45f) / 90f).toInt()) % 4
    return listOf("Sud", "Ouest", "Nord", "Est")[index]
}

fun playerFlagLabels(flags: Int): List<String> {
    val out = ArrayList<String>()
    if (flags and Protocol.PLAYER_SPRINTING != 0) out += "Sprint"
    if (flags and Protocol.PLAYER_SNEAKING != 0) out += "Accroupi"
    if (flags and Protocol.PLAYER_FLYING != 0) out += "En vol"
    if (flags and Protocol.PLAYER_ON_GROUND != 0) out += "Au sol"
    if (flags and Protocol.PLAYER_IN_WATER != 0) out += "Dans l'eau"
    if (flags and Protocol.PLAYER_CREATIVE != 0) out += "Créatif"
    if (flags and Protocol.PLAYER_SPECTATOR != 0) out += "Spectateur"
    if (flags and Protocol.PLAYER_INVULNERABLE != 0) out += "Invulnérable"
    return out
}

fun roman(n: Int): String {
    if (n <= 0) return ""
    val values = intArrayOf(1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1)
    val symbols = arrayOf("M", "CM", "D", "CD", "C", "XC", "L", "XL", "X", "IX", "V", "IV", "I")
    var v = n
    val sb = StringBuilder()
    for (i in values.indices) {
        while (v >= values[i]) {
            sb.append(symbols[i])
            v -= values[i]
        }
    }
    return sb.toString()
}

fun formatDurationTicks(ticks: Int): String {
    val totalSeconds = ticks / 20
    return if (totalSeconds >= 60) "${totalSeconds / 60} min ${totalSeconds % 60} s" else "$totalSeconds s"
}

/** Couleur d'un point d'entité sur la carte selon les flags ENTITY_* du protocole. */
fun entityColor(flags: Int): Int = when {
    flags and Protocol.ENTITY_PLAYER != 0 -> 0xFF55FFFF.toInt()
    flags and Protocol.ENTITY_ITEM != 0 -> 0xFFFFD700.toInt()
    flags and Protocol.ENTITY_BOSS != 0 -> 0xFFFF55FF.toInt()
    flags and Protocol.ENTITY_HOSTILE != 0 -> 0xFFFF4040.toInt()
    flags and Protocol.ENTITY_PASSIVE != 0 -> 0xFF66FF66.toInt()
    else -> 0xFFDDDDDD.toInt()
}

fun oneDecimal(v: Double): String = String.format(Locale.ROOT, "%.1f", v)

fun oneDecimal(v: Float): String = String.format(Locale.ROOT, "%.1f", v)

fun humanizeBytes(bytes: Long): String = when {
    bytes < 1024 -> "$bytes o"
    bytes < 1024 * 1024 -> String.format(Locale.ROOT, "%.1f Ko", bytes / 1024.0)
    else -> String.format(Locale.ROOT, "%.1f Mo", bytes / (1024.0 * 1024.0))
}
