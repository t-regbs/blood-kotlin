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
    val vertices = region(256, 160_000 * VERTEX_BYTES)
    val indices = region(4 * MIB, 960_000 * Int.SIZE_BYTES)
    val beads = region(8 * MIB, 2_048 * BEAD_BYTES)
    var indexCount = 0
        private set
    var beadCount = 0
        private set
    var vertexCount = 0
        private set
    var tick = 0
        private set

    private fun region(offset: Int, length: Int): ByteBuffer =
        bytes.duplicate().apply {
            position(offset)
            limit(offset + length)
        }.slice().order(ByteOrder.LITTLE_ENDIAN)

    fun advance(
        ticks: Int,
        mode: Replay,
        reset: Boolean,
        gesture: Gesture?,
        tiltX: Float,
        tiltY: Float,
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
        val nextVertices = bytes.getInt(48)
        val nextIndices = bytes.getInt(52)
        val nextBeads = bytes.getInt(56)
        val nextTick = bytes.getInt(60)
        check(
            nextVertices in 1..vertices.capacity() / VERTEX_BYTES &&
                nextIndices in 3..indices.capacity() / Int.SIZE_BYTES &&
                nextIndices % 3 == 0 &&
                nextBeads in 0..beads.capacity() / BEAD_BYTES &&
                nextTick >= 0
        ) { "Invalid mesh at tick $nextTick ($nextVertices vertices, $nextIndices indices, $nextBeads beads)" }
        vertices.limit(nextVertices * VERTEX_BYTES)
        indices.limit(nextIndices * Int.SIZE_BYTES)
        beads.limit(nextBeads * BEAD_BYTES)
        vertexCount = nextVertices
        indexCount = nextIndices
        beadCount = nextBeads
        tick = nextTick
    }

    private companion object {
        const val MIB = 1024 * 1024
        const val VERTEX_BYTES = 6 * Float.SIZE_BYTES
        const val BEAD_BYTES = 4 * Float.SIZE_BYTES
    }
}
