package com.masira.mineside.ui.mc

import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp

/** Métriques de la police bitmap Minecraft (ascii.png : grille 16x16 de glyphes 8x8). */
object McFontMetrics {
    private val advances = IntArray(128)

    init {
        val bmp = McAssets.fontBitmap()
        for (c in 32..126) {
            if (bmp == null) {
                advances[c] = if (c == 32) 4 else 6
                continue
            }
            if (c == 32) {
                advances[c] = 4
                continue
            }
            val col = c % 16
            val row = c / 16
            var maxX = -1
            for (x in 0 until 8) {
                for (y in 0 until 8) {
                    if (android.graphics.Color.alpha(bmp.getPixel(col * 8 + x, row * 8 + y)) > 8) {
                        maxX = x
                    }
                }
            }
            advances[c] = (maxX + 2).coerceIn(2, 9)
        }
    }

    fun advance(c: Int): Int = when {
        c in 32..126 -> advances[c]
        else -> advances['?'.code]
    }

    fun width(text: String): Int {
        var total = 0
        for (ch in text) total += advance(ch.code)
        return total
    }
}

fun mcTextWidthDp(text: String, px: Float): Float =
    McFontMetrics.width(McAssets.sanitize(text)) * px

/**
 * Texte style Minecraft : police bitmap pixélisée (ascii.png) avec ombre portée.
 * px = taille en dp d'un "pixel" de police (2f => glyphes hauts de 16 dp).
 */
@Composable
fun McText(
    text: String,
    modifier: Modifier = Modifier,
    px: Float = 2f,
    color: Color = McColors.Text,
    shadow: Boolean = true,
    maxWidthDp: Float? = null,
) {
    val clean = remember(text) { McAssets.sanitize(text) }
    if (clean.isEmpty()) return
    val raw = McFontMetrics.width(clean).coerceAtLeast(1)
    val scale = if (maxWidthDp != null && raw * px > maxWidthDp) {
        (maxWidthDp / raw).coerceAtLeast(0.4f)
    } else {
        px
    }
    val widthDp = (raw + 1) * scale
    val heightDp = 9f * scale
    Canvas(modifier.size(widthDp.dp, heightDp.dp)) {
        val font = McAssets.fontBitmap() ?: return@Canvas
        // S'adapte si les contraintes du parent sont plus serrées que prévu.
        val s = minOf(scale.dp.toPx(), size.width / (raw + 1f), size.height / 9f)
        val paint = Paint().apply {
            isFilterBitmap = false
            isAntiAlias = false
            isDither = false
        }
        val canvas = drawContext.canvas.nativeCanvas
        fun pass(argb: Int, ox: Float, oy: Float) {
            paint.colorFilter = PorterDuffColorFilter(argb, PorterDuff.Mode.SRC_IN)
            var cursor = 0f
            for (ch in clean) {
                val c = ch.code
                val adv = McFontMetrics.advance(c)
                if (c in 33..126) {
                    val col = c % 16
                    val row = c / 16
                    val src = Rect(col * 8, row * 8, col * 8 + 8, row * 8 + 8)
                    val dst = RectF(cursor + ox, oy, cursor + ox + 8f * s, oy + 8f * s)
                    canvas.drawBitmap(font, src, dst, paint)
                }
                cursor += adv * s
            }
        }
        if (shadow) pass(android.graphics.Color.argb(160, 0, 0, 0), s, s)
        pass(color.toArgb(), 0f, 0f)
    }
}
