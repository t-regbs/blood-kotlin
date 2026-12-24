package com.timilehinaregbesola.blood.miniflux

import androidx.test.platform.app.InstrumentationRegistry
import com.timilehinaregbesola.blood.miniflux.blood.Flux
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ReplayTest {
    private val frame = ByteBuffer.allocateDirect(32 shl 20).order(ByteOrder.LITTLE_ENDIAN)
        .putInt(0, 0x464c5558).putInt(4, 1)

    @Test
    @JvmName("replay_checkpoints")
    fun `replay matches the recorded checkpoints`() {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val fixture = assets.open("mini-flux-v1.json").bufferedReader().use { JSONObject(it.readText()) }
        val inputs = fixture.getJSONObject("checkpoints")
        for ((mode, name) in listOf("pull", "flick", "splash").withIndex()) {
            val samples = inputs.getJSONArray(name)
            frame.putInt(8, mode + 1).putInt(12, 1)
            assertEquals(0, Flux.advanceFrame(0, frame))
            frame.putInt(12, 0)
            for (sample in 0 until samples.length()) {
                val point = samples.getJSONObject(sample)
                val tick = point.getInt("tick")
                var remaining = tick - frame.getInt(60)
                while (remaining > 0) {
                    val steps = minOf(remaining, 3)
                    assertEquals(0, Flux.advanceFrame(steps, frame))
                    remaining -= steps
                }
                val label = "$name tick $tick"
                assertEquals(label, tick, frame.getInt(60))
                val vertices = frame.getInt(48)
                val indices = frame.getInt(52)
                assertEquals(label, point.getJSONArray("surface").getInt(0), vertices)
                assertEquals(label, point.getJSONArray("surface").getInt(1), indices)
                assertTrue(label, frame.getInt(56) in 217..2048)
                val body = frame.getInt(64)
                assertEquals(label, 973, body)
                for (axis in 0..2) {
                    val mean = (0 until body).sumOf {
                        frame.getFloat((10 shl 20) + it * 80 + axis * 4).toDouble()
                    } / body
                    assertEquals(label, point.getJSONArray("centroid").getDouble(axis), mean, 0.001)
                }
                val positions = frame.asFloatBuffer()
                for (i in 0 until vertices * 6) check(positions.get(64 + i).isFinite()) { label }
                val triangles = frame.asIntBuffer()
                for (i in 0 until indices) check(triangles.get((1 shl 20) + i) in 0 until vertices) { label }
            }
        }
    }

    @Test
    @JvmName("recovery_from_invalid_frames")
    fun `the simulation restarts after invalid frames`() {
        assertEquals(1, Flux.advanceFrame(0, ByteBuffer.allocateDirect(256).order(ByteOrder.LITTLE_ENDIAN)))
        assertEquals(2, Flux.advanceFrame(4, frame))
        assertEquals(2, Flux.advanceFrame(1, frame))
        frame.putInt(12, 1).putFloat(36, Float.NaN)
        assertEquals(2, Flux.advanceFrame(1, frame))
        frame.putFloat(36, 0f)
        assertEquals(0, Flux.advanceFrame(0, frame))
        frame.putInt(12, 0)
        for (event in listOf(1, 2, 3, 4, 1, 5, 6)) {
            frame.putInt(16, event).putFloat(20, -30f).putFloat(24, -5f).putFloat(36, .4f)
            assertEquals(0, Flux.advanceFrame(1, frame))
        }
        assertEquals(7, frame.getInt(60))
    }
}
