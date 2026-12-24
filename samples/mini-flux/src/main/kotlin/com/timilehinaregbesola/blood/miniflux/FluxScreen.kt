package com.timilehinaregbesola.blood.miniflux

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun FluxScreen(
    state: FluxUiState,
    supportsMotion: Boolean,
    onEvent: (FluxEvent) -> Unit,
    simulation: @Composable () -> Unit,
) {
    BackHandler(enabled = state.fullscreen) { onEvent(FluxEvent.ShowControls) }
    Box(Modifier.fillMaxSize()) {
        simulation()
        if (state.fault != null) {
            Column(
                Modifier.align(Alignment.Center).padding(24.dp)
                    .background(Panel, RoundedCornerShape(24.dp)).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Label("Unable to draw the liquid", size = 18)
                Label(state.fault, Muted)
                Label("Retry", Accent, modifier = Modifier
                    .clickable { onEvent(FluxEvent.Retry) }.padding(vertical = 12.dp))
            }
        } else if (!state.fullscreen) {
            Controls(state, supportsMotion, onEvent)
        }
    }
}

private val Ink = Color(0xfffff8f7)
private val Muted = Color(0xffb1a8ac)
private val Accent = Color(0xffff605b)
private val Panel = Color(0xf3181418)
private val Edge = Color(0x26ffffff)

@Composable
private fun Label(
    text: String,
    color: Color = Ink,
    size: Int = 13,
    modifier: Modifier = Modifier
) {
    BasicText(text, modifier, style = TextStyle(
        color = color, fontSize = size.sp, fontWeight = FontWeight.Medium
    ))
}

@Composable
private fun Controls(
    state: FluxUiState,
    supportsMotion: Boolean,
    onEvent: (FluxEvent) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        val wide = maxWidth > maxHeight
        val gutter = if (maxWidth > 380.dp) 20.dp else 12.dp
        Row(
            Modifier.align(Alignment.TopStart).padding(start = gutter, top = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Symbol.Mark, Accent, 27)
            Spacer(Modifier.width(6.dp))
            BasicText("Mini Flux", style = TextStyle(
                color = Ink, fontSize = 23.sp, fontWeight = FontWeight.SemiBold,
                letterSpacing = (-.8).sp
            ))
        }
        val actions: @Composable () -> Unit = {
            if (supportsMotion) {
                val tint = if (state.motion) Accent else Muted
                Row(
                    Modifier.height(48.dp).clip(CircleShape).clickable(
                        role = Role.Button,
                        onClickLabel = if (state.motion) "Disable motion" else "Enable motion",
                        onClick = { onEvent(FluxEvent.ToggleMotion) }
                    ).padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(7.dp).background(tint, CircleShape))
                    Spacer(Modifier.width(7.dp))
                    Label("Tilt", tint)
                }
            }
            Tool(Symbol.Reset, "Reset") { onEvent(FluxEvent.Play(Replay.LIVE)) }
            Tool(Symbol.Expand, "Full screen") { onEvent(FluxEvent.Fullscreen) }
        }
        if (wide) {
            Column(
                Modifier.align(Alignment.BottomStart).padding(start = gutter, bottom = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) { actions() }
            Dock(state, onEvent, true, Modifier.align(Alignment.CenterEnd).padding(end = gutter))
        } else {
            Row(Modifier.align(Alignment.TopEnd).padding(end = 8.dp, top = 2.dp)) { actions() }
            Column(
                Modifier.align(Alignment.BottomCenter).padding(horizontal = gutter, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Label(
                    if (state.paused) "Paused" else if (state.motion) "Tilt to steer  ·  Shake to splash"
                    else "Drag to stretch  ·  Tap to scatter",
                    Muted
                )
                Dock(state, onEvent, false, Modifier.widthIn(max = 390.dp).fillMaxWidth())
            }
        }
    }
}

@Composable
private fun Tool(icon: Symbol, name: String, action: () -> Unit) {
    Box(
        Modifier.size(48.dp).clip(CircleShape).semantics { contentDescription = name }
            .clickable(role = Role.Button, onClick = action),
        contentAlignment = Alignment.Center
    ) { Icon(icon, Ink, 21) }
}

@Composable
private fun Dock(state: FluxUiState, onEvent: (FluxEvent) -> Unit, wide: Boolean, modifier: Modifier) {
    val frame = modifier.clip(RoundedCornerShape(32.dp)).background(Panel)
        .border(1.dp, Edge, RoundedCornerShape(32.dp)).padding(6.dp)
    val pause: @Composable () -> Unit = {
        val paused = state.paused
        Box(
            Modifier.size(52.dp).clip(CircleShape).background(Ink)
                .semantics { contentDescription = if (paused) "Play" else "Pause" }
                .clickable(role = Role.Button, onClick = { onEvent(FluxEvent.TogglePause) }),
            contentAlignment = Alignment.Center
        ) { Icon(if (paused) Symbol.Play else Symbol.Pause, Color.Black, 20) }
    }
    val modes = listOf(Replay.PULL, Replay.FLICK, Replay.SPLASH)
    if (wide) {
        Column(frame, horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            modes.forEach { Preset(state.replay == it, onEvent, it, Modifier.size(62.dp, 56.dp)) }
            pause()
        }
    } else {
        Row(frame, verticalAlignment = Alignment.CenterVertically) {
            modes.forEach { Preset(state.replay == it, onEvent, it, Modifier.weight(1f).height(58.dp)) }
            Spacer(Modifier.width(6.dp))
            pause()
            Spacer(Modifier.width(3.dp))
        }
    }
}

@Composable
private fun Preset(active: Boolean, onEvent: (FluxEvent) -> Unit, mode: Replay, modifier: Modifier) {
    val icon = when (mode) {
        Replay.PULL -> Symbol.Pull
        Replay.FLICK -> Symbol.Flick
        else -> Symbol.Splash
    }
    val tint = if (active) Accent else Ink
    Column(
        modifier.clip(RoundedCornerShape(24.dp))
            .background(if (active) Color(0x26ff514d) else Color.Transparent)
            .clickable(role = Role.Button) { onEvent(FluxEvent.Play(mode)) },
        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(icon, tint, 20)
        Label(icon.name, tint, 12)
    }
}

private enum class Symbol { Mark, Reset, Expand, Pull, Flick, Splash, Play, Pause }

@Composable
private fun Icon(symbol: Symbol, tint: Color, dp: Int) {
    Canvas(Modifier.size(dp.dp)) {
        scale(size.minDimension / 24f, pivot = Offset.Zero) {
            val stroke = Stroke(width = 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val path = Path()
            when (symbol) {
                Symbol.Mark -> {
                    path.moveTo(16f, 1f)
                    path.cubicTo(15f, 8f, 22f, 10f, 20f, 17f)
                    path.cubicTo(17f, 26f, 3f, 24f, 4f, 14f)
                    path.cubicTo(4f, 10f, 10f, 6f, 16f, 1f)
                    drawPath(path, Brush.linearGradient(listOf(Accent, Color(0xffd10418)),
                        Offset(6f, 8f), Offset(19f, 19f)))
                    drawCircle(Ink, 1.5f, Offset(8.5f, 13f))
                }
                Symbol.Pull -> {
                    drawCircle(tint, 3.5f, Offset(17f, 17f), style = stroke)
                    path.moveTo(14f, 14f); path.lineTo(4f, 4f)
                    path.moveTo(4f, 11f); path.lineTo(4f, 4f); path.lineTo(11f, 4f)
                    drawPath(path, tint, style = stroke)
                }
                Symbol.Flick -> {
                    path.moveTo(14f, 2f); path.lineTo(4f, 14f); path.lineTo(11f, 14f)
                    path.lineTo(10f, 22f); path.lineTo(20f, 10f); path.lineTo(13f, 10f)
                    path.close()
                    drawPath(path, tint, style = stroke)
                }
                Symbol.Splash -> {
                    drawCircle(tint, 4f, Offset(11f, 13f), style = stroke)
                    drawCircle(tint, 2f, Offset(18f, 5f), style = stroke)
                    drawCircle(tint, 1.5f, Offset(4f, 6f))
                    drawCircle(tint, 1.5f, Offset(20f, 17f))
                    drawCircle(tint, 1f, Offset(5f, 21f))
                }
                Symbol.Pause -> {
                    for (x in listOf(8f, 16f)) {
                        drawLine(tint, Offset(x, 5f), Offset(x, 19f), 4f, StrokeCap.Round)
                    }
                }
                Symbol.Play -> {
                    path.moveTo(6f, 3f); path.lineTo(21f, 12f); path.lineTo(6f, 21f)
                    path.close()
                    drawPath(path, tint)
                }
                Symbol.Reset -> {
                    drawArc(tint, -130f, 290f, false, Offset(4f, 4f), Size(16f, 16f), style = stroke)
                    path.moveTo(4f, 2f); path.lineTo(4f, 8f); path.lineTo(10f, 8f)
                    drawPath(path, tint, style = stroke)
                }
                Symbol.Expand -> {
                    for (x in listOf(4f, 20f)) for (y in listOf(4f, 20f)) {
                        path.moveTo(x, if (y == 4f) 9f else 15f)
                        path.lineTo(x, y)
                        path.lineTo(if (x == 4f) 9f else 15f, y)
                    }
                    drawPath(path, tint, style = stroke)
                }
            }
        }
    }
}
