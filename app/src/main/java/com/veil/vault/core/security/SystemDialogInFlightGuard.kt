package com.veil.vault.core.security

import javax.inject.Inject
import javax.inject.Singleton

/**
 * Bounded guard preventing `ProcessLifecycleOwner.ON_STOP` from prematurely
 * invalidating a private UI session while an explicit OS consent dialog
 * (e.g., `VpnService.prepare()` or Photo Picker) is temporarily on screen.
 *
 * Automatically expires after [MAX_IN_FLIGHT_MS] so normal backgrounding
 * via Home or Recents is never bypassed.
 */
@Singleton
class SystemDialogInFlightGuard @Inject constructor(
    private val timeProvider: TimeProvider
) {
    @Volatile
    private var startedAtElapsedMs: Long = 0L

    @Volatile
    private var inFlight: Boolean = false

    fun markSystemDialogLaunched() {
        startedAtElapsedMs = timeProvider.elapsedRealtimeMs()
        inFlight = true
    }

    fun clear() {
        inFlight = false
        startedAtElapsedMs = 0L
    }

    fun shouldDeferBackgroundLock(): Boolean {
        if (!inFlight) return false
        val elapsed = timeProvider.elapsedRealtimeMs() - startedAtElapsedMs
        return elapsed in 0..MAX_IN_FLIGHT_MS
    }

    companion object {
        private const val MAX_IN_FLIGHT_MS = 30_000L
    }
}
