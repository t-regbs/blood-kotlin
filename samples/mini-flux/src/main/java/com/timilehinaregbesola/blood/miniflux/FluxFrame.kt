package com.timilehinaregbesola.blood.miniflux

import com.timilehinaregbesola.blood.miniflux.blood.Flux
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal const val TAG = "MiniFlux"

internal enum class Replay(val mode: Int) {
    LIVE(0), PULL(1), FLICK(2), SPLASH(3), IDLE(4)
}

internal enum class Action(val code: Int) {
    DOWN(1), MOVE(2), UP(3), TAP(4), CANCEL(5), SHAKE(6)
}

internal data class Gesture(
    val action: Action,
    val x: Float = 0f,
    val y: Float = 0f,
    val vx: Float = 0f,
    val vy: Float = 0f
)

internal class FluxFrame {
    private val bytes = ByteBuffer.allocateDirect(32 * MIB).order(ByteOrder.LITTLE_ENDIAN)
    val vertices = region(256, 160_000 * 24)
    val indices = region(4 * MIB, 960_000 * 4)
    val beads = region(8 * MIB, 2_048 * 16)
    var indexCount = 0
        private set
    var beadCount = 0
        private set
    var vertexCount = 0
        private set
    var tick = 0
        private set
    val solverNanos get() = bytes.getInt(72).toLong() and 0xffffffffL
    val meshNanos get() = bytes.getInt(76).toLong() and 0xffffffffL

    private fun region(offset: Int, length: Int): ByteBuffer =
        bytes.duplicate().apply { position(offset); limit(offset + length) }
            .slice().order(ByteOrder.LITTLE_ENDIAN)

    fun advance(
        ticks: Int, mode: Replay, reset: Boolean,
        gesture: Gesture?, tiltX: Float, tiltY: Float
    ) {
        bytes.putInt(0, 0x464C5558)
            .putInt(4, 1)
            .putInt(8, mode.mode)
            .putInt(12, if (reset) 1 else 0)
            .putInt(16, gesture?.action?.code ?: 0)
            .putFloat(20, gesture?.x ?: 0f)
            .putFloat(24, gesture?.y ?: 0f)
            .putFloat(28, gesture?.vx ?: 0f)
            .putFloat(32, gesture?.vy ?: 0f)
            .putFloat(36, tiltX)
            .putFloat(40, tiltY)
        val status = Flux.advanceFrame(ticks, bytes)
        check(status == 0) { "Blood advance_frame returned $status" }
        val n = bytes.getInt(48)
        val m = bytes.getInt(52)
        val b = bytes.getInt(56)
        val next = bytes.getInt(60)
        check(n in 1..vertices.capacity() / 24 && m in 3..indices.capacity() / 4 &&
            m % 3 == 0 && b in 0..beads.capacity() / 16 && next >= 0
        ) { "Invalid mesh at tick $next ($n vertices, $m indices, $b beads)" }
        vertices.limit(n * 24)
        indices.limit(m * 4)
        beads.limit(b * 16)
        vertexCount = n
        indexCount = m
        beadCount = b
        tick = next
    }

    private companion object {
        const val MIB = 1024 * 1024
    }
}
