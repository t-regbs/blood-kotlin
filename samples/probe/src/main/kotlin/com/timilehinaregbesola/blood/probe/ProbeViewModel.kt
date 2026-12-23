package com.timilehinaregbesola.blood.probe

import androidx.lifecycle.ViewModel
import com.timilehinaregbesola.blood.probe.blood.Probe

class ProbeViewModel : ViewModel() {
    val sum = Probe.add(2, 3)
    val product = Probe.multiply(6, 7)
}
