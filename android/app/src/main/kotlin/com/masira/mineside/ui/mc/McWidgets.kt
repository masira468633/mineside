package com.masira.mineside.ui.mc

import android.graphics.Bitmap
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke as DrawStroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

object McColors {
    val Background = Color(0xFF0C0D10)
    val Panel = Color(0xFF1B1B1B)
    val Text = Color(0xFFE6E6E6)
    val TextDim = Color(0xFFA0A0A0)
    val Gold = Color(0xFFFFAA00)
    val Yellow = Color(0xFFFFFF55)
    val Green = Color(0xFF55FF55)
    val Red = Color(0xFFFF5555)
    val Aqua = Color(0xFF55FFFF)
    val Blue = Color(0xFF5555FF)
    val Purple = Color(0xFFAA00AA)
    val InputBg = Color(0xFF000000)
    val BorderLight = Color(0xFFA0A0A0)
    val BorderDark = Color(0xFF555555)
}

/** Panneau sombre à bord biseauté façon interface Minecraft. */
@Composable
fun McPanel(
    modifier: Modifier = Modifier,
    title: String? = null,
    titleRight: (@Composable () -> Unit)? = null,
    padding: Dp = 8.dp,
    titlePx: Float = 1.35f,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .drawBehind {
                drawRect(McColors.Panel, alpha = 0.95f)
                val b = 2.dp.toPx()
                drawRect(
                    color = Color.Black,
                    topLeft = Offset(b / 2f, b / 2f),
                    size = Size(size.width - b, size.height - b),
                    style = DrawStroke(b),
                )
                val light = Color(0xFF4F4F4F)
                val dark = Color(0xFF080808)
                val sw = 1.dp.toPx()
                val i = b
                drawLine(light, Offset(i, i), Offset(size.width - i, i), sw)
                drawLine(light, Offset(i, i), Offset(i, size.height - i), sw)
                drawLine(dark, Offset(i, size.height - i), Offset(size.width - i, size.height - i), sw)
                drawLine(dark, Offset(size.width - i, i), Offset(size.width - i, size.height - i), sw)
            }
            .padding(padding),
    ) {
        if (title != null) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                McText(title, px = titlePx, color = McColors.Gold)
                if (titleRight != null) {
                    Spacer(Modifier.weight(1f))
                    titleRight()
                }
            }
            Spacer(Modifier.height(4.dp))
        }
        content()
    }
}

/** Emplacement d'objet Minecraft (texture slot.png étirée ×2 sans interpolation). */
@Composable
fun McSlot(
    size: Dp = 34.dp,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit = {},
) {
    val slot = remember { McAssets.gui("slot") }
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        if (slot != null) {
            Image(
                bitmap = slot.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.matchParentSize(),
                contentScale = ContentScale.FillBounds,
                filterQuality = FilterQuality.None,
            )
        } else {
            Box(Modifier.matchParentSize().background(Color(0xFF8B8B8B)))
        }
        content()
    }
}

/** Icône d'objet/bloc Minecraft (pixels nets). */
@Composable
fun ItemIcon(itemId: String, size: Dp = 28.dp, modifier: Modifier = Modifier) {
    val bmp = remember(itemId) { McAssets.itemIcon(itemId) }
    if (bmp != null) {
        Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = null,
            modifier = modifier.size(size),
            contentScale = ContentScale.Fit,
            filterQuality = FilterQuality.None,
        )
    } else {
        Box(modifier.size(size), contentAlignment = Alignment.Center) {
            McText("?", px = 1.6f, color = McColors.TextDim)
        }
    }
}

/** Barre de durabilité style Minecraft (noir + vert/jaune/rouge selon l'usure). */
@Composable
fun DurabilityBar(
    fraction: Float,
    modifier: Modifier = Modifier,
    height: Dp = 5.dp,
) {
    Canvas(modifier.height(height)) {
        val f = fraction.coerceIn(0f, 1f)
        drawRect(Color.Black)
        val pad = 1f
        val w = (size.width - pad * 2f) * f
        val h = (size.height - pad * 2f).coerceAtLeast(1f)
        if (w > 0f) {
            drawRect(
                color = Color.hsv(f * 120f, 0.95f, 1f),
                topLeft = Offset(pad, pad),
                size = Size(w, h),
            )
        }
    }
}

/** Bouton style Minecraft (texture button.png en nine-patch + état appuyé). */
@Composable
fun McButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    fontPx: Float = 1.35f,
    height: Dp = 24.dp,
    active: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val key = when {
        !enabled -> "button_disabled"
        pressed || active -> "button_highlighted"
        else -> "button"
    }
    val bmp = remember(key) { McAssets.gui(key) }
    val width = maxOf(mcTextWidthDp(text, fontPx) + 16f, 40f).dp
    Box(
        modifier = modifier
            .height(height)
            .width(width)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.matchParentSize()) {
            val b = bmp
            if (b != null) {
                drawNinePatch(b, srcPatch = 2, dstCorner = 4.dp.toPx())
            } else {
                drawRect(Color(0xFF6F6F6F))
            }
        }
        McText(
            text = text,
            px = fontPx,
            color = when {
                !enabled -> Color(0xFFA0A0A0)
                active -> McColors.Yellow
                else -> Color.White
            },
            shadow = enabled,
        )
    }
}

private fun DrawScope.drawNinePatch(bmp: Bitmap, srcPatch: Int, dstCorner: Float) {
    val c = minOf(dstCorner, size.width / 3f, size.height / 3f)
    if (c <= 0f) return
    val sw = bmp.width.toFloat()
    val sh = bmp.height.toFloat()
    val sx = floatArrayOf(0f, srcPatch.toFloat(), sw - srcPatch, sw)
    val sy = floatArrayOf(0f, srcPatch.toFloat(), sh - srcPatch, sh)
    val dx = floatArrayOf(0f, c, size.width - c, size.width)
    val dy = floatArrayOf(0f, c, size.height - c, size.height)
    val paint = android.graphics.Paint().apply {
        isFilterBitmap = false
        isAntiAlias = false
    }
    val canvas = drawContext.canvas.nativeCanvas
    val src = android.graphics.Rect()
    for (i in 0..2) {
        for (j in 0..2) {
            src.set(
                sx[i].roundToInt(), sy[j].roundToInt(),
                sx[i + 1].roundToInt(), sy[j + 1].roundToInt(),
            )
            val dst = RectF(dx[i], dy[j], dx[i + 1], dy[j + 1])
            canvas.drawBitmap(bmp, src, dst, paint)
        }
    }
}
