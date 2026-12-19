package ua.nichnyk.listen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import ua.nichnyk.listen.playback.QueueOps

class QueueOpsTest {
    private val id: (String) -> String = { it }

    @Test
    fun addAppendsToEnd() {
        assertEquals(listOf("a", "b"), QueueOps.add(listOf("a"), "b", null, id))
    }

    @Test
    fun addIgnoresDuplicate() {
        val q = listOf("a", "b")
        assertSame(q, QueueOps.add(q, "a", null, id))
    }

    @Test
    fun addIgnoresCurrentBook() {
        val q = listOf("a")
        assertSame(q, QueueOps.add(q, "cur", "cur", id))
    }

    @Test
    fun addToEmptyQueue() {
        assertEquals(listOf("a"), QueueOps.add(emptyList(), "a", "cur", id))
    }

    @Test
    fun removeDropsOnlyMatching() {
        assertEquals(listOf("a", "c"), QueueOps.remove(listOf("a", "b", "c"), "b", id))
    }

    @Test
    fun removeUnknownKeepsQueue() {
        assertEquals(listOf("a"), QueueOps.remove(listOf("a"), "x", id))
        assertEquals(emptyList<String>(), QueueOps.remove(emptyList(), "x", id))
    }

    @Test
    fun moveForwardAndBackward() {
        assertEquals(listOf("b", "c", "a"), QueueOps.move(listOf("a", "b", "c"), 0, 2))
        assertEquals(listOf("c", "a", "b"), QueueOps.move(listOf("a", "b", "c"), 2, 0))
    }

    @Test
    fun moveLastToMiddle() {
        assertEquals(listOf("a", "c", "b"), QueueOps.move(listOf("a", "b", "c"), 2, 1))
    }

    @Test
    fun moveOutOfBoundsOrSameIndexIsNoop() {
        val q = listOf("a", "b")
        assertSame(q, QueueOps.move(q, 0, 2))
        assertSame(q, QueueOps.move(q, -1, 0))
        assertSame(q, QueueOps.move(q, 1, 1))
        val empty = emptyList<String>()
        assertSame(empty, QueueOps.move(empty, 0, 0))
    }

    @Test
    fun addAllKeepsSelectionOrderAndSkipsDuplicates() {
        val r = QueueOps.addAll(listOf("a"), listOf("c", "a", "b", "c", "cur"), "cur", id)
        assertEquals(listOf("a", "c", "b"), r)
    }

    @Test
    fun nextAfterEndIsFirstInQueue() {
        assertEquals("a", QueueOps.nextAfterEnd(listOf("a", "b"), sleepEngaged = false))
    }

    @Test
    fun nextAfterEndWaitsWhenSleepEngaged() {
        assertNull(QueueOps.nextAfterEnd(listOf("a"), sleepEngaged = true))
    }

    @Test
    fun nextAfterEndEmptyQueue() {
        assertNull(QueueOps.nextAfterEnd(emptyList<String>(), sleepEngaged = false))
    }
}
