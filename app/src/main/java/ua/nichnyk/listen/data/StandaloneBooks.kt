package ua.nichnyk.listen.data

/**
 * Помилка імпорту зі зрозумілим слухачеві поясненням у [message] (вже перекладеним).
 *
 * Окремий тип, а не IllegalStateException: екран показує текст лише звідси, а технічні
 * повідомлення системи ховає за загальним «Імпорт не вдався».
 */
class ImportException(message: String) : IllegalStateException(message)

/**
 * Чи є файли, що лежать поруч, окремими книгами, а не главами однієї.
 *
 * Тека «Audiobooks» із десятком m4b — звичний спосіб зберігати книги, але правило «аудіо прямо
 * в теці = одна книга» склеювало їх в одну. Ділимо лише за явних ознак, бо помилково
 * розрізана книга гірша за склеєну: кожен файл довгий, і в кожного своя назва книги.
 */
object StandaloneBooks {

    /** Коротший файл — радше глава: окрема книга на 20 хвилин трапляється рідко. */
    const val MIN_BOOK_MS = 20 * 60_000L

    /** [files] — глави кожного файла, у порядку файлів. */
    fun areSeparate(files: List<List<ImportedChapter>>): Boolean {
        if (files.size < 2) return false
        if (files.any { chapters -> chapters.sumOf { it.durationMs } < MIN_BOOK_MS }) return false
        val keys = files.map { bookKey(it) ?: return false }
        return keys.toSet().size == keys.size
    }

    /**
     * Назва книги з тегів файла без позначки частини. Без тегу альбому віримо лише імені
     * файла, у якому є власні глави: це вже ціла книга. «01 - Початок» — ні, це глава.
     */
    private fun bookKey(chapters: List<ImportedChapter>): String? {
        val first = chapters.firstOrNull() ?: return null
        val album = first.album?.takeIf { it.isNotBlank() }
        val name = first.sourceName.substringBeforeLast('.')
        val raw = album ?: name.takeIf { chapters.size >= 2 && it.firstOrNull()?.isLetter() == true } ?: return null
        return withoutPart(raw).ifBlank { null }
    }

    /** «Дюна, частина 2» і «Dune (2 of 3)» — частини однієї книги; «Відьмак 2» — окрема. */
    internal fun withoutPart(title: String): String = title.lowercase()
        .replace(PART, " ")
        .replace(OF_TOTAL, " ")
        .replace(NOT_WORD, " ")
        .trim()

    private val PART = Regex(
        """(?<![\p{L}\d])(?:part|pt|parts|cd|disc|disk|chapter|side|частина|част|часть|диск|розділ|глава|teil|kapitel|partie|chapitre|parte|capítulo|część|czesc|rozdział)[\s._#-]*(?:\d+|[ivx]+)(?![\p{L}\d])""",
    )
    private val OF_TOTAL = Regex("""(?<!\d)\d+\s*(?:/|of|з|из|von|sur|de|z)\s*\d+(?!\d)""")
    private val NOT_WORD = Regex("""[^\p{L}\d]+""")
}
