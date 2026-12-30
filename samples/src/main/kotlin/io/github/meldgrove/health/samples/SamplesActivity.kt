package io.github.meldgrove.health.samples

import android.app.Activity
import android.health.connect.HealthConnectException
import android.health.connect.HealthConnectManager
import android.health.connect.InsertRecordsResponse
import android.health.connect.TimeInstantRangeFilter
import android.health.connect.datatypes.BodyFatRecord
import android.health.connect.datatypes.ExerciseSessionRecord
import android.health.connect.datatypes.ExerciseSessionType
import android.health.connect.datatypes.HeartRateRecord
import android.health.connect.datatypes.HeartRateVariabilityRmssdRecord
import android.health.connect.datatypes.Metadata
import android.health.connect.datatypes.Record
import android.health.connect.datatypes.RestingHeartRateRecord
import android.health.connect.datatypes.SleepSessionRecord
import android.health.connect.datatypes.SleepSessionRecord.StageType
import android.health.connect.datatypes.StepsRecord
import android.health.connect.datatypes.WeightRecord
import android.health.connect.datatypes.units.Mass
import android.health.connect.datatypes.units.Percentage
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
 * `am start … --ez delete true` deletes them all.
 */
class SamplesActivity : Activity() {
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        status = TextView(this).apply { text = "Writing …"; textSize = 20f; setPadding(48, 240, 48, 48) }
        setContentView(status)
        if (intent.getBooleanExtra("delete", false)) return delete()
        val today = LocalDate.now()
        write((0L..60L).flatMap { records(today.minusDays(it)) }.chunked(500), 0)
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
        val random = Random(day.toEpochDay())
        val midnight = day.atStartOfDay(ZoneId.systemDefault()).toInstant()
        fun at(minutes: Int): Instant = midnight + Duration.ofMinutes(minutes.toLong())
        fun meta(type: String, at: Instant) = Metadata.Builder().setClientRecordId("sample-$type-${at.epochSecond}").build()

        val now = Instant.now()
        val rows = day.until(LocalDate.now(), ChronoUnit.DAYS) % 3 == 0L
        fun MutableList<Record>.addPast(end: Instant, record: () -> Record) { if (end <= now) add(record()) }

        return buildList {
            // Four days ago the device was not worn.
            if (day != LocalDate.now().minusDays(4)) {
                // Sleep from 23:00 the evening before, in cycles of light, deep, light, REM.
                val start = at(-60 + random.nextInt(40))
                var end = start
                val stages = buildList {
                    repeat(5) { cycle ->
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
                repeat(8) { add(HeartRateVariabilityRmssdRecord.Builder(meta("hrv", at(it * 45)), at(it * 45), 35.0 + random.nextInt(30)).build()) }
                add(RestingHeartRateRecord.Builder(meta("rhr", at(420)), at(420), 50L + random.nextInt(8)).build())

                // Calm at night, 32 minutes of rowing at 12:10 on some days, livelier otherwise. A reading per minute.
                val beats = (0 until 1440).filter { at(it) <= now }.map {
                    val wave = sin(it / 37.0 + day.dayOfYear) + sin(it / 11.0)
                    val bpm = when {
                        it < Duration.between(midnight, end).toMinutes() -> 53 + 2 * wave
                        rows && it in 730..761 -> 112 + minOf(it - 730, 12) * 3 + 4 * wave
                        else -> 74 + 6 * wave
                    }
                    HeartRateRecord.HeartRateSample(bpm.toLong() + random.nextInt(4), at(it))
                }
                if (beats.isNotEmpty()) add(HeartRateRecord.Builder(meta("hr", at(0)), at(0), minOf(at(1439), now), beats).build())
                for (hour in 7..21) addPast(at(hour * 60 + 20)) { StepsRecord.Builder(meta("steps", at(hour * 60)), at(hour * 60), at(hour * 60 + 20), 100L + random.nextInt(900)).build() }
            }

            addPast(at(430)) { WeightRecord.Builder(meta("weight", at(430)), at(430), Mass.fromGrams(75_000.0 + random.nextInt(1500))).build() }
            addPast(at(430)) { BodyFatRecord.Builder(meta("fat", at(430)), at(430), Percentage.fromValue(18 + random.nextInt(20) / 10.0)).build() }
            if (rows) addPast(at(762)) {
                ExerciseSessionRecord.Builder(meta("rowing", at(730)), at(730), at(762), ExerciseSessionType.EXERCISE_SESSION_TYPE_ROWING_MACHINE).build()
            }
        }
    }

    private companion object {
        val TYPES = listOf(
            SleepSessionRecord::class.java, HeartRateVariabilityRmssdRecord::class.java, RestingHeartRateRecord::class.java, HeartRateRecord::class.java,
            StepsRecord::class.java, WeightRecord::class.java, BodyFatRecord::class.java, ExerciseSessionRecord::class.java,
        )
    }
}
