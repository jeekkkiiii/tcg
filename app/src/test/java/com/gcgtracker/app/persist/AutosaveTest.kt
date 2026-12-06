package com.gcgtracker.app.persist

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class AutosaveTest {
    @Test
    fun savesOnce500msAfterTheLastChange() = runTest {
        val views = MutableStateFlow(0)
        var saves = 0
        val job = launchAutosave(views, quietMs = 500) { saves++ }
        runCurrent()
        assertEquals(0, saves, "the initial (just restored) value is not re-saved")

        views.value = 1
        advanceTimeBy(300)
        views.value = 2
        advanceTimeBy(499)
        runCurrent()
        assertEquals(0, saves)
        advanceTimeBy(2)
        runCurrent()
        assertEquals(1, saves)

        views.value = 3
        advanceTimeBy(501)
        runCurrent()
        assertEquals(2, saves)
        job.cancel()
    }

    @Test
    fun aChangeRightAfterLaunchIsSaved() = runTest {
        val views = MutableStateFlow(0)
        var saves = 0
        val job = launchAutosave(views, quietMs = 500) { saves++ }
        views.value = 1 // before the launched coroutine had a chance to be dispatched
        advanceTimeBy(501); runCurrent()
        assertEquals(1, saves)
        job.cancel()
    }

    @Test
    fun aFailingSaveDoesNotStopAutosave() = runTest {
        val views = MutableStateFlow(0)
        var calls = 0
        val job = launchAutosave(views, quietMs = 500, onError = {}) {
            calls++
            if (calls == 1) error("disk full")
        }
        views.value = 1
        advanceTimeBy(501); runCurrent()
        views.value = 2
        advanceTimeBy(501); runCurrent()
        assertEquals(2, calls)
        job.cancel()
    }
}
