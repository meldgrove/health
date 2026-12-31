package io.github.meldgrove.health.samples

import android.app.Activity
import android.health.connect.HealthConnectException
import android.health.connect.HealthConnectManager
import android.health.connect.InsertRecordsResponse
import android.health.connect.TimeInstantRangeFilter
import android.health.connect.datatypes.ActiveCaloriesBurnedRecord
import android.health.connect.datatypes.BloodPressureRecord
import android.health.connect.datatypes.BloodPressureRecord.BloodPressureMeasurementLocation
import android.health.connect.datatypes.BloodPressureRecord.BodyPosition
import android.health.connect.datatypes.BodyFatRecord
import android.health.connect.datatypes.Device
import android.health.connect.datatypes.DistanceRecord
import android.health.connect.datatypes.ElevationGainedRecord
import android.health.connect.datatypes.ExerciseSessionRecord
import android.health.connect.datatypes.ExerciseSessionType
import android.health.connect.datatypes.HeartRateRecord
import android.health.connect.datatypes.HeartRateVariabilityRmssdRecord
import android.health.connect.datatypes.Metadata
import android.health.connect.datatypes.MindfulnessSessionRecord
import android.health.connect.datatypes.OxygenSaturationRecord
import android.health.connect.datatypes.PowerRecord
import android.health.connect.datatypes.Record
import android.health.connect.datatypes.RespiratoryRateRecord
import android.health.connect.datatypes.RestingHeartRateRecord
import android.health.connect.datatypes.SkinTemperatureRecord
import android.health.connect.datatypes.SleepSessionRecord
import android.health.connect.datatypes.SleepSessionRecord.StageType
import android.health.connect.datatypes.SpeedRecord
import android.health.connect.datatypes.StepsCadenceRecord
import android.health.connect.datatypes.StepsRecord
import android.health.connect.datatypes.TotalCaloriesBurnedRecord
import android.health.connect.datatypes.Vo2MaxRecord
import android.health.connect.datatypes.Vo2MaxRecord.Vo2MaxMeasurementMethod
import android.health.connect.datatypes.WeightRecord
import android.health.connect.datatypes.units.Energy
import android.health.connect.datatypes.units.Length
import android.health.connect.datatypes.units.Mass
import android.health.connect.datatypes.units.Percentage
import android.health.connect.datatypes.units.Power
import android.health.connect.datatypes.units.Pressure
import android.health.connect.datatypes.units.Temperature
import android.health.connect.datatypes.units.TemperatureDelta
import android.health.connect.datatypes.units.Velocity
import android.os.Bundle
import android.os.OutcomeReceiver
import android.util.Log
import android.widget.TextView
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.sin
import kotlin.random.Random

/**
 * Fills Health Connect with 60 days of invented data up to now. Started again,
 * it writes the same records with the same ids, as Gadgetbridge does.
 *
 * `am start … --ez delete true` deletes them all, `--ei days 400` writes more, and
 * `--es today short`, `usual` or `missing` makes today differ from usual, or
 * not, or leaves the device unworn.
 */
class SamplesActivity : Activity() {
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        status = TextView(this).apply { text = "Writing …"; textSize = 20f; setPadding(48, 240, 48, 48) }
        setContentView(status)
        if (intent.getBooleanExtra("delete", false)) return delete()
        val today = LocalDate.now()
        write((0L..intent.getIntExtra("days", 60)).flatMap { records(today.minusDays(it)) }.chunked(500), 0)
    }

    private fun write(chunks: List<List<Record>>, done: Int) {
        if (chunks.isEmpty()) return show("Done: $done records")
        getSystemService(HealthConnectManager::class.java).insertRecords(
            chunks.first(), mainExecutor,
            object : OutcomeReceiver<InsertRecordsResponse, HealthConnectException> {
                override fun onResult(result: InsertRecordsResponse) = write(chunks.drop(1), done + result.records.size)
                override fun onError(error: HealthConnectException) = show("Failed: ${error.message}")
            },
        )
    }

    private fun delete() {
        val all = TimeInstantRangeFilter.Builder().setStartTime(Instant.EPOCH).setEndTime(Instant.now().plusSeconds(86_400)).build()
        for (type in TYPES) getSystemService(HealthConnectManager::class.java).deleteRecords(
            type, all, mainExecutor,
            object : OutcomeReceiver<Void?, HealthConnectException> {
                override fun onResult(result: Void?) = show("Deleted: ${type.simpleName}")
                override fun onError(error: HealthConnectException) = show("Failed: ${error.message}")
            },
        )
    }

    private fun show(text: String) {
        status.text = text
        Log.i("Samples", text)
    }

    private fun records(day: LocalDate): List<Record> {
        val kind = if (day == LocalDate.now()) intent.getStringExtra("today") else null
        val short = kind == "short"
        val random = if (kind == "usual") Middle else Random(day.toEpochDay())
        val midnight = day.atStartOfDay(ZoneId.systemDefault()).toInstant()
        fun at(minutes: Int): Instant = midnight + Duration.ofMinutes(minutes.toLong())
        fun meta(type: String, at: Instant, device: Device? = STRAP, manual: Boolean = false) = Metadata.Builder().setClientRecordId("sample-$type-${at.epochSecond}").apply {
            if (device != null) setDevice(device)
            if (manual) setRecordingMethod(Metadata.RECORDING_METHOD_MANUAL_ENTRY)
        }.build()

        val now = Instant.now()
        val rows = day.until(LocalDate.now(), ChronoUnit.DAYS) % 3 == 0L
        val runs = day.until(LocalDate.now(), ChronoUnit.DAYS) % 5 == 1L
        fun MutableList<Record>.addPast(end: Instant, record: () -> Record) { if (end <= now) add(record()) }

        return buildList {
            // Four days ago the device was not worn.
            if (day != LocalDate.now().minusDays(4) && kind != "missing") {
                // Sleep from 23:00 the evening before, in cycles of light, deep, light, REM.
                val start = at(-60 + random.nextInt(40))
                var end = start
                val stages = buildList {
                    repeat(if (short) 4 else 5) { cycle ->
                        listOf(
                            StageType.STAGE_TYPE_SLEEPING_LIGHT to 30 + random.nextInt(15),
                            StageType.STAGE_TYPE_SLEEPING_DEEP to 30 - cycle * 5 + random.nextInt(6),
                            StageType.STAGE_TYPE_SLEEPING_LIGHT to 10 + random.nextInt(10),
                            StageType.STAGE_TYPE_SLEEPING_REM to 8 + cycle * 5 + random.nextInt(6),
                            StageType.STAGE_TYPE_AWAKE to 1 + random.nextInt(4),
                        ).forEach { (type, minutes) ->
                            val from = end
                            end = from + Duration.ofMinutes(minutes.toLong())
                            add(SleepSessionRecord.Stage(from, end, type))
                        }
                    }
                }
                add(SleepSessionRecord.Builder(meta("sleep", start), start, end).setStages(stages).build())
                repeat(8) { add(HeartRateVariabilityRmssdRecord.Builder(meta("hrv", at(it * 45)), at(it * 45), (if (short) 25.0 else 35.0) + random.nextInt(30)).build()) }
                for (it in 0..5) {
                    val time = at(it * 60)
                    add(RespiratoryRateRecord.Builder(meta("breathing", time), time, 14 + random.nextInt(20) / 10.0).build())
                    add(OxygenSaturationRecord.Builder(meta("oxygen", time), time, Percentage.fromValue(95.0 + random.nextInt(4))).build())
                }
                // Warmer by day than by night, and a warm night two days ago.
                val warmer = if (day == LocalDate.now().minusDays(2)) .8 else random.nextInt(5) / 10.0 - .2
                val skin = (0 until 1440 step 30).map(::at).filter { it <= now }.map {
                    SkinTemperatureRecord.Delta(TemperatureDelta.fromCelsius(if (it <= end) 1 + warmer else 2.5), it)
                }
                if (skin.isNotEmpty()) add(
                    SkinTemperatureRecord.Builder(meta("skin", at(0)), at(0), skin.last().time + Duration.ofSeconds(1)).setBaseline(Temperature.fromCelsius(33.0)).setDeltas(skin).build(),
                )
                addPast(at(421)) { Vo2MaxRecord.Builder(meta("vo2", at(421)), at(421), Vo2MaxMeasurementMethod.MEASUREMENT_METHOD_HEART_RATE_RATIO, 43 + (60 - day.until(LocalDate.now(), ChronoUnit.DAYS)) / 30.0).build() }
                add(RestingHeartRateRecord.Builder(meta("rhr", at(420)), at(420), (if (short) 60L else 50L) + random.nextInt(8)).build())

                // Calm at night, 32 minutes of rowing at 12:10 on some days, livelier otherwise. A reading per minute.
                val beats = (0 until 1440).filter { at(it) <= now }.map {
                    val wave = sin(it / 37.0 + day.dayOfYear) + sin(it / 11.0)
                    val bpm = when {
                        it < Duration.between(midnight, end).toMinutes() -> 53 + 2 * wave
                        rows && it in 730..761 -> 112 + minOf(it - 730, 12) * 3 + 4 * wave
                        runs && it in 1080..1114 -> 128 + minOf(it - 1080, 10) * 2 + 4 * wave
                        else -> 74 + 6 * wave
                    }
                    HeartRateRecord.HeartRateSample(bpm.toLong() + random.nextInt(4), at(it))
                }
                if (beats.isNotEmpty()) add(HeartRateRecord.Builder(meta("hr", at(0)), at(0), minOf(at(1439), now), beats).build())
                for (hour in 7..21) addPast(at(hour * 60 + 20)) { StepsRecord.Builder(meta("steps", at(hour * 60)), at(hour * 60), at(hour * 60 + 20), 100L + random.nextInt(900)).build() }
            }

            addPast(at(430)) { WeightRecord.Builder(meta("weight", at(430)), at(430), Mass.fromGrams(75_000.0 + random.nextInt(1500))).build() }
            addPast(at(430)) { BodyFatRecord.Builder(meta("fat", at(430)), at(430), Percentage.fromValue(18 + random.nextInt(20) / 10.0)).build() }
            // Twice in the morning every other day.
            if (day.toEpochDay() % 2 == 0L) for (it in listOf(425, 427)) addPast(at(it)) {
                BloodPressureRecord.Builder(
                    meta("pressure", at(it)), at(it), BloodPressureMeasurementLocation.BLOOD_PRESSURE_MEASUREMENT_LOCATION_LEFT_UPPER_ARM,
                    Pressure.fromMillimetersOfMercury(116.0 + random.nextInt(12)), Pressure.fromMillimetersOfMercury(74.0 + random.nextInt(8)), BodyPosition.BODY_POSITION_SITTING_DOWN,
                ).build()
            }
            if (day.toEpochDay() % 3 != 0L) addPast(at(492)) {
                MindfulnessSessionRecord.Builder(meta("mindful", at(480)), at(480), at(492), MindfulnessSessionRecord.MINDFULNESS_SESSION_TYPE_MEDITATION).build()
            }
            if (rows) addPast(at(762)) {
                ExerciseSessionRecord.Builder(meta("rowing", at(730), ROWER), at(730), at(762), ExerciseSessionType.EXERCISE_SESSION_TYPE_ROWING_MACHINE).build()
            }
            if (rows) addPast(at(762)) { DistanceRecord.Builder(meta("rowed", at(730), ROWER), at(730), at(762), Length.fromMeters(7000.0 + random.nextInt(500))).build() }
            if (rows) addPast(at(762)) { ActiveCaloriesBurnedRecord.Builder(meta("active", at(730), ROWER), at(730), at(762), Energy.fromCalories(355_000.0)).build() }
            if (rows) addPast(at(762)) {
                PowerRecord.Builder(meta("power", at(730), ROWER), at(730), at(762), (0 until 32 * 60 step 5).map {
                    PowerRecord.PowerRecordSample(Power.fromWatts(150 + 15 * sin(it / 90.0) + random.nextInt(12)), at(730) + Duration.ofSeconds(it.toLong()))
                }).build()
            }
            // The band recorded the rowing too, and a chest strap measured the heart rate.
            if (rows) addPast(at(765)) {
                ExerciseSessionRecord.Builder(meta("rowing-band", at(727)), at(727), at(765), ExerciseSessionType.EXERCISE_SESSION_TYPE_ROWING_MACHINE).setTitle("Rudern").build()
            }
            if (rows) addPast(at(765)) { ActiveCaloriesBurnedRecord.Builder(meta("active-band", at(727)), at(727), at(765), Energy.fromCalories(290_000.0)).build() }
            if (rows) addPast(at(762)) {
                HeartRateRecord.Builder(meta("hr-strap", at(730), CHEST), at(730), at(762), (2 until 32 * 60 step 5).map {
                    HeartRateRecord.HeartRateSample(114L + minOf(it / 60, 12) * 3 + random.nextInt(4), at(730) + Duration.ofSeconds(it.toLong()))
                }).build()
            }
            // Without a title and other values, so the app has to name them itself.
            if (day.toEpochDay() % 5 == 0L) addPast(at(1025)) {
                ExerciseSessionRecord.Builder(meta("intervals", at(1000)), at(1000), at(1025), ExerciseSessionType.EXERCISE_SESSION_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING).build()
            }
            if (day.toEpochDay() % 5 == 2L) addPast(at(1040)) {
                ExerciseSessionRecord.Builder(meta("swim", at(1000)), at(1000), at(1040), ExerciseSessionType.EXERCISE_SESSION_TYPE_SWIMMING_OPEN_WATER).build()
            }
            if (day.toEpochDay() % 5 == 3L) addPast(at(1050)) {
                ExerciseSessionRecord.Builder(meta("strength", at(1000)), at(1000), at(1050), ExerciseSessionType.EXERCISE_SESSION_TYPE_STRENGTH_TRAINING).setTitle("Krafttraining").build()
            }
            // As Gadgetbridge writes what it does not know.
            if (day.toEpochDay() % 5 == 1L) {
                addPast(at(1030)) { ExerciseSessionRecord.Builder(meta("unknown", at(1000)), at(1000), at(1030), ExerciseSessionType.EXERCISE_SESSION_TYPE_OTHER_WORKOUT).setTitle("Unknown activity").build() }
                addPast(at(1030)) { DistanceRecord.Builder(meta("went", at(1000)), at(1000), at(1030), Length.fromMeters(5000.0)).build() }
            }
            // A run on some evenings, named in another language as Gadgetbridge does. One is a manual entry, the next names no device.
            val typed = day.toEpochDay() % 2 == 0L
            if (runs) addPast(at(1115)) {
                ExerciseSessionRecord.Builder(meta("run", at(1080), null, typed), at(1080), at(1115), ExerciseSessionType.EXERCISE_SESSION_TYPE_RUNNING).setTitle("Laufen").build()
            }
            if (runs) addPast(at(1115)) {
                DistanceRecord.Builder(meta("ran", at(1080)), at(1080), at(1115), Length.fromMeters(6120.0)).build()
            }
            if (runs) addPast(at(1115)) {
                ElevationGainedRecord.Builder(meta("climbed", at(1080)), at(1080), at(1115), Length.fromMeters(48.0)).build()
            }
            if (runs) addPast(at(1115)) {
                TotalCaloriesBurnedRecord.Builder(meta("total", at(1080)), at(1080), at(1115), Energy.fromCalories(468_000.0)).build()
            }
            if (runs) addPast(at(1115)) {
                SpeedRecord.Builder(meta("speed", at(1080)), at(1080), at(1115), (0 until 35 * 60 step 5).map {
                    SpeedRecord.SpeedRecordSample(Velocity.fromMetersPerSecond(if (it in 900..960) 0.0 else 2.9 + .3 * sin(it / 120.0)), at(1080) + Duration.ofSeconds(it.toLong()))
                }).build()
            }
            if (runs) addPast(at(1115)) {
                StepsCadenceRecord.Builder(meta("cadence", at(1080)), at(1080), at(1115), (0 until 35).map {
                    StepsCadenceRecord.StepsCadenceRecordSample(160.0 + random.nextInt(9), at(1080 + it))
                }).build()
            }
        }
    }

    /** Always the middle, for a day on which nothing differs. */
    private object Middle : Random() {
        override fun nextBits(bitCount: Int) = 1 shl (bitCount - 1)
        override fun nextInt(until: Int) = until / 2
    }

    private companion object {
        val STRAP: Device = Device.Builder().setManufacturer("Amazfit").setModel("Helio Strap").setType(Device.DEVICE_TYPE_FITNESS_BAND).build()
        val ROWER: Device = Device.Builder().setManufacturer("Concept2").setModel("PM5").build()
        val CHEST: Device = Device.Builder().setManufacturer("Polar").setModel("H10").setType(Device.DEVICE_TYPE_CHEST_STRAP).build()

        val TYPES = listOf(
            SleepSessionRecord::class.java, HeartRateVariabilityRmssdRecord::class.java, RestingHeartRateRecord::class.java, HeartRateRecord::class.java,
            StepsRecord::class.java, WeightRecord::class.java, BodyFatRecord::class.java, ExerciseSessionRecord::class.java,
            RespiratoryRateRecord::class.java, OxygenSaturationRecord::class.java, SkinTemperatureRecord::class.java, Vo2MaxRecord::class.java,
            BloodPressureRecord::class.java, MindfulnessSessionRecord::class.java, DistanceRecord::class.java, ElevationGainedRecord::class.java,
            ActiveCaloriesBurnedRecord::class.java, TotalCaloriesBurnedRecord::class.java, SpeedRecord::class.java, PowerRecord::class.java, StepsCadenceRecord::class.java,
        )
    }
}
