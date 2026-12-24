package example.web

import example.shared.answer

fun main() {
    val result = answer()
    println("Blood result = $result")
    showInBrowser(result)
}

@OptIn(kotlin.js.ExperimentalWasmJsInterop::class)
private fun showInBrowser(result: Int): Unit = js("""{
    if (typeof document !== "undefined") {
        document.querySelector("output").textContent = result;
    }
}""")
