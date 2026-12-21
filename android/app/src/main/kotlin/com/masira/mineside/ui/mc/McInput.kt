package com.masira.mineside.ui.mc

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * Champ de saisie style Minecraft : fond noir, bordure claire, texte en police bitmap et curseur
 * clignotant dessiné à droite du texte (le BasicTextField sous-jacent reste transparent pour l'IME).
 */
@Composable
fun McTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    enabled: Boolean = true,
    px: Float = 1.5f,
    center: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    capitalization: KeyboardCapitalization = KeyboardCapitalization.None,
    onDone: (() -> Unit)? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val keyboard = LocalSoftwareKeyboardController.current
    val fieldHeight = maxOf(30f, 9f * px + 12f).dp
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        enabled = enabled,
        singleLine = true,
        textStyle = TextStyle(color = Color.Transparent, fontSize = 1.sp),
        cursorBrush = SolidColor(Color.Transparent),
        interactionSource = interaction,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType, capitalization = capitalization),
        keyboardActions = KeyboardActions(onDone = {
            keyboard?.hide()
            onDone?.invoke()
        }),
        modifier = modifier.height(fieldHeight),
        decorationBox = { innerTextField ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(McColors.InputBg)
                    .border(1.dp, if (enabled) McColors.BorderLight else McColors.BorderDark)
                    .padding(horizontal = 7.dp),
                contentAlignment = if (center) Alignment.Center else Alignment.CenterStart,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val cursor = @Composable {
                        Box(
                            Modifier
                                .width(2.dp)
                                .height((8.5f * px).dp)
                                .background(if (enabled) McColors.Text else McColors.TextDim),
                        )
                    }
                    if (value.isEmpty()) {
                        if (focused) {
                            cursor()
                            if (placeholder.isNotEmpty()) Spacer(Modifier.width(2.dp))
                        }
                        if (placeholder.isNotEmpty()) {
                            McText(placeholder, px = px, color = McColors.TextDim, shadow = false)
                        }
                    } else {
                        McText(value, px = px, color = if (enabled) McColors.Text else McColors.TextDim)
                        if (focused) {
                            Spacer(Modifier.width(1.dp))
                            cursor()
                        }
                    }
                }
                // Saisie réelle (transparente) : capte clavier, sélection et focus via le conteneur.
                Box(Modifier.matchParentSize()) {
                    innerTextField()
                }
            }
        },
    )
}

/** Boîte de dialogue centrée style Minecraft (panneau + fond assombri). */
@Composable
fun McDialog(
    onDismiss: () -> Unit,
    title: String? = null,
    width: Dp = 380.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0x99000000)),
            contentAlignment = Alignment.Center,
        ) {
            McPanel(
                title = title,
                modifier = Modifier
                    .widthIn(max = width)
                    .fillMaxWidth(0.92f)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    ),
                padding = 10.dp,
                titlePx = 1.55f,
            ) {
                content()
            }
        }
    }
}

/** Bandeau d'information ou d'erreur style Minecraft. */
@Composable
fun McBanner(
    text: String,
    error: Boolean,
    modifier: Modifier = Modifier,
    onDismiss: (() -> Unit)? = null,
) {
    McPanel(modifier = modifier.fillMaxWidth(), padding = 8.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            McText(
                text = text,
                px = 1.3f,
                color = if (error) McColors.Red else McColors.Green,
                modifier = Modifier.weight(1f),
            )
            if (onDismiss != null) {
                Spacer(Modifier.width(8.dp))
                McButton("OK", onDismiss, height = 22.dp, fontPx = 1.1f)
            }
        }
    }
}

/** Étiquette compacte style info-bulle Minecraft. */
@Composable
fun McChip(text: String, color: Color = McColors.Text, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .background(Color(0xCC000000))
            .border(1.dp, Color(0xFF3F3F3F))
            .padding(horizontal = 5.dp, vertical = 3.dp),
    ) {
        McText(text, px = 1.0f, color = color)
    }
}

/** Ligne libellé (jaune) + valeur, style fiche Minecraft. */
@Composable
fun McInfoRow(label: String, value: String, valueColor: Color = McColors.Text, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        McText(label, px = 1.1f, color = McColors.Yellow)
        Spacer(Modifier.width(8.dp))
        McText(value, px = 1.2f, color = valueColor, modifier = Modifier.weight(1f))
    }
}

/** Barre de progression indéterminée style Minecraft (segment vert animé sur fond noir). */
@Composable
fun McIndeterminateBar(modifier: Modifier = Modifier, height: Dp = 8.dp) {
    val transition = rememberInfiniteTransition(label = "mcbar")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 900, easing = LinearEasing)),
        label = "phase",
    )
    Canvas(modifier.height(height)) {
        drawRect(Color.Black)
        val pad = 1.dp.toPx()
        val seg = size.width * 0.35f
        val x = (size.width - seg) * phase
        drawRect(
            color = McColors.Green,
            topLeft = Offset(x.coerceIn(pad, (size.width - seg - pad).coerceAtLeast(pad)), pad),
            size = Size((seg - pad).coerceAtLeast(1f), (size.height - pad * 2f).coerceAtLeast(1f)),
        )
    }
}
