package com.gcgtracker.app.persist

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.launch

/**
 * Calls [save] [quietMs] after the last change of [state]. The value [state] holds when this is
 * called (the state just restored) does not trigger a save; any later value does, even one set
 * before the launched coroutine starts collecting. A failing save is reported to [onError] and
 * autosave keeps running.
 */
@OptIn(FlowPreview::class)
fun <T> CoroutineScope.launchAutosave(
    state: StateFlow<T>,
    quietMs: Long = 500,
    onError: (Throwable) -> Unit = {},
    save: suspend () -> Unit,
): Job {
    val initial = state.value
    return launch {
        state.dropWhile { it == initial }.debounce(quietMs).collect {
            try {
                save()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                onError(e)
            }
        }
    }
}
