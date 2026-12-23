package example.multiplatform

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.widget.TextView
import example.shared.answer

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 24f
            text = "Blood result = ${answer()}"
        })
    }
}
