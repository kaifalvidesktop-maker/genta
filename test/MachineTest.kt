package com.codone.genta

import org.junit.Assert.*
import org.junit.Test

class MachineTest {
    @Test fun normalFlow() {
        val m = TaskMachine()
        for (s in listOf(TaskState.PLANNING, TaskState.EXECUTING, TaskState.VERIFYING, TaskState.PLANNING, TaskState.COMPLETED)) assertTrue(s.name, m.go(s))
        assertEquals(TaskState.COMPLETED, m.state)
    }
    @Test fun invalidMovesAreRefused() {
        val m = TaskMachine()
        assertFalse(m.go(TaskState.EXECUTING)); assertEquals(TaskState.IDLE, m.state)
        m.go(TaskState.PLANNING); assertFalse(m.go(TaskState.VERIFYING))
    }
    @Test fun terminalStatesAreFinal() {
        val m = TaskMachine(); m.go(TaskState.PLANNING); m.go(TaskState.COMPLETED)
        assertFalse(m.go(TaskState.PLANNING)); assertFalse(m.cancel()); assertFalse(m.pause())
    }
    @Test fun cancelWorksFromAnyLiveStateAndSticks() {
        for (s in listOf(TaskState.PLANNING, TaskState.EXECUTING, TaskState.WAITING_FOR_USER, TaskState.RECOVERING)) {
            val m = TaskMachine(); m.go(TaskState.PLANNING); m.go(s)
            assertTrue(m.cancel()); assertEquals(TaskState.CANCELLED, m.state)
            assertFalse(m.go(TaskState.EXECUTING)); assertFalse(m.resume())
        }
    }
    @Test fun pauseResumeReturnsToTheSameState() {
        val m = TaskMachine(); m.go(TaskState.PLANNING); m.go(TaskState.EXECUTING)
        val e = m.epoch
        assertTrue(m.pause()); assertEquals(TaskState.PAUSED, m.state)
        assertFalse(m.go(TaskState.VERIFYING)) // no moves while paused
        assertTrue(m.resume()); assertEquals(TaskState.EXECUTING, m.state); assertEquals(e + 2, m.epoch)
    }
    @Test fun cancelWhilePaused() {
        val m = TaskMachine(); m.go(TaskState.PLANNING); m.pause()
        assertTrue(m.cancel()); assertEquals(TaskState.CANCELLED, m.state)
    }
    @Test fun noActionStartsAfterCancelUnderRace() {
        repeat(300) {
            val m = TaskMachine(); m.go(TaskState.PLANNING)
            val cancelled = java.util.concurrent.atomic.AtomicBoolean(false)
            val startedAfterCancel = java.util.concurrent.atomic.AtomicBoolean(false)
            val worker = Thread { while (!cancelled.get()) { if (m.go(TaskState.EXECUTING)) { m.go(TaskState.PLANNING) } } }
            worker.start(); Thread.sleep(0, 200000)
            m.cancel(); cancelled.set(true); worker.join(1000)
            // after cancel() returned, no move may succeed
            for (s in TaskState.values()) startedAfterCancel.compareAndSet(false, m.go(s))
            assertEquals(TaskState.CANCELLED, m.state); assertFalse(startedAfterCancel.get())
        }
    }
    @Test fun metricsReportRealNumbers() {
        val x = Metrics(); x.add("model", 100); x.add("model", 300); x.add("action", 50)
        assertEquals(200L, x.average("model")); assertEquals(300L, x.max("model"))
        assertTrue(x.summary().startsWith("⏱ model avg 200ms max 300ms (2)"))
        assertEquals("", Metrics().summary())
    }
}
