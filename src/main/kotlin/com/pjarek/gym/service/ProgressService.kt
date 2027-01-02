package com.pjarek.gym.service

import com.pjarek.gym.model.MuscleExercise
import com.pjarek.gym.model.MuscleProgress
import com.pjarek.gym.model.MuscleWeek
import com.pjarek.gym.model.MuscleWork
import com.pjarek.gym.model.ProgressRange
import com.pjarek.gym.model.ProgressSession
import com.pjarek.gym.model.ProgressWeek
import com.pjarek.gym.model.WeeklyProgress
import com.pjarek.gym.model.WeightUnits
import com.pjarek.gym.model.muscleNames
import com.pjarek.gym.model.progressDate
import com.pjarek.gym.model.progressTime
import com.pjarek.gym.model.progressWeight
import com.pjarek.gym.repository.ProgressRepository
import java.time.temporal.ChronoUnit
import java.util.UUID
import org.springframework.stereotype.Service

@Service
class ProgressService(private val repository: ProgressRepository, private val calendar: WorkoutCalendar) {
    fun muscles(owner: UUID, range: ProgressRange): List<MuscleProgress> {
        val work = repository.muscleWork(owner, calendar.boundary(range.start), calendar.boundary(range.today.plusDays(1)))
        return muscleProgress(range, work)
    }

    fun overview(owner: UUID, range: ProgressRange, unit: String, metric: String, week: Int?): WeeklyProgress {
        val sessions = repository.sessions(owner, calendar.boundary(range.start), calendar.boundary(range.today.plusDays(1)))
        return weeklyProgress(range, sessions, unit, metric, week)
    }
}

internal fun weeklyProgress(range: ProgressRange, sessions: List<ProgressSession>, unit: String,
                            metric: String, week: Int?): WeeklyProgress {
    val heading = when (metric) {
        "sessions" -> "Weekly sessions"
        "time" -> "Weekly training time"
        "volume" -> "Weekly volume (${unit.lowercase()})"
        "cardio" -> "Weekly cardio time"
        else -> throw IllegalArgumentException("Unknown weekly metric")
    }
    val groups = sessions.groupBy { ChronoUnit.WEEKS.between(range.start, it.day).toInt() }
    val selected = week ?: groups.keys.maxOrNull() ?: (range.weeks - 1)
    require(selected in 0 until range.weeks)
    val totals = List(range.weeks) { index ->
        val entries = groups[index].orEmpty()
        when (metric) {
            "sessions" -> entries.size.toBigDecimal()
            "volume" -> WeightUnits.fromKilograms(entries.sumOf { it.volume }, unit)
            "cardio" -> entries.sumOf { it.cardio }.toBigDecimal()
            else -> entries.sumOf { it.elapsed }.toBigDecimal()
        }
    }
    val scale = weeklyScale(metric, totals.max())
    val weeks = totals.mapIndexed { index, total ->
        val start = range.start.plusWeeks(index.toLong())
        val last = minOf(start.plusDays(6), range.today)
        val entries = groups[index].orEmpty()
        val share = when {
            total.signum() == 0 || metric == "volume" -> 0.0
            metric == "sessions" -> 100.0 * entries.count { it.cardioOnly } / entries.size
            metric == "cardio" -> 100.0
            else -> 100.0 * entries.filter { it.cardioOnly }.sumOf { it.elapsed } / total.toDouble()
        }
        val label = when {
            entries.isEmpty() -> "No workouts"
            metric == "sessions" -> if (entries.size == 1) "1 session" else "${entries.size} sessions"
            metric == "volume" -> "${total.stripTrailingZeros().toPlainString()} ${unit.lowercase()}"
            else -> progressTime(total.toLong())
        }
        ProgressWeek(start.progressDate(), "${start.progressDate()} – ${last.progressDate()}", label,
            if (entries.isEmpty()) "–" else scale.label(total), scale.height(total), share, entries)
    }
    return WeeklyProgress(sessions.size, progressTime(sessions.sumOf { it.elapsed }), progressTime(sessions.sumOf { it.cardio }),
        progressWeight(sessions.sumOf { it.volume }, unit), weeks, selected, metric, heading, scale.ticks)
}

internal fun muscleProgress(range: ProgressRange, work: List<MuscleWork>): List<MuscleProgress> {
    val groups = mutableMapOf<String, MutableList<MuscleWork>>()
    for (row in work) {
        val muscles = row.primary.muscleNames()
        for (muscle in muscles.ifEmpty { listOf("unclassified") }) {
            groups.getOrPut(muscle) { mutableListOf() }.add(row)
        }
    }
    return groups.map { (name, rows) ->
        val counts = IntArray(range.weeks)
        for (row in rows) counts[ChronoUnit.WEEKS.between(range.start, row.day).toInt()] += row.sets
        val weeks = counts.mapIndexed { index, count ->
            MuscleWeek(range.start.plusWeeks(index.toLong()).progressDate(), count)
        }
        val exercises = rows.groupBy { it.exerciseId }.map { (id, movements) ->
            val modes = movements.map { it.tracking.label }.distinct().sorted().joinToString(" · ")
            MuscleExercise(id, movements.first().name, modes, movements.sumOf { it.sets })
        }.sortedWith(compareByDescending<MuscleExercise> { it.sets }.thenBy { it.name })
        MuscleProgress(name.replaceFirstChar { it.uppercase() }, counts.sum(), rows.distinctBy { it.workout }.size,
            rows.distinctBy { it.day }.size, rows.maxOf { it.day }.progressDate(), weeks, exercises)
    }.sortedWith(compareByDescending<MuscleProgress> { it.sets }.thenBy { it.name })
}
