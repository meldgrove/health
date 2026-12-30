package io.github.meldgrove.health

import android.content.Context
import android.content.pm.PackageManager
import android.health.connect.HealthConnectException
import android.health.connect.HealthConnectManager
import android.health.connect.HealthPermissions
import android.health.connect.ReadRecordsRequestUsingFilters
import android.health.connect.ReadRecordsResponse
import android.health.connect.TimeInstantRangeFilter
import android.health.connect.changelog.ChangeLogTokenRequest
import android.health.connect.changelog.ChangeLogTokenResponse
import android.health.connect.changelog.ChangeLogsRequest
import android.health.connect.changelog.ChangeLogsResponse
import android.health.connect.datatypes.BodyFatRecord
import android.health.connect.datatypes.ExerciseSessionRecord
import android.health.connect.datatypes.ExerciseSessionType
import android.health.connect.datatypes.HeartRateRecord
import android.health.connect.datatypes.HeartRateVariabilityRmssdRecord
import android.health.connect.datatypes.InstantRecord
import android.health.connect.datatypes.RestingHeartRateRecord
import android.health.connect.datatypes.SleepSessionRecord
import android.health.connect.datatypes.SleepSessionRecord.StageType
import android.health.connect.datatypes.StepsRecord
import android.health.connect.datatypes.WeightRecord
import android.os.OutcomeReceiver
import io.github.meldgrove.health.core.Metric
import io.github.meldgrove.health.core.Record
import io.github.meldgrove.health.core.Sample
import io.github.meldgrove.health.core.Session
import io.github.meldgrove.health.core.SessionType
import io.github.meldgrove.health.core.Stage
import io.github.meldgrove.health.core.StageKind
import java.time.Instant
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.suspendCancellableCoroutine
import android.health.connect.datatypes.Record as PlatformRecord

/** Copies Health Connect into the [store], through Android itself without a library. */
class HealthConnect(private val context: Context, private val store: Store) {
    private val manager: HealthConnectManager? = context.getSystemService(HealthConnectManager::class.java)
    val available get() = manager != null

    fun allowed(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    /** Reads what is new, type by type. An error in one type does not stop the others. */
    suspend fun read(onChange: () -> Unit) {
        val manager = manager ?: return
        for (type in Type.entries) {
            if (!allowed(type.permission)) continue
            val before = store.progress(type.name)
            val history = allowed(HISTORY)
            try {
                val token = before?.token
                val next = if (token == null || (history && !before.history)) readAll(manager, type) else readChanges(manager, type, token)
                store.save(type.name, Progress(next, System.currentTimeMillis(), history, null))
            } catch (e: HealthConnectException) {
                store.save(type.name, Progress(before?.token, System.currentTimeMillis(), before?.history ?: false, reason(e)))
            } catch (e: SecurityException) {
                store.save(type.name, Progress(before?.token, System.currentTimeMillis(), before?.history ?: false, e.message))
            }
            onChange()
        }
    }

    /** The token comes first: what is written while reading then shows up as a change. */
    private suspend fun readAll(manager: HealthConnectManager, type: Type): String {
        val request = ChangeLogTokenRequest.Builder().addRecordType(type.record).build()
        val token = await<ChangeLogTokenResponse> { manager.getChangeLogToken(request, executor, it) }.token
        readRecords(manager, type, null)
        return token
    }

    private suspend fun readChanges(manager: HealthConnectManager, type: Type, from: String): String {
        var token = from
        do {
            val request = ChangeLogsRequest.Builder(token).setPageSize(type.pageSize).build()
            val changes = try {
                await<ChangeLogsResponse> { manager.getChangeLogs(request, executor, it) }
            } catch (e: HealthConnectException) {
                // A token is only valid for 30 days.
                if (e.errorCode == HealthConnectException.ERROR_INVALID_ARGUMENT) return readAll(manager, type)
                throw e
            }
            val lost = store.change(changes.deletedLogs.map { it.deletedRecordId }, changes.upsertedRecords.mapNotNull(::convert))
            for (time in lost) readRecords(manager, type, time)
            token = changes.nextChangesToken
        } while (changes.hasMorePages())
        return token
    }

    private suspend fun readRecords(manager: HealthConnectManager, type: Type, time: LongRange?) {
        var page = NO_PAGE
        do {
            val request = ReadRecordsRequestUsingFilters.Builder(type.record).setPageSize(type.pageSize)
            if (page != NO_PAGE) request.setPageToken(page)
            if (time != null) request.setTimeRangeFilter(
                TimeInstantRangeFilter.Builder().setStartTime(Instant.ofEpochMilli(time.first)).setEndTime(Instant.ofEpochMilli(time.last + 1)).build(),
            )
            val response = await<ReadRecordsResponse<out PlatformRecord>> { answer ->
                @Suppress("UNCHECKED_CAST")
                manager.readRecords(request.build() as ReadRecordsRequestUsingFilters<PlatformRecord>, executor, answer as OutcomeReceiver<ReadRecordsResponse<PlatformRecord>, HealthConnectException>)
            }
            store.put(response.records.mapNotNull(::convert))
            page = response.nextPageToken
        } while (page != NO_PAGE)
    }

    private val executor = Dispatchers.Default.asExecutor()

    private suspend fun <T : Any> await(call: (OutcomeReceiver<T, HealthConnectException>) -> Unit): T = suspendCancellableCoroutine { answer ->
        call(object : OutcomeReceiver<T, HealthConnectException> {
            override fun onResult(result: T) = answer.resume(result)
            override fun onError(error: HealthConnectException) = answer.resumeWithException(error)
        })
    }

    private fun reason(e: HealthConnectException) = when (e.errorCode) {
        HealthConnectException.ERROR_RATE_LIMIT_EXCEEDED -> "Health Connect allows no more reading for now. It continues later."
        HealthConnectException.ERROR_DATA_SYNC_IN_PROGRESS -> "Health Connect is busy with its own data. Try again later."
        else -> e.message ?: "Error ${e.errorCode}"
    }

    enum class Type(val title: String, val permission: String, val record: Class<out PlatformRecord>, val pageSize: Int = 1000) {
        SLEEP("Sleep", HealthPermissions.READ_SLEEP, SleepSessionRecord::class.java),
        HRV("HRV", HealthPermissions.READ_HEART_RATE_VARIABILITY, HeartRateVariabilityRmssdRecord::class.java),
        RESTING("Resting heart rate", HealthPermissions.READ_RESTING_HEART_RATE, RestingHeartRateRecord::class.java),
        STEPS("Steps", HealthPermissions.READ_STEPS, StepsRecord::class.java),
        WEIGHT("Weight", HealthPermissions.READ_WEIGHT, WeightRecord::class.java),
        BODY_FAT("Body fat", HealthPermissions.READ_BODY_FAT, BodyFatRecord::class.java),
        ACTIVITY("Activities", HealthPermissions.READ_EXERCISE, ExerciseSessionRecord::class.java),

        /** Last, because it has the most data, and in small pages: one record can hold a whole day. */
        HEART_RATE("Heart rate", HealthPermissions.READ_HEART_RATE, HeartRateRecord::class.java, 50),
    }

    companion object {
        private const val NO_PAGE = -1L
        const val HISTORY = HealthPermissions.READ_HEALTH_DATA_HISTORY
        const val BACKGROUND = HealthPermissions.READ_HEALTH_DATA_IN_BACKGROUND

        fun convert(record: PlatformRecord): Record? {
            val source = record.metadata.dataOrigin.packageName ?: return null
            val samples = when (record) {
                is StepsRecord -> listOf(Sample(Metric.STEPS, record.startTime.toEpochMilli(), record.endTime.toEpochMilli(), record.startZoneOffset.totalSeconds, record.count.toDouble()))
                is HeartRateRecord -> record.samples.map { one(Metric.HEART_RATE, it.time, record.startZoneOffset.totalSeconds, it.beatsPerMinute.toDouble()) }
                is RestingHeartRateRecord -> listOf(record.one(Metric.RESTING_HEART_RATE, record.beatsPerMinute.toDouble()))
                is HeartRateVariabilityRmssdRecord -> listOf(record.one(Metric.HRV, record.heartRateVariabilityMillis))
                is WeightRecord -> listOf(record.one(Metric.WEIGHT, record.weight.inGrams / 1000))
                is BodyFatRecord -> listOf(record.one(Metric.BODY_FAT, record.percentage.value))
                else -> emptyList()
            }
            val session = when (record) {
                is SleepSessionRecord -> Session(
                    SessionType.SLEEP, record.startTime.toEpochMilli(), record.endTime.toEpochMilli(), record.endZoneOffset.totalSeconds,
                    stages = record.stages.mapNotNull { stage -> kind(stage.type)?.let { Stage(it, stage.startTime.toEpochMilli(), stage.endTime.toEpochMilli()) } },
                )
                is ExerciseSessionRecord -> Session(
                    SessionType.ACTIVITY, record.startTime.toEpochMilli(), record.endTime.toEpochMilli(), record.startZoneOffset.totalSeconds,
                    title = record.title?.toString()?.takeIf { it.isNotBlank() } ?: exerciseName(record.exerciseType),
                )
                else -> null
            }
            // Zero means "not measured" for all of these.
            return Record(source, record.metadata.id, samples.filter { it.value > 0 }, listOfNotNull(session))
        }

        private fun InstantRecord.one(metric: Metric, value: Double) = one(metric, time, zoneOffset.totalSeconds, value)

        private fun one(metric: Metric, time: Instant, offset: Int, value: Double) = Sample(metric, time.toEpochMilli(), time.toEpochMilli(), offset, value)

        private fun kind(type: Int): StageKind? = when (type) {
            StageType.STAGE_TYPE_SLEEPING_DEEP -> StageKind.DEEP
            StageType.STAGE_TYPE_SLEEPING_REM -> StageKind.REM
            StageType.STAGE_TYPE_SLEEPING_LIGHT -> StageKind.LIGHT
            StageType.STAGE_TYPE_SLEEPING -> StageKind.ASLEEP
            StageType.STAGE_TYPE_AWAKE, StageType.STAGE_TYPE_AWAKE_IN_BED, StageType.STAGE_TYPE_AWAKE_OUT_OF_BED -> StageKind.AWAKE
            else -> null
        }

        private fun exerciseName(type: Int) = when (type) {
            ExerciseSessionType.EXERCISE_SESSION_TYPE_ROWING_MACHINE, ExerciseSessionType.EXERCISE_SESSION_TYPE_ROWING -> "Rowing"
            ExerciseSessionType.EXERCISE_SESSION_TYPE_STRENGTH_TRAINING, ExerciseSessionType.EXERCISE_SESSION_TYPE_WEIGHTLIFTING -> "Strength training"
            ExerciseSessionType.EXERCISE_SESSION_TYPE_WALKING -> "Walking"
            ExerciseSessionType.EXERCISE_SESSION_TYPE_RUNNING, ExerciseSessionType.EXERCISE_SESSION_TYPE_RUNNING_TREADMILL -> "Running"
            ExerciseSessionType.EXERCISE_SESSION_TYPE_BIKING, ExerciseSessionType.EXERCISE_SESSION_TYPE_BIKING_STATIONARY -> "Cycling"
            ExerciseSessionType.EXERCISE_SESSION_TYPE_HIKING -> "Hiking"
            ExerciseSessionType.EXERCISE_SESSION_TYPE_SWIMMING_POOL, ExerciseSessionType.EXERCISE_SESSION_TYPE_SWIMMING_OPEN_WATER -> "Swimming"
            ExerciseSessionType.EXERCISE_SESSION_TYPE_YOGA -> "Yoga"
            else -> "Activity"
        }
    }
}
