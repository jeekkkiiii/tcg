package com.gcgtracker.app.persist

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.launch

/**
 * Throttled autosave: calls [save] when [state] changes, at most once per [intervalMs]. Changes
 * arriving during the pause are conflated, so continuous updates (the tracker moving cards, a
 * hand over the table) cannot postpone saving, and the latest state is saved within [intervalMs]
 * of the last change. [save] should snapshot the state when it runs.
 *
 * The value [state] holds when this is called (the state just restored) does not trigger a save;
 * any later value does, even one set before the launched coroutine starts collecting. A failing
 * save is reported to [onError] and autosave keeps running.
 */
fun <T> CoroutineScope.launchAutosave(
    state: StateFlow<T>,
    intervalMs: Long = 1000,
    onError: (Throwable) -> Unit = {},
    save: suspend () -> Unit,
): Job {
    val initial = state.value
    return launch {
        state.dropWhile { it == initial }.conflate().collect {
            try {
                save()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                onError(e)
            }
            delay(intervalMs)
        }
    }
}
