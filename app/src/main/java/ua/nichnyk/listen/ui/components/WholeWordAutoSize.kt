package ua.nichnyk.listen.ui.components

import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.modifiers.TextAutoSizeLayoutScope
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

/**
 * Найбільший шрифт від [maxSp] до [minSp], за якого текст вміщається й жодне слово не
 * розірване посеред.
 *
 * Стандартний `TextAutoSize.StepBased` розриву слова не бачить: для нього «Wiedergabeverlau / f» —
 * звичайні два рядки, що вмістилися. Тому він рятує лише разом із `maxLines = 1`, а довга назва з
 * двох слів поруч із кнопками в один рядок не влазить і обрізається.
 */
internal data class WholeWordAutoSize(val maxSp: Float, val minSp: Float = 8f) : TextAutoSize {
    override fun TextAutoSizeLayoutScope.getFontSize(constraints: Constraints, text: AnnotatedString): TextUnit {
        var size = maxSp
        while (size > minSp) {
            val layout = performLayout(constraints, text, size.sp)
            val lineEnds = List(layout.lineCount) { layout.getLineEnd(it) }
            if (!layout.hasVisualOverflow && !breaksWord(text.text, lineEnds)) return size.sp
            size -= STEP_SP
        }
        return minSp.sp
    }

    private companion object {
        const val STEP_SP = 0.5f
    }
}

/** Чи стоїть хоч один перехід між рядками ([lineEnds] — кінці рядків) між двома літерами чи цифрами. */
internal fun breaksWord(text: String, lineEnds: List<Int>): Boolean =
    lineEnds.dropLast(1).any { end ->
        end in 1 until text.length && text[end - 1].isLetterOrDigit() && text[end].isLetterOrDigit()
    }
