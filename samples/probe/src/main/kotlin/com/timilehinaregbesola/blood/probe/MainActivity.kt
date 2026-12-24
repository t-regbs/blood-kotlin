package com.timilehinaregbesola.blood.probe

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class MainActivity : ComponentActivity() {
    private val model by viewModels<ProbeViewModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { ProbeScreen(model.sum, model.product) }
    }
}

@Composable
private fun ProbeScreen(sum: Int, product: Int) {
    Column(
        modifier = Modifier.fillMaxSize().background(Color(0xff130b10)).safeDrawingPadding().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BasicText(
            text = "Blood · Kotlin",
            style = TextStyle(color = Color(0xffff605b), fontSize = 24.sp, fontWeight = FontWeight.Bold),
        )
        val code = TextStyle(color = Color(0xfffff4ed), fontSize = 18.sp, fontFamily = FontFamily.Monospace)
        BasicText("Probe.add(2, 3) = $sum", style = code)
        BasicText("Probe.multiply(6, 7) = $product", style = code)
    }
}
