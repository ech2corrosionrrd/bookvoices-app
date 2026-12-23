package ua.nichnyk.listen.ui

import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ua.nichnyk.listen.R
import ua.nichnyk.listen.data.AppTheme
import ua.nichnyk.listen.ui.components.breaksWord
import ua.nichnyk.listen.ui.screens.HistoryTitle
import ua.nichnyk.listen.ui.theme.ListenTheme

/**
 * Заголовок історії цілий усіма мовами поруч із чотирма кнопками.
 *
 * 23 грудня 2026 на екрані 411 dp німецький заголовок був «Wiedergabeverlau / f» — помітили на
 * скріншоті для Play. 160 dp — місце на екрані 411 dp, 110 dp — на 360 dp.
 */
@RunWith(AndroidJUnit4::class)
class HistoryTitleTest {

    @get:Rule
    val compose = createComposeRule()

    private data class Case(val lang: String, val widthDp: Int, val fontScale: Float)

    @Test
    fun titleKeepsWholeWordsInEveryLanguage() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val cases = listOf("en", "uk", "de", "es", "fr", "pl", "pt-BR").flatMap { lang ->
            listOf(160, 110).flatMap { w -> listOf(1f, 1.3f).map { Case(lang, w, it) } }
        }
        var case by mutableStateOf(cases.first())
        compose.setContent {
            val config = Configuration(base.resources.configuration).apply { setLocale(Locale.forLanguageTag(case.lang)) }
            val localized = base.createConfigurationContext(config)
            CompositionLocalProvider(
                LocalContext provides localized,
                LocalResources provides localized.resources,
                LocalConfiguration provides config,
                LocalDensity provides Density(LocalDensity.current.density, case.fontScale),
            ) {
                ListenTheme(AppTheme.NIGHT) { Box(Modifier.width(case.widthDp.dp)) { HistoryTitle(Modifier.testTag("title")) } }
            }
        }
        val broken = mutableListOf<String>()
        val clipped = mutableListOf<String>()
        for (c in cases) {
            case = c
            compose.waitForIdle()
            val results = mutableListOf<TextLayoutResult>()
            val node = compose.onNodeWithTag("title").fetchSemanticsNode()
            compose.runOnUiThread { node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results) }
            val layout = results.first()
            val text = layout.layoutInput.text.text
            val expected = base.createConfigurationContext(
                Configuration(base.resources.configuration).apply { setLocale(Locale.forLanguageTag(c.lang)) },
            ).getString(R.string.history_title)
            assertEquals("Мова кадру", expected, text)
            val ends = List(layout.lineCount) { layout.getLineEnd(it) }
            if (breaksWord(text, ends)) broken += "$c «$text» $ends"
            if (ends.last() < text.length) clipped += "$c «$text» $ends"
            assertTrue("$c: шрифт замалий", layout.layoutInput.style.fontSize.value * c.fontScale >= 10f)
        }
        assertTrue("Слова розірвані посеред: $broken", broken.isEmpty())
        assertTrue("Заголовок обрізано: $clipped", clipped.isEmpty())
    }
}
