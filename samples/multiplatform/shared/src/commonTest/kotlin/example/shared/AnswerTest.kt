package example.shared

import blood.Probe
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class AnswerTest {
    @Test
    fun `shared code calls integer and floating point exports`() {
        assertEquals(42, answer())
        assertEquals(3f, Probe.scale(2f))
    }

    @Test
    fun `the next Blood call succeeds after division by zero`() {
        assertFailsWith<IllegalStateException> { Probe.checkedDivide(6, 0) }
        assertEquals(2, Probe.checkedDivide(6, 3))
    }

    @Test
    fun `buffer writes recover after invalid input`() {
        assertFailsWith<IllegalArgumentException> { Probe.fillBuffer(1, ByteArray(0)) }
        assertFailsWith<IllegalStateException> { Probe.fillBuffer(1, ByteArray(1)) }
        val short = byteArrayOf(10, 0)
        assertFailsWith<IllegalStateException> { Probe.fillBuffer(42, short) }
        assertContentEquals(byteArrayOf(10, 42), short)

        val bytes = byteArrayOf(10, 0, 0, 20)
        repeat(10) { assertEquals(250, Probe.fillBuffer(250, bytes)) }
        assertContentEquals(byteArrayOf(10, 250.toByte(), 10, 20), bytes)
    }
}
