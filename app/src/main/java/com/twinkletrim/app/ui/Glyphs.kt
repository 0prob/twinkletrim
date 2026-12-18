package com.twinkletrim.app.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.twinkletrim.app.render.Ambience
import kotlin.math.cos
import kotlin.math.sin

/** Minimal line glyphs drawn in code (no icon font dependency). */
enum class Glyph { BACK, SEARCH, PIN, GEAR, SHARE, BAG, CUBE, PHOTO, CAMERA_ADD, CLOSE, MOON, DUSK, SUN, GO, MAP, LOCATE, TREE, PUMPKIN, FIREWORK }

@Composable
fun GlyphIcon(g: Glyph, modifier: Modifier = Modifier, tint: Color = Color.White, size: Dp = 22.dp) {
    Canvas(modifier.size(size).graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)) {
        val s = this.size.minDimension; val c = center
        val st = Stroke(width = s * 0.085f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun p(x: Float, y: Float) = Offset(x * s, y * s)
        when (g) {
            Glyph.BACK -> drawPath(Path().apply { moveTo(.62f * s, .2f * s); lineTo(.32f * s, .5f * s); lineTo(.62f * s, .8f * s) }, tint, style = st)
            Glyph.GO -> drawPath(Path().apply { moveTo(.38f * s, .2f * s); lineTo(.68f * s, .5f * s); lineTo(.38f * s, .8f * s) }, tint, style = st)
            Glyph.CLOSE -> { drawLine(tint, p(.25f, .25f), p(.75f, .75f), st.width, StrokeCap.Round); drawLine(tint, p(.75f, .25f), p(.25f, .75f), st.width, StrokeCap.Round) }
            Glyph.SEARCH -> { drawCircle(tint, s * .26f, p(.44f, .44f), style = st); drawLine(tint, p(.63f, .63f), p(.84f, .84f), st.width, StrokeCap.Round) }
            Glyph.PIN -> {
                drawPath(Path().apply {
                    moveTo(.5f * s, .9f * s); cubicTo(.22f * s, .58f * s, .2f * s, .42f * s, .2f * s, .38f * s)
                    cubicTo(.2f * s, .2f * s, .34f * s, .08f * s, .5f * s, .08f * s); cubicTo(.66f * s, .08f * s, .8f * s, .2f * s, .8f * s, .38f * s)
                    cubicTo(.8f * s, .42f * s, .78f * s, .58f * s, .5f * s, .9f * s); close()
                }, tint, style = st)
                drawCircle(tint, s * .09f, p(.5f, .38f))
            }
            Glyph.GEAR -> {
                for (k in 0 until 8) { val a = k * Math.PI.toFloat() / 4; drawLine(tint, c + Offset(cos(a), sin(a)) * (s * .28f), c + Offset(cos(a), sin(a)) * (s * .44f), st.width * 1.3f, StrokeCap.Round) }
                drawCircle(tint, s * .28f, c, style = st); drawCircle(tint, s * .1f, c)
            }
            Glyph.SHARE -> {
                drawPath(Path().apply { moveTo(.3f * s, .45f * s); lineTo(.3f * s, .85f * s); lineTo(.7f * s, .85f * s); lineTo(.7f * s, .45f * s) }, tint, style = st)
                drawLine(tint, p(.5f, .12f), p(.5f, .6f), st.width, StrokeCap.Round)
                drawPath(Path().apply { moveTo(.36f * s, .26f * s); lineTo(.5f * s, .12f * s); lineTo(.64f * s, .26f * s) }, tint, style = st)
            }
            Glyph.BAG -> {
                drawPath(Path().apply { moveTo(.18f * s, .34f * s); lineTo(.82f * s, .34f * s); lineTo(.76f * s, .88f * s); lineTo(.24f * s, .88f * s); close() }, tint, style = st)
                drawPath(Path().apply { moveTo(.36f * s, .44f * s); lineTo(.36f * s, .26f * s); cubicTo(.36f * s, .1f * s, .64f * s, .1f * s, .64f * s, .26f * s); lineTo(.64f * s, .44f * s) }, tint, style = st)
            }
            Glyph.CUBE -> {
                val top = Path().apply { moveTo(.5f * s, .12f * s); lineTo(.86f * s, .3f * s); lineTo(.5f * s, .48f * s); lineTo(.14f * s, .3f * s); close() }
                drawPath(top, tint, style = st)
                drawLine(tint, p(.14f, .3f), p(.14f, .7f), st.width, StrokeCap.Round); drawLine(tint, p(.86f, .3f), p(.86f, .7f), st.width, StrokeCap.Round)
                drawLine(tint, p(.5f, .48f), p(.5f, .88f), st.width, StrokeCap.Round)
                drawPath(Path().apply { moveTo(.14f * s, .7f * s); lineTo(.5f * s, .88f * s); lineTo(.86f * s, .7f * s) }, tint, style = st)
            }
            Glyph.PHOTO, Glyph.CAMERA_ADD -> {
                drawRoundRect(tint, p(.1f, .28f), Size(.8f * s, .58f * s), androidx.compose.ui.geometry.CornerRadius(s * .1f), style = st)
                drawLine(tint, p(.34f, .28f), p(.4f, .16f), st.width, StrokeCap.Round); drawLine(tint, p(.4f, .16f), p(.6f, .16f), st.width, StrokeCap.Round); drawLine(tint, p(.6f, .16f), p(.66f, .28f), st.width, StrokeCap.Round)
                drawCircle(tint, s * .15f, p(.5f, .57f), style = st)
                if (g == Glyph.CAMERA_ADD) { drawCircle(Color(0xFFFFC46B), s * .14f, p(.84f, .2f)); drawLine(Color.Black, p(.84f, .14f), p(.84f, .26f), s * .05f); drawLine(Color.Black, p(.78f, .2f), p(.9f, .2f), s * .05f) }
            }
            Glyph.MOON -> {
                drawCircle(tint, s * .34f, c)
                drawCircle(Color.Black, s * .3f, c + Offset(s * .17f, -s * .12f), blendMode = BlendMode.DstOut)
            }
            Glyph.SUN -> {
                drawCircle(tint, s * .18f, c)
                for (k in 0 until 8) { val a = k * Math.PI.toFloat() / 4; drawLine(tint, c + Offset(cos(a), sin(a)) * (s * .3f), c + Offset(cos(a), sin(a)) * (s * .44f), st.width, StrokeCap.Round) }
            }
            Glyph.MAP -> { // folded map
                drawPath(Path().apply { moveTo(.12f * s, .24f * s); lineTo(.38f * s, .14f * s); lineTo(.62f * s, .26f * s); lineTo(.88f * s, .16f * s)
                    lineTo(.88f * s, .76f * s); lineTo(.62f * s, .86f * s); lineTo(.38f * s, .74f * s); lineTo(.12f * s, .84f * s); close() }, tint, style = st)
                drawLine(tint, p(.38f, .14f), p(.38f, .74f), st.width * .8f, StrokeCap.Round); drawLine(tint, p(.62f, .26f), p(.62f, .86f), st.width * .8f, StrokeCap.Round)
            }
            Glyph.LOCATE -> { // crosshair
                drawCircle(tint, s * .26f, c, style = st); drawCircle(tint, s * .08f, c)
                listOf(Offset(0f, -1f), Offset(0f, 1f), Offset(-1f, 0f), Offset(1f, 0f)).forEach { d -> drawLine(tint, c + d * (s * .3f), c + d * (s * .44f), st.width, StrokeCap.Round) }
            }
            Glyph.TREE -> { // stacked pine with a star
                drawPath(Path().apply { moveTo(.5f * s, .16f * s); lineTo(.74f * s, .5f * s); lineTo(.62f * s, .5f * s); lineTo(.82f * s, .78f * s)
                    lineTo(.18f * s, .78f * s); lineTo(.38f * s, .5f * s); lineTo(.26f * s, .5f * s); close() }, tint, style = st)
                drawLine(tint, p(.5f, .78f), p(.5f, .9f), st.width, StrokeCap.Round)
                drawCircle(Color(0xFFFFC46B), s * .07f, p(.5f, .12f))
            }
            Glyph.PUMPKIN -> {
                drawOval(tint, p(.14f, .3f), Size(.42f * s, .56f * s), style = st); drawOval(tint, p(.44f, .3f), Size(.42f * s, .56f * s), style = st)
                drawLine(tint, p(.5f, .3f), p(.56f, .14f), st.width, StrokeCap.Round)
            }
            Glyph.FIREWORK -> {
                for (k in 0 until 8) { val a = k * Math.PI.toFloat() / 4; drawLine(tint, c + Offset(cos(a), sin(a)) * (s * .14f), c + Offset(cos(a), sin(a)) * (s * .4f), st.width, StrokeCap.Round) }
                drawCircle(Color(0xFFFFC46B), s * .07f, c)
            }
            Glyph.DUSK -> {
                drawArc(tint, 180f, 180f, true, p(.24f, .36f), Size(.52f * s, .52f * s))
                drawLine(tint, p(.1f, .64f), p(.9f, .64f), st.width, StrokeCap.Round)
                drawLine(tint, p(.26f, .8f), p(.74f, .8f), st.width, StrokeCap.Round)
            }
        }
    }
}

fun com.twinkletrim.app.data.HolidaySpec.glyph() = runCatching { Glyph.valueOf(glyph) }.getOrDefault(Glyph.TREE)

fun Ambience.glyph() = when (this) { Ambience.NIGHT -> Glyph.MOON; Ambience.DUSK -> Glyph.DUSK; Ambience.DAY -> Glyph.SUN }

/** Frosted circular icon button with tactile press spring and subtle glass sheen. */
@Composable
fun GlassButton(g: Glyph, onClick: () -> Unit, modifier: Modifier = Modifier, size: Dp = 44.dp, accent: Boolean = false, accentColor: Color = StarGold) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.90f else 1f, spring(stiffness = Spring.StiffnessMedium), label = "btnScale")
    val haptic = LocalHapticFeedback.current
    val bg = if (accent) Brush.verticalGradient(listOf(accentColor.copy(alpha = 0.96f), accentColor))
    else Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.16f), Brand.Indigo.copy(alpha = 0.62f)))
    val borderBrush = if (accent) Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.35f), Color.Transparent))
    else Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.28f), Color.White.copy(alpha = 0.06f)))

    Box(
        modifier.size(size)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .background(bg)
            .border(1.dp, borderBrush, CircleShape)
            .clickable(interactionSource = interaction, indication = null) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) { GlyphIcon(g, tint = if (accent) Brand.Night else Brand.Snow, size = size * 0.48f) }
}
