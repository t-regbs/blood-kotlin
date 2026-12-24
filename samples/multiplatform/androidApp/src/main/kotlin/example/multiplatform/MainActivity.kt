package example.multiplatform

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
    private val model by viewModels<AnswerViewModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { AnswerScreen(model.result) }
    }
}

@Composable
private fun AnswerScreen(result: Int) {
    Column(
        modifier = Modifier.fillMaxSize().background(Color(0xff130b10)).safeDrawingPadding().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BasicText(
            text = "Blood · Multiplatform",
            style = TextStyle(color = Color(0xffff605b), fontSize = 24.sp, fontWeight = FontWeight.Bold),
        )
        BasicText(
            text = "Blood result = $result",
            style = TextStyle(color = Color(0xfffff4ed), fontSize = 18.sp, fontFamily = FontFamily.Monospace),
        )
    }
}
