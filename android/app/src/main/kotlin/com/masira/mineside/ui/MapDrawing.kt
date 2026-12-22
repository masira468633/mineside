package com.masira.mineside.ui

import android.graphics.Paint as AndroidPaint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.RectF
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.masira.mineside.ui.mc.McAssets
import com.masira.mineside.ui.mc.McFontMetrics
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/** Épingle de waypoint propre : halo sélection/suivi, ombre, tête colorée + pointe (drawCircle/drawLine, sans Path). */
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
    val base = Offset(center.x, head.y + radius * 0.35f)
    val color = Color(colorArgb)
    val outline = if (selected) Color(0xFFFFE066) else Color.White
    val outlineW = if (selected || tracked) 2.0.dp.toPx() else 1.35.dp.toPx()

    // Halo sélection / suivi.
    if (selected) {
        drawCircle(Color(0x55FFE066), radius = radius * 2.4f, center = head)
    } else if (tracked) {
        drawCircle(Color(0x55FFB020), radius = radius * 2.4f, center = head)
    }
    // Ombre portée.
    drawCircle(
        Color(0x55000000),
        radius = radius + outlineW,
        center = Offset(head.x, head.y + 1.4.dp.toPx()),
    )
    // Anneau suivi / sélection (double contour par cercles pleins, pas de Stroke).
    val ringColor = when {
        selected -> Color(0xFFFFE066)
        tracked -> Color(0xFFFFB020)
        else -> null
    }
    if (ringColor != null) {
        val ringOuter = radius + outlineW + 3.2.dp.toPx()
        drawCircle(ringColor, radius = ringOuter, center = head)
        drawCircle(Color(0xFF10141C), radius = ringOuter - 1.4.dp.toPx(), center = head)
    }
    // Pointe (ligne épaisse arrondie) + contour, puis tête circulaire.
    drawLine(outline, base, tip, strokeWidth = radius * 1.05f + outlineW * 2f, cap = StrokeCap.Round)
    drawLine(color, base, tip, strokeWidth = radius * 1.05f, cap = StrokeCap.Round)
    drawCircle(outline, radius = radius + outlineW, center = head)
    drawCircle(color, radius = radius, center = head)
    if (icon != null) {
        val iconHalf = radius * 0.78f
        val x0 = floor(head.x - iconHalf).toInt()
        val y0 = floor(head.y - iconHalf).toInt()
        val x1 = ceil(head.x + iconHalf).toInt()
        val y1 = ceil(head.y + iconHalf).toInt()
        drawImage(
            image = icon,
            dstOffset = IntOffset(x0, y0),
            dstSize = IntSize((x1 - x0).coerceAtLeast(2), (y1 - y0).coerceAtLeast(2)),
            filterQuality = FilterQuality.Low,
        )
    } else {
        drawCircle(Color.White, radius = radius * 0.32f, center = head)
    }
}

/** Marqueur d'entité : ombre portée + double anneau, visage en FilterQuality.Low, fade = alpha. */
internal fun DrawScope.drawEntityMarker(
    center: Offset,
    half: Float,
    icon: ImageBitmap?,
    fade: Float,
    ringArgb: Int?,
    highlight: Boolean,
    fallback: Color,
    filterQuality: FilterQuality = FilterQuality.Low,
) {
    val alpha = fade.coerceIn(0f, 1f)
    val outerPad = 1.8.dp.toPx()
    // Ombre portée décalée.
    drawCircle(
        Color(0x66000000).copy(alpha = 0.5f * alpha),
        radius = half + outerPad,
        center = Offset(center.x, center.y + 1.4.dp.toPx()),
    )
    // Disque sombre de soutien (anneau extérieur).
    drawCircle(
        Color(0xFF06080C).copy(alpha = 0.8f * alpha),
        radius = half + outerPad,
        center = center,
    )
    if (icon != null) {
        val x0 = floor(center.x - half).toInt()
        val y0 = floor(center.y - half).toInt()
        val x1 = ceil(center.x + half).toInt()
        val y1 = ceil(center.y + half).toInt()
        drawImage(
            image = icon,
            dstOffset = IntOffset(x0, y0),
            dstSize = IntSize((x1 - x0).coerceAtLeast(2), (y1 - y0).coerceAtLeast(2)),
            alpha = alpha,
            filterQuality = filterQuality,
        )
        val ring = if (ringArgb != null) Color(ringArgb) else Color.White.copy(alpha = 0.85f)
        val ringW = if (ringArgb != null) 2.dp.toPx() else 1.1.dp.toPx()
        // Double anneau : anneau coloré extérieur + fin liseré clair intérieur.
        drawCircle(ring.copy(alpha = alpha), radius = half + outerPad, center = center, style = Stroke(ringW))
        drawCircle(
            Color.White.copy(alpha = 0.35f * alpha),
            radius = half + 0.4.dp.toPx(),
            center = center,
            style = Stroke(0.8.dp.toPx()),
        )
    } else {
        val r = (half * 0.66f).coerceAtLeast(1.8f)
        drawCircle(fallback.copy(alpha = alpha), radius = r, center = center)
        drawCircle(Color.White.copy(alpha = 0.85f * alpha), radius = r, center = center, style = Stroke(1.2.dp.toPx()))
        drawCircle(
            Color.Black.copy(alpha = 0.4f * alpha),
            radius = r * 0.62f,
            center = center,
            style = Stroke(0.8.dp.toPx()),
        )
    }
    if (highlight) {
        drawCircle(
            Color.Yellow.copy(alpha = alpha),
            radius = half + 4.dp.toPx(),
            center = center,
            style = Stroke(2.dp.toPx()),
        )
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

/**
 * Texte HUD Minecraft (police bitmap ascii.png) dessiné sur le canvas natif :
 * contour noir + ombre + glyphes colorés, Paint et filtres mémoïsés (pas d'allocation par glyphe).
 */
internal class McPixelLabelPainter {
    private val paint = AndroidPaint().apply {
        isFilterBitmap = false
        isAntiAlias = false
        isDither = false
    }
    private val filters = HashMap<Int, PorterDuffColorFilter>()

    @Suppress("DEPRECATION")
    private fun filter(argb: Int): PorterDuffColorFilter =
        filters.getOrPut(argb) { PorterDuffColorFilter(argb, PorterDuff.Mode.SRC_IN) }

    fun draw(
        scope: DrawScope,
        text: String,
        centerX: Float,
        centerY: Float,
        glyphPx: Float,
        colorArgb: Int,
        outline: Boolean = true,
        shadow: Boolean = true,
    ) {
        if (text.isEmpty() || glyphPx <= 0f) return
        val clean = McAssets.sanitize(text)
        if (clean.isEmpty()) return
        val font = McAssets.fontBitmap()
        val canvas = scope.drawContext.canvas.nativeCanvas
        if (font == null) {
            val fallback = AndroidPaint().apply {
                isAntiAlias = false
                textAlign = AndroidPaint.Align.CENTER
                textSize = glyphPx * 8f
                color = colorArgb
            }
            canvas.drawText(clean, centerX, centerY + glyphPx * 3f, fallback)
            return
        }
        val startX = centerX - McFontMetrics.width(clean) * glyphPx / 2f
        val top = centerY - glyphPx * 4f

        fun pass(argb: Int, ox: Float, oy: Float) {
            paint.colorFilter = filter(argb)
            var cursor = startX + ox
            for (ch in clean) {
                val c = ch.code
                val adv = McFontMetrics.advance(c)
                if (c in 33..126) {
                    val col = c % 16
                    val row = c / 16
                    val src = Rect(col * 8, row * 8, col * 8 + 8, row * 8 + 8)
                    val dst = RectF(cursor, top + oy, cursor + 8f * glyphPx, top + oy + 8f * glyphPx)
                    canvas.drawBitmap(font, src, dst, paint)
                }
                cursor += adv * glyphPx
            }
        }

        if (outline) {
            val o = glyphPx * 0.5f
            pass(0xFF000000.toInt(), -o, 0f)
            pass(0xFF000000.toInt(), o, 0f)
            pass(0xFF000000.toInt(), 0f, -o)
            pass(0xFF000000.toInt(), 0f, o)
        }
        if (shadow) pass(0xA0000000.toInt(), glyphPx * 0.5f, glyphPx * 0.5f)
        pass(colorArgb, 0f, 0f)
    }
}
