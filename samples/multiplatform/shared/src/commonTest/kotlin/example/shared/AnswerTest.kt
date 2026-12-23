package example.shared

import blood.Probe
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class AnswerTest {
    @Test
    fun `the next Blood call succeeds after division by zero`() {
        assertEquals(42, answer())
    }

    @Test
    fun `buffer writes recover after invalid input`() {
        assertFailsWith<IllegalArgumentException> { Probe.fillBuffer(1, ByteArray(0)) }
        assertFailsWith<IllegalStateException> { Probe.fillBuffer(1, ByteArray(1)) }
        val bytes = ByteArray(4)
        repeat(10) { Probe.fillBuffer(250, bytes) }
        assertEquals(250.toByte(), bytes[1])
        assertEquals(10.toByte(), bytes[2])
    }
}
