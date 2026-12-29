package com.tellora.windows.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.skiaPaint
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The glass look, like Liquid Glass in the Mac app and the frosted cards on
 * the phone: see-through cards with a bright top edge, over soft colour
 * glows that fill the whole window. Compose can't blur what's behind a card,
 * so the glass is a translucent fill, as on the phone; the glows give it
 * something to show.
 */
@Immutable
class Glass(
    val dark: Boolean,
    /** Under the glows. */
    val base: Color,
    val glowTopLeft: Color,
    val glowBottomRight: Color,
    fillTop: Color,
    fillBottom: Color,
    edgeTop: Color,
    edgeBottom: Color,
    /** The sidebar: a thinner sheet of glass. */
    val sidebar: Color,
    /** The selected sidebar item. */
    val selected: Color,
    /** Buttons and chips. */
    val button: Color,
    /** Small fills inside a card: icon tiles, capsules. */
    val inset: Color,
    /** Dividers and a disabled button's edge. */
    val line: Color,
    /** Buttons' edge, when the cards' edge would vanish on a white card (light mode). */
    buttonEdge: Brush? = null,
) {
    val fill: Brush = Brush.verticalGradient(listOf(fillTop, fillBottom))
    val edge: Brush = Brush.verticalGradient(listOf(edgeTop, edgeBottom))
    val buttonEdge: Brush = buttonEdge ?: edge

    /** A coloured edge, for tinted glass such as warnings. */
    fun edge(tint: Color): Brush = Brush.verticalGradient(listOf(tint.copy(alpha = 0.5f), tint.copy(alpha = 0.15f)))
}

/**
 * The window's background: [Glass.base] and two soft glows (indigo at the
 * top left, purple at the bottom right). It fills the whole window, so no
 * page shows a box behind it, and has a layer of its own, so it's drawn
 * once rather than again with every change on screen.
 */
@Composable
fun GlassBackdrop(modifier: Modifier = Modifier) {
    val glass = LocalGlass.current
    Spacer(modifier.fillMaxSize().graphicsLayer().glassBackdrop(glass))
}

private fun Modifier.glassBackdrop(glass: Glass): Modifier = drawBehind {
    drawRect(glass.base)
    val reach = size.maxDimension
    drawDithered(glow(glass.glowTopLeft, Offset.Zero, reach * 0.9f))
    drawDithered(glow(glass.glowBottomRight, Offset(size.width, size.height), reach))
}

/** Fills the area with [brush], dithered: such faint gradients otherwise show rings on 8-bit screens. */
private fun DrawScope.drawDithered(brush: Brush) {
    val paint = Paint()
    brush.applyTo(size, paint, 1f)
    paint.skiaPaint.isDither = true
    drawIntoCanvas { it.drawRect(0f, 0f, size.width, size.height, paint) }
}

private fun glow(color: Color, center: Offset, radius: Float) = Brush.radialGradient(
    // Fades to the same colour, not to transparent black, so the edge isn't muddy.
    0f to color, 0.45f to color.copy(alpha = color.alpha * 0.45f), 1f to color.copy(alpha = 0f),
    center = center,
    radius = radius,
)

/** The phone's accent and glow colours, so all three apps share them. */
private val Indigo = Color(0xFF7C8BFF)
private val Purple = Color(0xFFB57CFF)

val DarkGlass = Glass(
    dark = true,
    base = Color(0xFF121318),
    glowTopLeft = Indigo.copy(alpha = 0.20f),
    glowBottomRight = Purple.copy(alpha = 0.13f),
    // The phone's glass card.
    fillTop = Color.White.copy(alpha = 0.09f),
    fillBottom = Color.White.copy(alpha = 0.035f),
    edgeTop = Color.White.copy(alpha = 0.22f),
    edgeBottom = Color.White.copy(alpha = 0.05f),
    sidebar = Color.White.copy(alpha = 0.025f),
    selected = Color.White.copy(alpha = 0.11f),
    button = Color.White.copy(alpha = 0.06f),
    inset = Color.White.copy(alpha = 0.07f),
    line = Color.White.copy(alpha = 0.09f),
)

val LightGlass = Glass(
    dark = false,
    base = Color(0xFFEFF0F5),
    glowTopLeft = Indigo.copy(alpha = 0.20f),
    glowBottomRight = Purple.copy(alpha = 0.14f),
    fillTop = Color.White.copy(alpha = 0.80f),
    fillBottom = Color.White.copy(alpha = 0.55f),
    edgeTop = Color.White,
    edgeBottom = Color.Black.copy(alpha = 0.08f),
    sidebar = Color.White.copy(alpha = 0.35f),
    selected = Color.White.copy(alpha = 0.90f),
    button = Color.White.copy(alpha = 0.65f),
    inset = Color.Black.copy(alpha = 0.045f),
    line = Color.Black.copy(alpha = 0.08f),
    // Like Windows 11's own buttons: a faint outline, a little darker at the bottom.
    buttonEdge = Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.07f), Color.Black.copy(alpha = 0.16f))),
)

/** The current glass. Dark by default, for the call panel's own dark window. */
val LocalGlass = staticCompositionLocalOf { DarkGlass }

/**
 * A glass card. [tint] colours it (warnings); [highlighted] adds an accent
 * wash, for hover, like the Mac's glassCard. With [onClick] the whole card
 * is a button, and its ripple keeps to the rounded corners.
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 14.dp,
    tint: Color? = null,
    highlighted: Boolean = false,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val glass = LocalGlass.current
    val accent = MaterialTheme.colorScheme.primary
    val wash by animateColorAsState(
        when {
            highlighted -> (tint ?: accent).copy(alpha = if (tint != null) 0.16f else 0.10f)
            tint != null -> tint.copy(alpha = 0.10f)
            else -> accent.copy(alpha = 0f)
        },
        tween(150),
    )
    val shape = RoundedCornerShape(cornerRadius)
    Box(
        modifier
            .clip(shape)
            .background(glass.fill, shape)
            .background(wash, shape)
            .border(1.dp, if (tint != null) glass.edge(tint) else glass.edge, shape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        propagateMinConstraints = true,
    ) {
        content()
    }
}

/** A secondary action: a glass capsule, like the Mac's glass button style. */
@Composable
fun GlassButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentColor: Color = Color.Unspecified,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit,
) {
    val glass = LocalGlass.current
    OutlinedButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = glass.button,
            contentColor = contentColor,
            disabledContainerColor = glass.button.copy(alpha = glass.button.alpha / 2),
        ),
        border = BorderStroke(1.dp, if (enabled) glass.buttonEdge else SolidColor(glass.line)),
        contentPadding = contentPadding,
        content = content,
    )
}

/**
 * The main action: filled with the accent colour (or [colors], e.g. red to
 * remove), with a glass rim, like the Mac's prominent glass style.
 */
@Composable
fun GlassProminentButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.buttonColors(),
    content: @Composable RowScope.() -> Unit,
) {
    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        colors = colors,
        border = if (enabled) BorderStroke(1.dp, ProminentRim) else null,
        content = content,
    )
}

private val ProminentRim = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.45f), Color.White.copy(alpha = 0f)))
