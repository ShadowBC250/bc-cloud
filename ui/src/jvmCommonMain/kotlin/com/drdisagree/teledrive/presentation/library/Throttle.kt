package com.drdisagree.teledrive.presentation.library

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.transform

/**
 * The first value at once, then at most one per [periodMs], always ending on the latest. Unlike a
 * debounce, a steady stream of changes (an upload every second) cannot hold the values back forever.
 */
fun <T> Flow<T>.throttleLatest(periodMs: Long): Flow<T> = conflate().transform { value ->
    emit(value)
    delay(periodMs)
}
