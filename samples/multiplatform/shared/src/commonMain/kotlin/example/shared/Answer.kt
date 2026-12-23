package example.shared

import blood.Probe

fun answer(): Int {
    check(Probe.scale(2f) == 3f)
    val trap = runCatching { Probe.checkedDivide(6, 0) }.exceptionOrNull()
    check(trap is IllegalStateException)
    check(Probe.checkedDivide(6, 3) == 2)
    val bytes = byteArrayOf(10, 0, 0, 20)
    val result = Probe.multiply(6, 7)
    check(Probe.fillBuffer(result, bytes) == result)
    check(bytes.contentEquals(byteArrayOf(10, result.toByte(), 1, 20)))
    return result
}

fun main() {
    println("Blood result = ${answer()}")
}
