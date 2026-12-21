package com.masira.mineside.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** Épingle de waypoint propre (remplace les halos ronds noirs) : tête colorée + pointe, contour clair, icône optionnelle. */
internal fun DrawScope.drawWaypointPin(
    center: Offset,
    colorArgb: Int,
    radius: Float,
    icon: ImageBitmap? = null,
    selected: Boolean = false,
    tracked: Boolean = false,
) {
    val head = Offset(center.x, center.y - radius * 0.28f)
    val tip = Offset(center.x, center.y + radius * 1.42f)
    val color = Color(colorArgb)
    val outline = if (selected) Color(0xFFFFE066) else Color.White
    val outlineW = if (selected || tracked) 2.1.dp.toPx() else 1.35.dp.toPx()

    val tail = Path().apply {
        moveTo(center.x - radius * 0.74f, head.y + radius * 0.60f)
        lineTo(tip.x, tip.y)
        lineTo(center.x + radius * 0.74f, head.y + radius * 0.60f)
        close()
    }
    drawPath(tail, color)
    drawCircle(color, radius = radius, center = head)
    // Contour clair (pas de disque sombre).
    drawCircle(outline, radius = radius, center = head, style = Stroke(outlineW))
    drawLine(
        outline,
        Offset(center.x - radius * 0.74f, head.y + radius * 0.60f),
        tip,
        strokeWidth = outlineW,
    )
    drawLine(
        outline,
        Offset(center.x + radius * 0.74f, head.y + radius * 0.60f),
        tip,
        strokeWidth = outlineW,
    )
    if (tracked) {
        drawCircle(
            Color(0xFFFFB020),
            radius = radius + 3.2.dp.toPx(),
            center = head,
            style = Stroke(2.dp.toPx()),
        )
    }
    if (icon != null) {
        val sz = (radius * 1.45f).roundToInt().coerceAtLeast(2)
        drawImage(
            image = icon,
            dstOffset = IntOffset((head.x - sz / 2f).roundToInt(), (head.y - sz / 2f).roundToInt()),
            dstSize = IntSize(sz, sz),
            filterQuality = FilterQuality.None,
        )
    } else {
        drawCircle(Color.White, radius = radius * 0.30f, center = head)
    }
}

/** Marqueur d'entité : icône/visage entouré d'un fin anneau clair (ou pastille colorée cerclée), jamais de rond noir. */
internal fun DrawScope.drawEntityMarker(
    center: Offset,
    half: Float,
    icon: ImageBitmap?,
    fade: Float,
    ringArgb: Int?,
    highlight: Boolean,
    fallback: Color,
) {
    if (icon != null) {
        val ring = if (ringArgb != null) Color(ringArgb) else Color.White.copy(alpha = 0.82f)
        val ringW = if (ringArgb != null) 2.dp.toPx() else 1.1.dp.toPx()
        drawCircle(ring.copy(alpha = fade), radius = half + 1.1.dp.toPx(), center = center, style = Stroke(ringW))
        val sz = (half * 2f).roundToInt().coerceAtLeast(2)
        drawImage(
            image = icon,
            dstOffset = IntOffset((center.x - sz / 2f).roundToInt(), (center.y - sz / 2f).roundToInt()),
            dstSize = IntSize(sz, sz),
            alpha = fade,
            filterQuality = FilterQuality.None,
        )
    } else {
        val r = (half * 0.62f).coerceAtLeast(1.8f)
        drawCircle(fallback.copy(alpha = fade), radius = r, center = center)
        drawCircle(
            Color.White.copy(alpha = 0.85f * fade),
            radius = r,
            center = center,
            style = Stroke(1.2.dp.toPx()),
        )
    }
    if (highlight) {
        drawCircle(Color.Yellow, radius = half + 4.dp.toPx(), center = center, style = Stroke(2.dp.toPx()))
    }
}

/** Flèche directionnelle (flèche de joueur ou indicateur de suivi), angle 0 = vers le haut. */
internal fun DrawScope.drawArrowMarker(
    center: Offset,
    size: Float,
    fill: Color,
    outline: Color,
    outlineW: Float,
    angleRad: Float = 0f,
    halo: Boolean = false,
) {
    val sinA = sin(angleRad)
    val cosA = cos(angleRad)
    // Repère local : pointe en (0, -size), base en (±0.62*size, +0.62*size).
    fun rot(lx: Float, ly: Float): Offset = Offset(
        center.x + lx * cosA - ly * sinA,
        center.y + lx * sinA + ly * cosA,
    )
    if (halo) drawCircle(Color(0x332F9BFF), radius = size * 2.0f, center = center)
    val path = Path().apply {
        val tip = rot(0f, -size)
        val left = rot(-size * 0.62f, size * 0.62f)
        val right = rot(size * 0.62f, size * 0.62f)
        moveTo(tip.x, tip.y)
        lineTo(left.x, left.y)
        lineTo(right.x, right.y)
        close()
    }
    drawPath(path, fill)
    drawPath(path, outline, style = Stroke(outlineW))
    drawCircle(Color.White, radius = 2.dp.toPx(), center = center)
}
