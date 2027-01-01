package com.dhananjaytech.messages.design.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.motion.Curves
import com.dhananjaytech.messages.design.motion.Springs
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.mixInto
import com.dhananjaytech.messages.design.theme.readableOn
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlinx.coroutines.launch

/** A SIM: round corners, and the end corner at the top cut off. */
private val SimShape = GenericShape { size, direction ->
    val r = size.height * 0.13f
    val cut = size.height * 0.24f
    val w = size.width
    val h = size.height
    fun x(at: Float) = if (direction == LayoutDirection.Rtl) w - at else at
    moveTo(x(r), 0f)
    lineTo(x(w - cut), 0f)
    lineTo(x(w), cut)
    lineTo(x(w), h - r)
    quadraticTo(x(w), h, x(w - r), h)
    lineTo(x(r), h)
    quadraticTo(x(0f), h, x(0f), h - r)
    lineTo(x(0f), r)
    quadraticTo(x(0f), 0f, x(r), 0f)
    close()
}

/**
 * One SIM as a big card in its own colour, for Look, Dual SIM and the first start. When it is chosen the card turns once
 * and its chip catches the light; [name] and [slot] stand still over it and can always be read. A new [color] only
 * fades. Playful jumps and rocks a little after the turn, Calm turns only the gold chip.
 */
@Composable
fun SimCard(name: String, slot: String, color: Color, selected: Boolean, onSelect: () -> Unit, modifier: Modifier = Modifier, height: Dp = 128.dp, editable: Boolean = false) {
    val motion = AppTheme.motion
    val haptics = AppTheme.haptics
    val fill = androidx.compose.animation.animateColorAsState(color, motion.fade(180), label = "sim")
    val lift = animateFloatAsState(if (selected) 1f else 0f, motion.spring(Springs.Press), label = "simLift")
    // Time since the choice, 0 to 1 of SpinTime. Angles come from it, so no frame is lost between two parts of the turn.
    val spin = remember { Animatable(1f) }
    val time = if (motion.playful) 460 else if (motion.lively) 160 else 190
    val angle = { if (motion.lively) cardAngle(spin.value * time, motion.playful) else 0f }
    val chipAngle = { if (motion.lively) 0f else chipAngle(spin.value * time) }
    val shine = remember { Animatable(1f) }
    var was by remember { mutableStateOf(selected) }
    LaunchedEffect(selected) {
        if (was == selected) return@LaunchedEffect
        was = selected
        if (!motion.full) {
            spin.snapTo(1f)
            shine.snapTo(1f)
            return@LaunchedEffect
        }
        // A card that still turns goes on to the end of its turn, whatever is chosen meanwhile.
        val starts = selected && spin.value >= 1f
        if (motion.lively) launch {
            if (starts) shine.snapTo(0f)
            shine.animateTo(1f, motion.tween(((1f - shine.value) * if (motion.playful) 620 else 420).toInt(), delay = if (starts) CardOut else 0, easing = LinearEasing))
        }
        if (starts) spin.snapTo(0f)
        spin.animateTo(1f, motion.tween(((1f - spin.value) * time).toInt(), easing = LinearEasing))
    }
    val ink = { readableOn(fill.value) }
    Box(
        modifier
            .height(height.withText(1.5f))
            .graphicsLayer {
                val s = 0.95f + 0.05f * lift.value
                scaleX = s
                scaleY = s
                alpha = 0.78f + 0.22f * lift.value
                if (motion.playful) translationY = -12.dp.toPx() * sin((spin.value * time / 280f).coerceAtMost(1f) * PI.toFloat())
            }
            .clip(SimShape)
            // The dark side of the card, under the words while the card turns.
            .drawBehind { if (motion.lively && spin.value < 1f) drawRect(fill.value.mixInto(Color(0xFF05050F), 0.82f)) }
            .tap(role = Role.RadioButton, haptic = false, ink = false) { if (!selected) haptics.tick(); onSelect() }
            .semantics(mergeDescendants = true) { this.selected = selected },
    ) {
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                rotationY = angle()
                // Eight times the card's width away, in the unit that the layer wants.
                cameraDistance = 8f * size.width / density
            }.drawWithCache {
                val outline = SimShape.createOutline(size, layoutDirection, this)
                val chip = Size(size.height * 0.25f, size.height * 0.19f)
                val at = Offset(if (layoutDirection == LayoutDirection.Rtl) size.width - 18.dp.toPx() - chip.width else 18.dp.toPx(), 16.dp.toPx())
                onDrawBehind {
                    val base = fill.value
                    drawPath(
                        (outline as androidx.compose.ui.graphics.Outline.Generic).path,
                        Brush.linearGradient(listOf(base.mixInto(Color.White, 0.90f), base.mixInto(Color(0xFF05050F), 0.82f)), Offset.Zero, Offset(size.width, size.height)),
                    )
                    val face = cos(chipAngle() * PI.toFloat() / 180f)
                    withTransform({ translate(at.x, at.y); scale(face, 1f, Offset(chip.width / 2, 0f)) }) { chip(chip, shine.value) }
                }
            },
        )
        Box(Modifier.matchParentSize()) {
            Column(Modifier.align(Alignment.BottomStart).padding(start = 18.dp, end = if (editable) 44.dp else 14.dp, bottom = 12.dp), Arrangement.spacedBy(2.dp)) {
                val style = AppTheme.type.figure.capped(1.5f)
                BasicText(
                    name, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis, softWrap = false, color = ColorProducer(ink),
                    // A long name gets smaller before it is cut.
                    autoSize = remember(style.fontSize) { TextAutoSize.StepBased(style.fontSize * 0.7f, style.fontSize, 0.5.sp) },
                )
                AppText(slot, ink, style = AppTheme.type.label, maxLines = 1)
            }
            // Every card that can be edited shows it; on one that is not chosen it is smaller and paler.
            if (editable) AppIcon(
                LineIcons.Pencil, ink,
                Modifier.align(Alignment.BottomEnd).padding(14.dp).graphicsLayer {
                    val s = 0.8f + 0.2f * lift.value
                    scaleX = s
                    scaleY = s
                    alpha = 0.75f + 0.25f * lift.value
                },
                20.dp,
            )
        }
    }
}

private const val CardOut = 60
private const val CardIn = 80

/** The card's angle [now] ms after the choice: on its edge at 60, flat enough to read at 140. Playful then rocks to rest. */
internal fun cardAngle(now: Float, playful: Boolean): Float = when {
    now < CardOut -> 88f * Curves.Beat.transform(now / CardOut)
    now < CardOut + CardIn -> {
        val over = if (playful) 14f else 0f
        -88f + (88f + over) * Curves.House.transform((now - CardOut) / CardIn)
    }
    playful -> ((now - CardOut - CardIn) / 320f).coerceAtMost(1f).let { 14f * exp(-3f * it) * cos(it * 3f * PI.toFloat()) * (1f - it) }
    else -> 0f
}

private fun chipAngle(now: Float): Float =
    if (now < 80f) 65f * Curves.Beat.transform(now / 80f) else 65f * (1f - Curves.House.transform(((now - 80f) / 110f).coerceAtMost(1f)))

/** The gold contacts. While [shine] runs from 0 to 1 one band of light crosses them. */
private fun DrawScope.chip(area: Size, shine: Float) {
    val round = CornerRadius(area.height * 0.23f)
    val line = Color(0xFF8A6420).copy(alpha = 0.55f)
    val w = 1.dp.toPx()
    drawRoundRect(Brush.linearGradient(listOf(Color(0xFFF6DE9A), Color(0xFFD9AE4E)), Offset.Zero, Offset(area.width, area.height)), size = area, cornerRadius = round)
    val a = area.width * 0.34f
    val b = area.width * 0.66f
    drawLine(line, Offset(a, 0f), Offset(a, area.height), w)
    drawLine(line, Offset(b, 0f), Offset(b, area.height), w)
    drawLine(line, Offset(0f, area.height / 2), Offset(a, area.height / 2), w)
    drawLine(line, Offset(b, area.height / 2), Offset(area.width, area.height / 2), w)
    drawRoundRect(line, size = area, cornerRadius = round, style = Stroke(w))
    if (shine < 1f) clipRect(0f, 0f, area.width, area.height) {
        val x = area.width * (1.8f * shine - 0.4f)
        val band = area.width * 0.25f
        drawRect(Brush.linearGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.9f), Color.Transparent), Offset(x - band, 0f), Offset(x + band, band)), size = area)
    }
}
