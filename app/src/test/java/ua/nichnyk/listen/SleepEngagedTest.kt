package ua.nichnyk.listen

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.nichnyk.listen.playback.QueueOps
import ua.nichnyk.listen.playback.isSleepEngaged

class SleepEngagedTest {
    @Test
    fun idleTimerDoesNotBlockQueue() {
        assertFalse(isSleepEngaged(sleepModeSet = false, timerJobActive = false, graceActive = false))
    }

    @Test
    fun runningTimerBlocksQueue() {
        assertTrue(isSleepEngaged(sleepModeSet = true, timerJobActive = true, graceActive = false))
        assertTrue(isSleepEngaged(sleepModeSet = false, timerJobActive = true, graceActive = false))
    }

    @Test
    fun graceWindowBlocksQueue() {
        assertTrue(isSleepEngaged(sleepModeSet = false, timerJobActive = false, graceActive = true))
    }

    /** Таймер спрацював, слухач сам увімкнув відтворення (пільгове вікно знято): черга йде далі. */
    @Test
    fun finishedTimerAfterManualResumeLetsQueueAdvance() {
        val engaged = isSleepEngaged(sleepModeSet = false, timerJobActive = false, graceActive = false)
        assertTrue(QueueOps.nextAfterEnd(listOf("next"), engaged) == "next")
    }
}
