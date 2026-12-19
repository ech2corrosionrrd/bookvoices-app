package ua.nichnyk.listen.data

/**
 * Перерахунок місць між різними розбиттями однієї книги на глави.
 *
 * Позиція в БД відносна до глави: (індекс, мс). Коли на двох пристроях глави
 * різні (книгу порізали на частини, дольвали файли), ті самі числа вказують
 * на різні місця. Абсолютний час від початку книги від розбиття не залежить.
 */
object ChapterRestructure {

    /** true, якщо в обох розбиттях однакова кількість глав з однаковою тривалістю. */
    fun sameStructure(a: List<ChapterEntity>, b: List<ChapterEntity>): Boolean {
        if (a.size != b.size) return false
        val sa = a.sortedBy { it.index }
        val sb = b.sortedBy { it.index }
        return sa.indices.all { sa[it].durationMs == sb[it].durationMs }
    }

    /** Час від початку книги до місця ([index], [positionMs]) за розбиттям [chapters]. */
    fun absoluteMs(chapters: List<ChapterEntity>, index: Int, positionMs: Long): Long =
        chapters.filter { it.index < index }.sumOf { it.durationMs } + positionMs.coerceAtLeast(0L)

    /**
     * Місце з абсолютним часом [absoluteMs] у розбитті [chapters]. Час за кінцем книги
     * дає кінець останньої глави; порожній список — (0, 0).
     */
    fun placeAt(chapters: List<ChapterEntity>, absoluteMs: Long): Pair<Int, Long> {
        val sorted = chapters.sortedBy { it.index }
        if (sorted.isEmpty()) return 0 to 0L
        var rest = absoluteMs.coerceAtLeast(0L)
        for (ch in sorted) {
            if (rest < ch.durationMs) return ch.index to rest
            rest -= ch.durationMs
        }
        val last = sorted.last()
        return last.index to last.durationMs
    }

    /**
     * Місце (index, positionMs), записане за розбиттям [from], переведене в розбиття [to].
     * Якщо розбиття однакові або одне з них порожнє — без змін.
     */
    fun remap(
        from: List<ChapterEntity>,
        to: List<ChapterEntity>,
        index: Int,
        positionMs: Long,
    ): Pair<Int, Long> {
        if (from.isEmpty() || to.isEmpty() || sameStructure(from, to)) return index to positionMs
        return placeAt(to, absoluteMs(from, index, positionMs))
    }

    /**
     * Розрізає глави за [cuts]: ключ — id глави, значення — точки розрізу в мс від початку
     * глави. Глави без розрізів лишаються як є (з тими самими id і назвами); частини
     * розрізаної глави йдуть підряд на тому самому файлі з `startMs`/`endMs`.
     *
     * Остання частина зберігає початковий `endMs` (0 = «до кінця файла»), щоб хвіст
     * файла, довшого за записану тривалість, не обрізався. Сума тривалостей частин
     * дорівнює тривалості початкової глави. Індекси перенумеровуються підряд.
     *
     * @param newId постачальник id для нових частин
     * @param title назва частини за її номером у книзі (з 1)
     */
    fun split(
        chapters: List<ChapterEntity>,
        cuts: Map<String, List<Long>>,
        newId: () -> String,
        title: (Int) -> String,
    ): List<ChapterEntity> {
        val result = mutableListOf<ChapterEntity>()
        for (ch in chapters.sortedBy { it.index }) {
            val points = cuts[ch.id].orEmpty()
                .filter { it > 0L && it < ch.durationMs }
                .distinct()
                .sorted()
            if (points.isEmpty()) {
                result.add(ch.copy(index = result.size))
                continue
            }
            val bounds = listOf(0L) + points + ch.durationMs
            for (i in 0 until bounds.size - 1) {
                val isLast = i == bounds.size - 2
                val startInFile = ch.startMs + bounds[i]
                result.add(
                    ch.copy(
                        id = newId(),
                        index = result.size,
                        title = title(result.size + 1),
                        durationMs = bounds[i + 1] - bounds[i],
                        startMs = startInFile,
                        endMs = if (isLast) ch.endMs else ch.startMs + bounds[i + 1],
                    ),
                )
            }
        }
        return result
    }

    /**
     * Нове місце закладки після зміни розбиття: (id глави, позиція в ній).
     * Якщо глав немає — без змін.
     */
    fun remapBookmark(
        old: List<ChapterEntity>,
        new: List<ChapterEntity>,
        chapterId: String,
        positionMs: Long,
    ): Pair<String, Long> {
        val oldIndex = old.firstOrNull { it.id == chapterId }?.index ?: return chapterId to positionMs
        if (new.isEmpty()) return chapterId to positionMs
        val (index, pos) = placeAt(new, absoluteMs(old, oldIndex, positionMs))
        val target = new.first { it.index == index }
        return target.id to pos
    }
}
