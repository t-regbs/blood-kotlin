package com.timilehinaregbesola.blood.miniflux

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun FluxScreen(
    state: FluxUiState,
    supportsMotion: Boolean,
    onEvent: (FluxEvent) -> Unit,
    modifier: Modifier = Modifier,
    simulation: @Composable () -> Unit,
) {
    BackHandler(enabled = state.fullscreen) { onEvent(FluxEvent.ShowControls) }
    Box(modifier.fillMaxSize()) {
        simulation()
        if (state.fault != null) {
            Column(
                Modifier.align(Alignment.Center).padding(24.dp)
                    .background(Panel, RoundedCornerShape(24.dp)).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Label("Unable to draw the liquid", size = 18.sp)
                Label(state.fault, color = Muted)
                Label(
                    "Retry",
                    modifier = Modifier
                        .clickable(role = Role.Button) { onEvent(FluxEvent.Retry) }
                        .padding(vertical = 12.dp),
                    color = Accent,
                )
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
private val Presets = listOf(Replay.PULL, Replay.FLICK, Replay.SPLASH)

@Composable
private fun Label(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Ink,
    size: TextUnit = 13.sp,
) {
    BasicText(
        text = text,
        modifier = modifier,
        style = TextStyle(color = color, fontSize = size, fontWeight = FontWeight.Medium),
    )
}

@Composable
private fun Controls(
    state: FluxUiState,
    supportsMotion: Boolean,
    onEvent: (FluxEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.fillMaxSize().safeDrawingPadding()) {
        val wide = maxWidth > maxHeight
        val gutter = if (maxWidth > 380.dp) 20.dp else 12.dp
        Row(
            Modifier.align(Alignment.TopStart).padding(start = gutter, top = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Symbol.Mark, Accent, 27.dp)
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
                    Label("Tilt", color = tint)
                }
            }
            Tool(Symbol.Reset, "Reset", onClick = { onEvent(FluxEvent.Play(Replay.LIVE)) })
            Tool(Symbol.Expand, "Full screen", onClick = { onEvent(FluxEvent.Fullscreen) })
        }
        if (wide) {
            Column(
                Modifier.align(Alignment.BottomStart).padding(start = gutter, bottom = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) { actions() }
            Dock(state, onEvent, wide, Modifier.align(Alignment.CenterEnd).padding(end = gutter))
        } else {
            Row(Modifier.align(Alignment.TopEnd).padding(end = 8.dp, top = 2.dp)) { actions() }
            Column(
                Modifier.align(Alignment.BottomCenter).padding(horizontal = gutter, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Label(
                    text = when {
                        state.paused -> "Paused"
                        state.motion -> "Tilt to steer  ·  Shake to splash"
                        else -> "Drag to stretch  ·  Tap to scatter"
                    },
                    color = Muted,
                )
                Dock(state, onEvent, wide, Modifier.widthIn(max = 390.dp).fillMaxWidth())
            }
        }
    }
}

@Composable
private fun Tool(icon: Symbol, name: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.size(48.dp).clip(CircleShape).semantics { contentDescription = name }
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) { Icon(icon, Ink, 21.dp) }
}

@Composable
private fun Dock(
    state: FluxUiState,
    onEvent: (FluxEvent) -> Unit,
    wide: Boolean,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(32.dp)
    val frame = modifier.clip(shape).background(Panel).border(1.dp, Edge, shape).padding(6.dp)
    val pause: @Composable () -> Unit = {
        val paused = state.paused
        Box(
            Modifier.size(52.dp).clip(CircleShape).background(Ink)
                .semantics { contentDescription = if (paused) "Play" else "Pause" }
                .clickable(role = Role.Button, onClick = { onEvent(FluxEvent.TogglePause) }),
            contentAlignment = Alignment.Center
        ) { Icon(if (paused) Symbol.Play else Symbol.Pause, Color.Black, 20.dp) }
    }
    if (wide) {
        Column(frame, horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Presets.forEach { mode ->
                Preset(mode, state.replay == mode, onEvent, Modifier.size(62.dp, 56.dp))
            }
            pause()
        }
    } else {
        Row(frame, verticalAlignment = Alignment.CenterVertically) {
            Presets.forEach { mode ->
                Preset(mode, state.replay == mode, onEvent, Modifier.weight(1f).height(58.dp))
            }
            Spacer(Modifier.width(6.dp))
            pause()
            Spacer(Modifier.width(3.dp))
        }
    }
}

@Composable
private fun Preset(
    mode: Replay,
    active: Boolean,
    onEvent: (FluxEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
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
        Icon(icon, tint, 20.dp)
        Label(icon.name, color = tint, size = 12.sp)
    }
}

private enum class Symbol { Mark, Reset, Expand, Pull, Flick, Splash, Play, Pause }

@Composable
private fun Icon(symbol: Symbol, tint: Color, iconSize: Dp, modifier: Modifier = Modifier) {
    val path = remember(symbol) { iconPath(symbol) }
    Canvas(modifier.size(iconSize)) {
        scale(size.minDimension / 24f, pivot = Offset.Zero) {
            val stroke = Stroke(width = 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            when (symbol) {
                Symbol.Mark -> {
                    val gradient = Brush.linearGradient(
                        listOf(Accent, Color(0xffd10418)),
                        Offset(6f, 8f),
                        Offset(19f, 19f),
                    )
                    drawPath(path, gradient)
                    drawCircle(Ink, 1.5f, Offset(8.5f, 13f))
                }
                Symbol.Pull -> {
                    drawCircle(tint, 3.5f, Offset(17f, 17f), style = stroke)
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
                Symbol.Play -> drawPath(path, tint)
                Symbol.Reset -> {
                    drawArc(tint, -130f, 290f, false, Offset(4f, 4f), Size(16f, 16f), style = stroke)
                    drawPath(path, tint, style = stroke)
                }
                Symbol.Flick, Symbol.Expand -> drawPath(path, tint, style = stroke)
            }
        }
    }
}

private fun iconPath(symbol: Symbol) = Path().apply {
    when (symbol) {
        Symbol.Mark -> {
            moveTo(16f, 1f)
            cubicTo(15f, 8f, 22f, 10f, 20f, 17f)
            cubicTo(17f, 26f, 3f, 24f, 4f, 14f)
            cubicTo(4f, 10f, 10f, 6f, 16f, 1f)
        }
        Symbol.Pull -> {
            moveTo(14f, 14f)
            lineTo(4f, 4f)
            moveTo(4f, 11f)
            lineTo(4f, 4f)
            lineTo(11f, 4f)
        }
        Symbol.Flick -> {
            moveTo(14f, 2f)
            lineTo(4f, 14f)
            lineTo(11f, 14f)
            lineTo(10f, 22f)
            lineTo(20f, 10f)
            lineTo(13f, 10f)
            close()
        }
        Symbol.Play -> {
            moveTo(6f, 3f)
            lineTo(21f, 12f)
            lineTo(6f, 21f)
            close()
        }
        Symbol.Reset -> {
            moveTo(4f, 2f)
            lineTo(4f, 8f)
            lineTo(10f, 8f)
        }
        Symbol.Expand -> {
            for (x in listOf(4f, 20f)) {
                for (y in listOf(4f, 20f)) {
                    moveTo(x, if (y == 4f) 9f else 15f)
                    lineTo(x, y)
                    lineTo(if (x == 4f) 9f else 15f, y)
                }
            }
        }
        Symbol.Pause, Symbol.Splash -> Unit
    }
}
