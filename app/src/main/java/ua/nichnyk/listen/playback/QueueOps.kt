package ua.nichnyk.listen.playback

/**
 * Чисті операції над чергою «Далі»: без стану й Android, щоб їх можна було
 * перевірити юніт-тестами. Черга — список довільних елементів з ідентифікатором.
 */
internal object QueueOps {
    /** Додає в кінець; дублікат черги й поточна книга ігноруються. */
    fun <T> add(queue: List<T>, item: T, currentId: String?, id: (T) -> String): List<T> {
        val itemId = id(item)
        return if (itemId == currentId || queue.any { id(it) == itemId }) queue else queue + item
    }

    fun <T> remove(queue: List<T>, bookId: String, id: (T) -> String): List<T> =
        queue.filterNot { id(it) == bookId }

    /** Переставляє елемент; індекси поза межами й однакові індекси лишають чергу без змін. */
    fun <T> move(queue: List<T>, fromIndex: Int, toIndex: Int): List<T> {
        if (fromIndex !in queue.indices || toIndex !in queue.indices || fromIndex == toIndex) return queue
        return queue.toMutableList().apply { add(toIndex, removeAt(fromIndex)) }
    }

    /** Пакетне додавання в порядку виділення, з тими самими правилами дублікатів. */
    fun <T> addAll(queue: List<T>, items: List<T>, currentId: String?, id: (T) -> String): List<T> =
        items.fold(queue) { acc, item -> add(acc, item, currentId, id) }

    /** Що грати після кінця книги: перший у черзі, якщо таймер сну не чекає. */
    fun <T> nextAfterEnd(queue: List<T>, sleepEngaged: Boolean): T? =
        if (sleepEngaged) null else queue.firstOrNull()
}
