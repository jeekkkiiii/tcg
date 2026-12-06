package com.gcgtracker.app.persist

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AutosaveTest {
    private fun TestScope.step(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    @Test
    fun theRestoredValueIsNotSaved() = runTest {
        val views = MutableStateFlow(0)
        var saves = 0
        val job = launchAutosave(views, intervalMs = 1000) { saves++ }
        step(5000)
        assertEquals(0, saves)
        job.cancel()
    }

    @Test
    fun aSingleChangeIsSavedWithinTheInterval() = runTest {
        val views = MutableStateFlow(0)
        val savedValues = mutableListOf<Int>()
        val job = launchAutosave(views, intervalMs = 1000) { savedValues += views.value }
        step(10)
        views.value = 1
        step(1000)
        assertEquals(listOf(1), savedValues)
        step(5000)
        assertEquals(listOf(1), savedValues, "no further saves without changes")
        job.cancel()
    }

    @Test
    fun continuousChangesCannotPostponeSaving() = runTest {
        val views = MutableStateFlow(0)
        val saveTimes = mutableListOf<Long>()
        val savedValues = mutableListOf<Int>()
        val job = launchAutosave(views, intervalMs = 1000) {
            saveTimes += currentTime
            savedValues += views.value
        }
        // A change every 100 ms for 5 s (e.g. a hand moving over the table).
        for (i in 1..50) {
            views.value = i
            step(100)
        }
        assertTrue(saveTimes.size in 5..6, "saves while changes keep coming: $saveTimes")
        saveTimes.zipWithNext().forEach { (a, b) -> assertTrue(b - a >= 1000, "at most one save per second: $saveTimes") }
        // The latest state is saved within 1 s of the last change.
        step(1000)
        assertEquals(50, savedValues.last())
        job.cancel()
    }

    @Test
    fun aChangeRightAfterLaunchIsSaved() = runTest {
        val views = MutableStateFlow(0)
        var saves = 0
        val job = launchAutosave(views, intervalMs = 1000) { saves++ }
        views.value = 1 // before the launched coroutine had a chance to be dispatched
        step(1000)
        assertEquals(1, saves)
        job.cancel()
    }

    @Test
    fun aFailingSaveDoesNotStopAutosave() = runTest {
        val views = MutableStateFlow(0)
        var calls = 0
        val job = launchAutosave(views, intervalMs = 1000, onError = {}) {
            calls++
            if (calls == 1) error("disk full")
        }
        views.value = 1
        step(1500)
        views.value = 2
        step(1500)
        assertEquals(2, calls)
        job.cancel()
    }
}
