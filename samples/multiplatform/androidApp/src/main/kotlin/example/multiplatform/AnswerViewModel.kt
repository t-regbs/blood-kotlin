package example.multiplatform

import androidx.lifecycle.ViewModel
import example.shared.answer

class AnswerViewModel : ViewModel() {
    val result = answer()
}
