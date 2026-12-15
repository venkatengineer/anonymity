package com.veil.vault.core.network.monitoring

import com.veil.vault.core.security.TimeProvider
import com.veil.vault.domain.model.EventSourceType
import com.veil.vault.domain.model.NetworkSecurityEventType
import com.veil.vault.domain.model.SecurityEventSeverity
import com.veil.vault.domain.repository.NetworkGuardianRepository
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Centralized Security Event Engine emitting factual, deduplicated events to the
 * encrypted Room database. Never manufactures synthetic threat alerts.
 */
@Singleton
class SecurityEventEngine @Inject constructor(
    private val repository: dagger.Lazy<NetworkGuardianRepository>,
    private val timeProvider: TimeProvider
) {
    private val recentEventTimes = HashMap<String, Long>()

    suspend fun emit(
        eventType: NetworkSecurityEventType,
        source: EventSourceType,
        referenceId: String?,
        referenceLabel: String,
        severity: SecurityEventSeverity,
        evidence: String,
        dedupWindowMs: Long = DEFAULT_DEDUP_WINDOW_MS
    ) {
        val now = timeProvider.elapsedRealtimeMs()
        val key = "${eventType.name}|${source.name}|${referenceId ?: referenceLabel}"
        synchronized(recentEventTimes) {
            val prev = recentEventTimes[key]
            if (prev != null && now - prev < dedupWindowMs) {
                return
            }
            recentEventTimes[key] = now
        }
        repository.get().recordEvent(
            eventType = eventType,
            source = source,
            referenceId = referenceId,
            referenceLabel = referenceLabel,
            severity = severity,
            supportingEvidence = evidence
        )
    }

    fun clearDedupCache() {
        synchronized(recentEventTimes) {
            recentEventTimes.clear()
        }
    }

    companion object {
        private const val DEFAULT_DEDUP_WINDOW_MS = 15_000L
    }
}
