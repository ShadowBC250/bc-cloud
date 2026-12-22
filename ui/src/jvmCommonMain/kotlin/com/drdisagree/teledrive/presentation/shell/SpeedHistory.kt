package com.drdisagree.teledrive.presentation.shell

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** The last few minutes of transfer speed, one sample every [STEP_MS], for the window's chart. */
class SpeedHistory {
    private val _samples = MutableStateFlow<List<Long>>(emptyList())
    val samples: StateFlow<List<Long>> = _samples.asStateFlow()

    fun add(bytesPerSecond: Long) = _samples.update { (it + bytesPerSecond.coerceAtLeast(0)).takeLast(SIZE) }

    companion object {
        const val STEP_MS = 2_000L
        const val SIZE = 1_800 // one hour
    }
}
