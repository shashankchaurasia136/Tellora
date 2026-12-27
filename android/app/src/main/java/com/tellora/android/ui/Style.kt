package com.tellora.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Tellora's small dark palette, matching the Mac app. */
object NB {
    val Background = Color(0xFF0F1013)
    val Card = Color(0xFF1A1C21)
    val Divider = Color(0xFF2A2D33)
    val Text = Color(0xFFF2F3F5)
    val Muted = Color(0xFF9A9DA7)
    val Accent = Color(0xFF7C8BFF)
    val Good = Color(0xFF5BD68A)
    val Warn = Color(0xFFF5A524)
    val Bad = Color(0xFFFF6B6B)
    val GlassTop = Color.White.copy(alpha = 0.09f)
    val GlassBottom = Color.White.copy(alpha = 0.035f)
    val GlassEdge = Color.White.copy(alpha = 0.22f)
}

/** A frosted-glass card: a see-through fill with a bright top edge, like the Mac app's Liquid Glass. */
@Composable
fun Card(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Brush.verticalGradient(listOf(NB.GlassTop, NB.GlassBottom)), shape)
            .border(1.dp, Brush.verticalGradient(listOf(NB.GlassEdge, Color.Transparent)), shape)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content
    )
}

/** Soft colour glows behind every screen, so the glass cards have something to show. */
@Composable
fun GlassBackdrop(content: @Composable () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .background(NB.Background)
            .background(Brush.radialGradient(listOf(NB.Accent.copy(alpha = 0.22f), Color.Transparent), radius = 1100f,
                center = androidx.compose.ui.geometry.Offset(0f, 0f)))
            .background(Brush.radialGradient(listOf(Color(0xFFB57CFF).copy(alpha = 0.14f), Color.Transparent), radius = 1300f,
                center = androidx.compose.ui.geometry.Offset(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY)))
    ) { content() }
}

@Composable
fun SectionTitle(text: String) {
    Text(
        text.uppercase(),
        color = NB.Muted,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.8.sp,
        modifier = Modifier.padding(start = 4.dp, top = 8.dp)
    )
}

@Composable
fun StatusDot(color: Color) {
    Box(Modifier.size(9.dp).background(color, CircleShape))
}
