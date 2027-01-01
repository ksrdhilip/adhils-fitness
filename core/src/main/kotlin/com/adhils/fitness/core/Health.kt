package com.adhils.fitness.core

import kotlinx.serialization.Serializable

/** Each metric has its own consent. Nothing here is inferred from another metric. */
enum class HealthMetric(val label: String, val unit: String) {
    STEPS("Steps", "steps"), ACTIVE_CALORIES("Active calories", "kcal"), HEART_RATE("Latest heart rate", "bpm"),
    RESTING_HEART_RATE("Resting heart rate", "bpm"), SLEEP("Sleep", "min")
}
/** Minutes per stage as reported by the source. A stage the source didn't report is null, not zero. */
@Serializable data class SleepStages(val awake: Int? = null, val light: Int? = null, val deep: Int? = null, val rem: Int? = null, val unspecified: Int? = null)
/** One reading for one local day. [value] is null when the source gave a record without that figure. */
@Serializable data class HealthReading(
    val metric: HealthMetric, val epochDay: Long, val value: Double?, val start: Long? = null, val end: Long? = null,
    /** Who wrote it, exactly as the platform reports it. Null means unknown, never "a watch". */
    val source: String? = null, val device: String? = null,
    /** True when a person typed it, false when the platform says it was recorded, null when it doesn't say. */
    val enteredByHand: Boolean? = null,
    val stages: SleepStages? = null, val importedAt: Long? = null
) {
    /** Entered in this app rather than imported. Imports never change these. */
    val manual: Boolean get() = importedAt == null
}
/** Per-profile. Not part of sync, backend requests or AI prompts. */
@Serializable data class HealthState(val consents: Map<HealthMetric, Long> = emptyMap(), val readings: List<HealthReading> = emptyList(), val lastReadAt: Long? = null)

object HealthLog {
    private const val KEEP_DAYS = 90
    private fun plausible(r: HealthReading): Boolean {
        val v = r.value
        if (v == null) return r.metric == HealthMetric.SLEEP && r.start != null && r.end != null && r.end > r.start
        return v.isFinite() && when (r.metric) {
            HealthMetric.STEPS -> v in 0.0..200_000.0
            HealthMetric.ACTIVE_CALORIES -> v in 0.0..20_000.0
            HealthMetric.HEART_RATE, HealthMetric.RESTING_HEART_RATE -> v in 20.0..260.0
            HealthMetric.SLEEP -> v in 0.0..1440.0
        }
    }
    /** Keeps imports for metrics that are still allowed. Manual entries are untouched, and "no data" never erases a reading. */
    fun merge(health: HealthState, imported: List<HealthReading>, today: Long, now: Long): HealthState {
        val fresh = imported.filter { it.metric in health.consents && plausible(it) }.map { it.copy(importedAt = now) }
        val replaced = fresh.map { it.metric to it.epochDay }.toSet()
        val kept = health.readings.filter { it.manual || ((it.metric to it.epochDay) !in replaced && it.epochDay > today - KEEP_DAYS) }
        return health.copy(readings = kept + fresh, lastReadAt = now)
    }
    /** Stops reading. Readings already on the phone stay until they are deleted separately. */
    fun revoke(health: HealthState, metric: HealthMetric) = health.copy(consents = health.consents - metric)
    fun deleteImported(health: HealthState) = health.copy(readings = health.readings.filter { it.manual }, lastReadAt = null)
    fun imported(health: HealthState, metric: HealthMetric, day: Long) = health.readings.firstOrNull { !it.manual && it.metric == metric && it.epochDay == day }

    /** Health data on a phone belongs to one person, so only one profile may read it. */
    fun otherOwner(store: ProfileStore, id: String): ProfileRecord? = store.profiles.firstOrNull { it.id != id && it.state.health.consents.isNotEmpty() }

    /** Length of the union of intervals, so overlapping records aren't counted twice. */
    fun unionMinutes(intervals: List<Pair<Long, Long>>): Int? {
        if (intervals.isEmpty()) return null
        var total = 0L; var from = 0L; var to = Long.MIN_VALUE
        for ((s, e) in intervals.filter { it.second > it.first }.sortedBy { it.first }) {
            if (s > to) { if (to > from) total += to - from; from = s; to = e } else to = maxOf(to, e)
        }
        if (to > from) total += to - from
        return (total / 60_000).toInt()
    }
}
