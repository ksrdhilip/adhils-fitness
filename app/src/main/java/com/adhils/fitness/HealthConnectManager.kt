package com.adhils.fitness

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.*
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import com.adhils.fitness.core.*
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Reads Health Connect, including what Samsung Health (Galaxy Watch) or Garmin Connect has written there.
 * Read-only. A metric that isn't there stays absent, and every reading keeps the app and device that reported it.
 */
class HealthConnectReader(private val context: Context, private val ask: (Set<String>, () -> Unit) -> Unit) : HealthSource {
    override val storeName = "Health Connect"
    private fun permission(metric: HealthMetric) = HealthPermission.getReadPermission(when (metric) {
        HealthMetric.STEPS -> StepsRecord::class
        HealthMetric.ACTIVE_CALORIES -> ActiveCaloriesBurnedRecord::class
        HealthMetric.HEART_RATE -> HeartRateRecord::class
        HealthMetric.RESTING_HEART_RATE -> RestingHeartRateRecord::class
        HealthMetric.SLEEP -> SleepSessionRecord::class
    })
    private fun client() = if (HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE) HealthConnectClient.getOrCreate(context) else null

    override fun request(metrics: Set<HealthMetric>, onResult: (Boolean) -> Unit) {
        val client = client() ?: return onResult(false)
        val needed = metrics.map(::permission).toSet()
        val scope = CoroutineScope(Dispatchers.Main)
        fun granted(then: (Boolean) -> Unit) { scope.launch { then(runCatching { client.permissionController.getGrantedPermissions() }.getOrDefault(emptySet()).containsAll(needed)) } }
        granted { already -> if (already) onResult(true) else ask(needed) { granted(onResult) } }
    }

    override suspend fun read(metrics: Set<HealthMetric>, epochDay: Long, dayStart: Long, now: Long): List<HealthReading> {
        val client = client() ?: return emptyList()
        val granted = client.permissionController.getGrantedPermissions()
        val today = TimeRangeFilter.between(Instant.ofEpochMilli(dayStart), Instant.ofEpochMilli(now))
        return metrics.filter { permission(it) in granted }.mapNotNull { metric ->
            when (metric) {
                // Aggregates remove overlap between apps using the priority the user set in Health Connect.
                HealthMetric.STEPS -> client.aggregate(AggregateRequest(setOf(StepsRecord.COUNT_TOTAL), today)).let { r ->
                    r[StepsRecord.COUNT_TOTAL]?.let { HealthReading(metric, epochDay, it.toDouble(), dayStart, now, names(r.dataOrigins)) }
                }
                HealthMetric.ACTIVE_CALORIES -> client.aggregate(AggregateRequest(setOf(ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL), today)).let { r ->
                    r[ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL]?.let { HealthReading(metric, epochDay, it.inKilocalories, dayStart, now, names(r.dataOrigins)) }
                }
                HealthMetric.HEART_RATE -> client.readRecords(ReadRecordsRequest(HeartRateRecord::class, today, ascendingOrder = false, pageSize = 20)).records
                    .flatMap { record -> record.samples.map { it to record.metadata } }.maxByOrNull { it.first.time }?.let { (sample, meta) ->
                        reading(metric, epochDay, sample.beatsPerMinute.toDouble(), sample.time, sample.time, meta)
                    }
                HealthMetric.RESTING_HEART_RATE -> client.readRecords(ReadRecordsRequest(RestingHeartRateRecord::class, today, ascendingOrder = false, pageSize = 1)).records
                    .firstOrNull()?.let { reading(metric, epochDay, it.beatsPerMinute.toDouble(), it.time, it.time, it.metadata) }
                HealthMetric.SLEEP -> {
                    val night = TimeRangeFilter.between(Instant.ofEpochMilli(dayStart - 6 * 3_600_000L), Instant.ofEpochMilli(now))
                    // One session from one app: two apps may describe the same night.
                    client.readRecords(ReadRecordsRequest(SleepSessionRecord::class, night)).records
                        .maxByOrNull { it.endTime.toEpochMilli() - it.startTime.toEpochMilli() }?.let { sleep(it, epochDay) }
                }
            }
        }
    }

    private fun sleep(session: SleepSessionRecord, epochDay: Long): HealthReading {
        fun minutes(vararg stages: Int) = HealthLog.unionMinutes(session.stages.filter { it.stage in stages }.map { it.startTime.toEpochMilli() to it.endTime.toEpochMilli() })
        // Without stages the session only says when it began and ended, which isn't time asleep.
        val asleep = minutes(SleepSessionRecord.STAGE_TYPE_SLEEPING, SleepSessionRecord.STAGE_TYPE_LIGHT, SleepSessionRecord.STAGE_TYPE_DEEP, SleepSessionRecord.STAGE_TYPE_REM)
        return reading(HealthMetric.SLEEP, epochDay, asleep?.toDouble(), session.startTime, session.endTime, session.metadata).copy(
            stages = if (session.stages.isEmpty()) null else SleepStages(
                minutes(SleepSessionRecord.STAGE_TYPE_AWAKE, SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED), minutes(SleepSessionRecord.STAGE_TYPE_LIGHT),
                minutes(SleepSessionRecord.STAGE_TYPE_DEEP), minutes(SleepSessionRecord.STAGE_TYPE_REM), minutes(SleepSessionRecord.STAGE_TYPE_SLEEPING)))
    }
    private fun reading(metric: HealthMetric, day: Long, value: Double?, start: Instant, end: Instant, meta: Metadata) = HealthReading(
        metric, day, value, start.toEpochMilli(), end.toEpochMilli(), names(setOf(meta.dataOrigin)),
        listOfNotNull(meta.device?.manufacturer, meta.device?.model).joinToString(" ").ifBlank { null },
        when (meta.recordingMethod) {
            Metadata.RECORDING_METHOD_MANUAL_ENTRY -> true
            Metadata.RECORDING_METHOD_ACTIVELY_RECORDED, Metadata.RECORDING_METHOD_AUTOMATICALLY_RECORDED -> false
            else -> null
        })
    /** The app's own label where Android lets us see it, otherwise its package name. */
    private fun names(origins: Set<DataOrigin>): String? = origins.map { it.packageName }.filter { it.isNotBlank() }.map { pkg ->
        runCatching { context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
    }.distinct().sorted().joinToString(", ").ifEmpty { null }
}
