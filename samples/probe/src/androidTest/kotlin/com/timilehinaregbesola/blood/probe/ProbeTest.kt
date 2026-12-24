package com.timilehinaregbesola.blood.probe

import com.timilehinaregbesola.blood.probe.blood.Probe
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ProbeTest {
    @Test
    @JvmName("division_by_zero_recovery")
    fun `native calls recover after division by zero`() {
        assertEquals(5, Probe.add(2, 3))
        assertEquals(42, Probe.multiply(6, 7))
        assertEquals(3.75f, Probe.scale(2.5f), 0.0f)
        assertEquals(0, Probe.checkedDivide(0, 2))
        val failure = assertThrows(IllegalStateException::class.java) { Probe.checkedDivide(1, 0) }
        assertTrue(failure.message.orEmpty().contains("checked_divide"))
        assertEquals(3, Probe.checkedDivide(6, 2))
    }

    @Test
    @JvmName("buffer_bounds_and_recovery")
    fun `buffer writes respect bounds and recover after errors`() {
        val le = ByteOrder.LITTLE_ENDIAN
        val buffer = ByteBuffer.allocateDirect(4).apply {
            order(le)
            put(0, 42)
            put(3, 77)
        }
        repeat(10_000) { i ->
            val n = i % 250 + 1
            buffer.put(2, 11)
            assertEquals(n, Probe.fillBuffer(n, buffer))
            assertEquals(42, buffer[0].toInt())
            assertEquals(n.toByte(), buffer[1])
            assertEquals(12, buffer[2].toInt())
            assertEquals(77, buffer[3].toInt())
        }
        val invalid = listOf(
            ByteBuffer.allocate(4).order(le),
            ByteBuffer.allocateDirect(0).order(le),
            buffer.asReadOnlyBuffer().order(le),
            buffer.duplicate().order(le).apply { position(1) },
            buffer.duplicate().order(le).apply { limit(3) },
            buffer.duplicate().order(ByteOrder.BIG_ENDIAN)
        )
        for (bad in invalid) assertThrows(IllegalArgumentException::class.java) {
            Probe.fillBuffer(1, bad)
        }
        assertEquals(-1, Probe.fillBuffer(Int.MAX_VALUE, buffer))
        assertThrows(IllegalStateException::class.java) {
            Probe.fillBuffer(1, ByteBuffer.allocateDirect(1).order(le))
        }
        assertEquals(5, Probe.fillBuffer(5, buffer))
    }
}
