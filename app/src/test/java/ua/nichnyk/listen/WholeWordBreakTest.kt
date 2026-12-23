package ua.nichnyk.listen

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.nichnyk.listen.ui.components.breaksWord

/** Правило «слово розірване посеред», на якому тримається `WholeWordAutoSize`. */
class WholeWordBreakTest {

    @Test
    fun breakInsideWordIsDetected() {
        assertTrue(breaksWord("Wiedergabeverlauf", listOf(16, 17)))
        assertTrue(breaksWord("Історія прослуховування", listOf(8, 20, 23)))
    }

    @Test
    fun breakAtSpaceOrPunctuationIsFine() {
        assertFalse(breaksWord("Історія прослуховування", listOf(8, 23)))
        assertFalse(breaksWord("Auto-Kapitel", listOf(5, 12)))
    }

    @Test
    fun singleLineAndEmptyTextAreFine() {
        assertFalse(breaksWord("Wiedergabeverlauf", listOf(17)))
        assertFalse(breaksWord("", listOf(0)))
    }
}
