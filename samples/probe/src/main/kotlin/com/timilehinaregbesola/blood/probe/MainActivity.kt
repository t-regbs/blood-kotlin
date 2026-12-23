package com.timilehinaregbesola.blood.probe

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.widget.TextView
import com.timilehinaregbesola.blood.probe.blood.Probe

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val result = Probe.add(2, 3)
        val product = Probe.multiply(6, 7)
        setContentView(TextView(this).apply {
            gravity = Gravity.CENTER
            setBackgroundColor(0xff130b10.toInt())
            setTextColor(0xfffff4ed.toInt())
            textSize = 24f
            text = "Blood · Kotlin\n\nProbe.add(2, 3) = $result\nProbe.multiply(6, 7) = $product"
        })
    }
}
