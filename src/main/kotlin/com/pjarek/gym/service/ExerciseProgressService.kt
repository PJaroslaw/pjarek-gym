package com.pjarek.gym.service

import com.pjarek.gym.model.ExerciseEffort
import com.pjarek.gym.model.ExerciseLog
import com.pjarek.gym.model.ExerciseProgress
import com.pjarek.gym.model.ExerciseTrend
import com.pjarek.gym.model.ProgressRange
import com.pjarek.gym.model.RecordedSet
import com.pjarek.gym.model.SetLine
import com.pjarek.gym.model.Tracking
import com.pjarek.gym.model.TrendPoint
import com.pjarek.gym.model.clockLabel
import com.pjarek.gym.model.distanceLabel
import com.pjarek.gym.model.paceLabel
import com.pjarek.gym.model.progressDate
import com.pjarek.gym.model.progressWeight
import com.pjarek.gym.repository.ProgressRepository
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.UUID
import org.springframework.stereotype.Service

@Service
class ExerciseProgressService(private val repository: ProgressRepository, private val calendar: WorkoutCalendar) {
    private val pullups = setOf("Pullups", "Band_Assisted_Pull-Up", "Weighted_Pull_Ups")

    fun recent(owner: UUID, range: ProgressRange) =
        repository.recent(owner, calendar.boundary(range.start), calendar.boundary(range.today.plusDays(1)))

    fun report(owner: UUID, exercise: Map<String, Any?>, range: ProgressRange, unit: String): ExerciseProgress {
        val related = if (exercise["source_id"] in pullups) pullups else emptySet()
        val rows = repository.efforts(owner, exercise["id"] as Long, related)
        return exerciseProgress(if (related.isEmpty()) exercise["name"].toString() else "Pull-ups", rows, range, unit)
    }
}

private data class Comparison(val exercise: Long, val mode: Tracking, val band: String?, val reps: Int?)

internal fun exerciseProgress(name: String, rows: List<ExerciseEffort>, range: ProgressRange, unit: String): ExerciseProgress {
    val history = rows.filter { it.day in range.start..range.today }.groupBy { it.workout }.map { (workout, efforts) ->
        ExerciseLog(workout, efforts.first().title, efforts.first().day.progressDate(), efforts.map {
            SetLine(it.name, it.set.tracking, it.set.description(unit))
        })
    }.asReversed()
    val comparisons = rows.filter { it.set.reps != 0 }.groupBy {
        val mode = it.set.tracking
        Comparison(it.exerciseId, mode, it.set.band, it.set.reps.takeIf { mode == Tracking.ADDED || mode == Tracking.ASSISTED })
    }
    val trends = comparisons.flatMap { (key, efforts) ->
        val sessions = efforts.groupBy { it.workout }.values.map { session ->
            session.first() to session.map { it.set }
        }
        trendsFor(key, sessions, range, unit)
    }
    return ExerciseProgress(name, trends, history)
}

private fun RecordedSet.pace() = distance?.let { seconds!!.toBigDecimal().divide(it, 6, RoundingMode.HALF_UP) }

private fun RecordedSet.description(unit: String): String = when (tracking) {
    Tracking.WEIGHTED -> "$reps × ${progressWeight(kilograms!!, unit)}"
    Tracking.ADDED -> "$reps × +${progressWeight(kilograms!!, unit)}"
    Tracking.ASSISTED -> "$reps × ${progressWeight(assistanceKg!!, unit)} assistance"
    Tracking.BAND -> "$band · $reps reps"
    Tracking.BODYWEIGHT -> "$reps reps"
    Tracking.TIMED -> clockLabel(seconds!!)
    Tracking.CARDIO -> clockLabel(seconds!!) + (distance?.let { " · ${it.distanceLabel()} · ${paceLabel(pace()!!)}" } ?: "")
}

private fun trendsFor(key: Comparison, sessions: List<Pair<ExerciseEffort, List<RecordedSet>>>,
                      range: ProgressRange, unit: String): List<ExerciseTrend> = buildList {
    fun trend(metric: String, format: (BigDecimal) -> String, lower: Boolean = false,
              measure: (List<RecordedSet>) -> BigDecimal?) {
        val values = sessions.mapNotNull { (session, sets) -> measure(sets)?.let { session to it } }
        val visible = values.filter { it.first.day in range.start..range.today }
        if (visible.isEmpty()) return
        val (best, record) = if (lower) values.minBy { it.second } else values.maxBy { it.second }
        val min = visible.minOf { it.second }
        val span = visible.maxOf { it.second } - min
        val points = visible.mapIndexed { index, (row, value) ->
            val x = if (visible.size == 1) 36.0 else 4.0 + 64.0 * index / visible.lastIndex
            val y = if (span.signum() == 0) 18.0 else 4.0 + 28.0 * (value - min).toDouble() / span.toDouble()
            TrendPoint(row.workout, row.day.progressDate(), format(value), x, if (lower) y else 36.0 - y)
        }
        add(ExerciseTrend(best.name, metric, key.mode, points, format(record),
            "${best.day.progressDate()} ${best.day.year}", best.workout))
    }

    val weight = { kg: BigDecimal -> progressWeight(kg, unit) }
    val reps = { count: BigDecimal -> if (count == BigDecimal.ONE) "1 rep" else "$count reps" }
    val time = { seconds: BigDecimal -> clockLabel(seconds.longValueExact()) }
    when (key.mode) {
        Tracking.WEIGHTED -> {
            trend("Heaviest set", weight) { sets -> sets.maxOf { it.kilograms!! } }
            trend("Best reps", reps) { sets -> sets.maxOf { it.reps!! }.toBigDecimal() }
            trend("Volume", weight) { sets -> sets.sumOf { it.kilograms!! * it.reps!!.toBigDecimal() } }
            trend("Estimated 1RM", weight) { sets ->
                sets.filter { it.reps!! <= 10 }.maxOfOrNull {
                    if (it.reps == 1) it.kilograms!! else
                        (it.kilograms!! * (30 + it.reps!!).toBigDecimal()).divide(30.toBigDecimal(), 6, RoundingMode.HALF_UP)
                }
            }
        }
        Tracking.BODYWEIGHT -> {
            trend("Best set", reps) { sets -> sets.maxOf { it.reps!! }.toBigDecimal() }
            trend("Total reps", reps) { sets -> sets.sumOf { it.reps!!.toLong() }.toBigDecimal() }
        }
        Tracking.BAND -> trend("${key.band} · Best set", reps) { sets -> sets.maxOf { it.reps!! }.toBigDecimal() }
        Tracking.ADDED -> trend("Added for ${key.reps} reps", { "+" + weight(it) }) { sets -> sets.maxOf { it.kilograms!! } }
        Tracking.ASSISTED -> trend("Help for ${key.reps} reps", weight, lower = true) { sets -> sets.minOf { it.assistanceKg!! } }
        Tracking.TIMED, Tracking.CARDIO -> {
            if (key.mode == Tracking.CARDIO) {
                trend("Fastest pace", ::paceLabel, lower = true) { sets -> sets.mapNotNull { it.pace() }.minOrNull() }
                trend("Distance", { it.distanceLabel() }) { sets -> sets.mapNotNull { it.distance }.reduceOrNull(BigDecimal::add) }
            } else {
                trend("Longest hold", time) { sets -> sets.maxOf { it.seconds!! }.toBigDecimal() }
            }
            trend("Total duration", time) { sets -> sets.sumOf { it.seconds!!.toLong() }.toBigDecimal() }
        }
    }
}
