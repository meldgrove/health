package io.github.meldgrove.health

import android.content.Context
import android.content.pm.PackageManager
import android.health.connect.HealthConnectException
import android.health.connect.HealthConnectManager
import android.health.connect.HealthPermissions
import android.health.connect.ReadRecordsRequestUsingFilters
import android.health.connect.ReadRecordsResponse
import android.health.connect.changelog.ChangeLogTokenRequest
import android.health.connect.changelog.ChangeLogTokenResponse
import android.health.connect.changelog.ChangeLogsRequest
import android.health.connect.changelog.ChangeLogsResponse
import android.health.connect.datatypes.ActiveCaloriesBurnedRecord
import android.health.connect.datatypes.BloodPressureRecord
import android.health.connect.datatypes.BodyFatRecord
import android.health.connect.datatypes.CyclingPedalingCadenceRecord
import android.health.connect.datatypes.DistanceRecord
import android.health.connect.datatypes.ElevationGainedRecord
import android.health.connect.datatypes.ExerciseSessionRecord
import android.health.connect.datatypes.ExerciseSessionType
import android.health.connect.datatypes.HeartRateRecord
import android.health.connect.datatypes.HeartRateVariabilityRmssdRecord
import android.health.connect.datatypes.InstantRecord
import android.health.connect.datatypes.IntervalRecord
import android.health.connect.datatypes.MindfulnessSessionRecord
import android.health.connect.datatypes.OxygenSaturationRecord
import android.health.connect.datatypes.PowerRecord
import android.health.connect.datatypes.RespiratoryRateRecord
import android.health.connect.datatypes.Record as PlatformRecord
import android.health.connect.datatypes.RestingHeartRateRecord
import android.health.connect.datatypes.SkinTemperatureRecord
import android.health.connect.datatypes.SleepSessionRecord
import android.health.connect.datatypes.SleepSessionRecord.StageType
import android.health.connect.datatypes.SpeedRecord
import android.health.connect.datatypes.StepsCadenceRecord
import android.health.connect.datatypes.StepsRecord
import android.health.connect.datatypes.TotalCaloriesBurnedRecord
import android.health.connect.datatypes.Vo2MaxRecord
import android.health.connect.datatypes.WeightRecord
import android.os.OutcomeReceiver
import io.github.meldgrove.health.core.Metric
import io.github.meldgrove.health.core.Record
import io.github.meldgrove.health.core.Sample
import io.github.meldgrove.health.core.Session
import io.github.meldgrove.health.core.SessionType
import io.github.meldgrove.health.core.Sport
import io.github.meldgrove.health.core.Stage
import io.github.meldgrove.health.core.StageKind
import java.time.Instant
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.suspendCancellableCoroutine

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
                // Versions before the workout details did not store the sport of an activity.
                val incomplete = type == Type.ACTIVITY && store.delivered(Metric.SPORT).isEmpty()
                val next = if (before?.token == null) readAll(manager, type) else readChanges(manager, type, before.token).also {
                    // After the changes, because only they tell what was deleted.
                    if (incomplete || (history && !before.history)) readRecords(manager, type)
                }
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
        readRecords(manager, type)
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
            // Deletions first: a record deleted and written again under its id is in both lists.
            store.gone(changes.deletedLogs.map { it.deletedRecordId })
            store.put(changes.upsertedRecords.mapNotNull(::convert))
            token = changes.nextChangesToken
        } while (changes.hasMorePages())
        return token
    }

    private suspend fun readRecords(manager: HealthConnectManager, type: Type) {
        var page = NO_PAGE
        do {
            val request = ReadRecordsRequestUsingFilters.Builder(type.record).setPageSize(type.pageSize)
            if (page != NO_PAGE) request.setPageToken(page)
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

    /** Each delivers a [metric] or a [session]; blood pressure delivers two metrics and is counted by the first. */
    enum class Type(
        val title: String, val permission: String, val record: Class<out PlatformRecord>,
        val metric: Metric? = null, val session: SessionType? = null, val pageSize: Int = 1000,
    ) {
        SLEEP("Sleep", HealthPermissions.READ_SLEEP, SleepSessionRecord::class.java, session = SessionType.SLEEP),
        HRV("HRV", HealthPermissions.READ_HEART_RATE_VARIABILITY, HeartRateVariabilityRmssdRecord::class.java, Metric.HRV),
        RESTING("Resting heart rate", HealthPermissions.READ_RESTING_HEART_RATE, RestingHeartRateRecord::class.java, Metric.RESTING_HEART_RATE),
        BREATHING("Breathing rate", HealthPermissions.READ_RESPIRATORY_RATE, RespiratoryRateRecord::class.java, Metric.RESPIRATORY_RATE),
        OXYGEN("Blood oxygen", HealthPermissions.READ_OXYGEN_SATURATION, OxygenSaturationRecord::class.java, Metric.OXYGEN_SATURATION),
        SKIN("Skin temperature", HealthPermissions.READ_SKIN_TEMPERATURE, SkinTemperatureRecord::class.java, Metric.SKIN_TEMPERATURE, pageSize = 50),
        VO2_MAX("VO₂ max", HealthPermissions.READ_VO2_MAX, Vo2MaxRecord::class.java, Metric.VO2_MAX),
        BLOOD_PRESSURE("Blood pressure", HealthPermissions.READ_BLOOD_PRESSURE, BloodPressureRecord::class.java, Metric.SYSTOLIC),
        STEPS("Steps", HealthPermissions.READ_STEPS, StepsRecord::class.java, Metric.STEPS),
        MINDFULNESS("Mindfulness", HealthPermissions.READ_MINDFULNESS, MindfulnessSessionRecord::class.java, session = SessionType.MINDFULNESS),
        WEIGHT("Weight", HealthPermissions.READ_WEIGHT, WeightRecord::class.java, Metric.WEIGHT),
        BODY_FAT("Body fat", HealthPermissions.READ_BODY_FAT, BodyFatRecord::class.java, Metric.BODY_FAT),
        ACTIVITY("Activities", HealthPermissions.READ_EXERCISE, ExerciseSessionRecord::class.java, session = SessionType.ACTIVITY),
        DISTANCE("Distance", HealthPermissions.READ_DISTANCE, DistanceRecord::class.java, Metric.DISTANCE),
        ELEVATION("Elevation gained", HealthPermissions.READ_ELEVATION_GAINED, ElevationGainedRecord::class.java, Metric.ELEVATION_GAINED),
        ACTIVE_CALORIES("Active calories", HealthPermissions.READ_ACTIVE_CALORIES_BURNED, ActiveCaloriesBurnedRecord::class.java, Metric.ACTIVE_CALORIES),
        TOTAL_CALORIES("Total calories", HealthPermissions.READ_TOTAL_CALORIES_BURNED, TotalCaloriesBurnedRecord::class.java, Metric.TOTAL_CALORIES),

        // Last, because they have the most data, and in small pages: one record can hold a whole day.
        SPEED("Speed", HealthPermissions.READ_SPEED, SpeedRecord::class.java, Metric.SPEED, pageSize = 50),
        POWER("Power", HealthPermissions.READ_POWER, PowerRecord::class.java, Metric.POWER, pageSize = 50),
        CYCLING_CADENCE("Cycling cadence", HealthPermissions.READ_EXERCISE, CyclingPedalingCadenceRecord::class.java, Metric.CYCLING_CADENCE, pageSize = 50),
        STEP_CADENCE("Step cadence", HealthPermissions.READ_STEPS, StepsCadenceRecord::class.java, Metric.STEP_CADENCE, pageSize = 50),
        HEART_RATE("Heart rate", HealthPermissions.READ_HEART_RATE, HeartRateRecord::class.java, Metric.HEART_RATE, pageSize = 50),
    }

    companion object {
        private const val NO_PAGE = -1L
        const val HISTORY = HealthPermissions.READ_HEALTH_DATA_HISTORY
        const val BACKGROUND = HealthPermissions.READ_HEALTH_DATA_IN_BACKGROUND

        fun convert(record: PlatformRecord): Record? {
            val source = record.metadata.dataOrigin.packageName ?: return null
            val samples = when (record) {
                is StepsRecord -> listOf(record.whole(Metric.STEPS, record.count.toDouble()))
                is HeartRateRecord -> record.samples.map { one(Metric.HEART_RATE, it.time, record.startZoneOffset.totalSeconds, it.beatsPerMinute.toDouble()) }
                is RestingHeartRateRecord -> listOf(record.one(Metric.RESTING_HEART_RATE, record.beatsPerMinute.toDouble()))
                is HeartRateVariabilityRmssdRecord -> listOf(record.one(Metric.HRV, record.heartRateVariabilityMillis))
                is WeightRecord -> listOf(record.one(Metric.WEIGHT, record.weight.inGrams / 1000))
                is BodyFatRecord -> listOf(record.one(Metric.BODY_FAT, record.percentage.value))
                is RespiratoryRateRecord -> listOf(record.one(Metric.RESPIRATORY_RATE, record.rate))
                is OxygenSaturationRecord -> listOf(record.one(Metric.OXYGEN_SATURATION, record.percentage.value))
                // Without the temperature they start from, the differences say nothing.
                is SkinTemperatureRecord -> record.baseline?.let { baseline ->
                    record.deltas.map { one(Metric.SKIN_TEMPERATURE, it.time, record.startZoneOffset.totalSeconds, baseline.inCelsius + it.delta.inCelsius) }
                }.orEmpty()
                is Vo2MaxRecord -> listOf(record.one(Metric.VO2_MAX, record.vo2MillilitersPerMinuteKilogram))
                is BloodPressureRecord -> listOf(
                    record.one(Metric.SYSTOLIC, record.systolic.inMillimetersOfMercury), record.one(Metric.DIASTOLIC, record.diastolic.inMillimetersOfMercury),
                )
                is DistanceRecord -> listOf(record.whole(Metric.DISTANCE, record.distance.inMeters))
                is ElevationGainedRecord -> listOf(record.whole(Metric.ELEVATION_GAINED, record.elevation.inMeters))
                is ActiveCaloriesBurnedRecord -> listOf(record.whole(Metric.ACTIVE_CALORIES, record.energy.inCalories / 1000))
                is TotalCaloriesBurnedRecord -> listOf(record.whole(Metric.TOTAL_CALORIES, record.energy.inCalories / 1000))
                is SpeedRecord -> record.samples.map { one(Metric.SPEED, it.time, record.startZoneOffset.totalSeconds, it.speed.inMetersPerSecond) }
                is PowerRecord -> record.samples.map { one(Metric.POWER, it.time, record.startZoneOffset.totalSeconds, it.power.inWatts) }
                is CyclingPedalingCadenceRecord -> record.samples.map { one(Metric.CYCLING_CADENCE, it.time, record.startZoneOffset.totalSeconds, it.revolutionsPerMinute) }
                is StepsCadenceRecord -> record.samples.map { one(Metric.STEP_CADENCE, it.time, record.startZoneOffset.totalSeconds, it.rate) }
                is ExerciseSessionRecord -> listOf(record.whole(Metric.SPORT, sport(record.exerciseType).id.toDouble()))
                else -> emptyList()
            }
            val session = when (record) {
                is SleepSessionRecord -> Session(
                    SessionType.SLEEP, record.startTime.toEpochMilli(), record.endTime.toEpochMilli(), record.endZoneOffset.totalSeconds,
                    stages = record.stages.mapNotNull { stage -> kind(stage.type)?.let { Stage(it, stage.startTime.toEpochMilli(), stage.endTime.toEpochMilli()) } },
                )
                is ExerciseSessionRecord -> Session(
                    SessionType.ACTIVITY, record.startTime.toEpochMilli(), record.endTime.toEpochMilli(), record.startZoneOffset.totalSeconds,
                    title = record.title?.toString()?.takeIf { it.isNotBlank() } ?: sport(record.exerciseType).title,
                )
                is MindfulnessSessionRecord -> Session(
                    SessionType.MINDFULNESS, record.startTime.toEpochMilli(), record.endTime.toEpochMilli(), record.startZoneOffset.totalSeconds,
                    title = record.title?.toString().orEmpty(),
                )
                else -> null
            }
            return Record(source, record.metadata.id, samples.filter { it.value > 0 || it.metric in ZERO_COUNTS }, listOfNotNull(session))
        }

        /**
         * Standing still is a value. For everything else, zero means "not measured", and
         * for cadence a break, which its average leaves out as sports devices do.
         */
        private val ZERO_COUNTS = setOf(Metric.SPEED, Metric.POWER, Metric.SPORT)

        private fun IntervalRecord.whole(metric: Metric, value: Double) =
            Sample(metric, startTime.toEpochMilli(), endTime.toEpochMilli(), startZoneOffset.totalSeconds, value)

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

        private fun sport(type: Int): Sport = when (type) {
            ExerciseSessionType.EXERCISE_SESSION_TYPE_ROWING_MACHINE, ExerciseSessionType.EXERCISE_SESSION_TYPE_ROWING -> Sport.ROWING
            ExerciseSessionType.EXERCISE_SESSION_TYPE_STRENGTH_TRAINING, ExerciseSessionType.EXERCISE_SESSION_TYPE_WEIGHTLIFTING -> Sport.STRENGTH
            ExerciseSessionType.EXERCISE_SESSION_TYPE_WALKING -> Sport.WALKING
            ExerciseSessionType.EXERCISE_SESSION_TYPE_RUNNING, ExerciseSessionType.EXERCISE_SESSION_TYPE_RUNNING_TREADMILL -> Sport.RUNNING
            ExerciseSessionType.EXERCISE_SESSION_TYPE_BIKING, ExerciseSessionType.EXERCISE_SESSION_TYPE_BIKING_STATIONARY -> Sport.CYCLING
            ExerciseSessionType.EXERCISE_SESSION_TYPE_HIKING -> Sport.HIKING
            ExerciseSessionType.EXERCISE_SESSION_TYPE_SWIMMING_POOL, ExerciseSessionType.EXERCISE_SESSION_TYPE_SWIMMING_OPEN_WATER -> Sport.SWIMMING
            ExerciseSessionType.EXERCISE_SESSION_TYPE_YOGA -> Sport.YOGA
            else -> Sport.OTHER
        }
    }
}
