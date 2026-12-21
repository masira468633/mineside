package com.masira.mineside.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix

/** Filtres de couleurs des styles de carte (0 Minecraft, 1 Atlas, 2 Satellite, 3 Nuit). */
fun mapStyleFilter(style: Int): ColorFilter? = when (style) {
    1 -> ColorFilter.colorMatrix(
        ColorMatrix(
            floatArrayOf(
                1.02f, 0.12f, 0.04f, 0f, 8f,
                0.06f, 0.92f, 0.05f, 0f, 4f,
                0.02f, 0.10f, 0.70f, 0f, -6f,
                0f, 0f, 0f, 1f, 0f,
            ),
        ),
    )
    2 -> ColorFilter.colorMatrix(
        ColorMatrix(
            floatArrayOf(
                0.70f, 0.45f, 0.20f, 0f, -6f,
                0.35f, 0.65f, 0.20f, 0f, -6f,
                0.25f, 0.40f, 0.55f, 0f, -6f,
                0f, 0f, 0f, 1f, 0f,
            ),
        ),
    )
    3 -> ColorFilter.colorMatrix(
        ColorMatrix(
            floatArrayOf(
                0.42f, 0.08f, 0.06f, 0f, 2f,
                0.05f, 0.50f, 0.12f, 0f, 6f,
                0.10f, 0.18f, 0.78f, 0f, 18f,
                0f, 0f, 0f, 1f, 0f,
            ),
        ),
    )
    else -> null
}

fun mapStyleName(style: Int): String = when (style) {
    1 -> "ATLAS"
    2 -> "SATELLITE"
    3 -> "NUIT"
    else -> "MINECRAFT"
}

fun mapStyleAccent(style: Int): Color = when (style) {
    1 -> Color(0xFFE8C784)
    2 -> Color(0xFF8FD0B4)
    3 -> Color(0xFF7E8BFF)
    else -> Color(0xFF55FFFF)
}
