package com.pjarek.gym.service

import com.pjarek.gym.model.ProgressRange
import com.pjarek.gym.model.ProgressSession
import com.pjarek.gym.model.ProgressWeek
import com.pjarek.gym.model.WeeklyProgress
import com.pjarek.gym.model.progressDate
import com.pjarek.gym.model.progressTime
import com.pjarek.gym.model.progressWeight
import com.pjarek.gym.repository.ProgressRepository
import java.time.temporal.ChronoUnit
import java.util.UUID
import org.springframework.stereotype.Service

@Service
class ProgressService(private val repository: ProgressRepository, private val calendar: WorkoutCalendar) {
    fun overview(owner: UUID, range: ProgressRange, unit: String, metric: String, week: Int?): WeeklyProgress {
        val sessions = repository.sessions(owner, calendar.boundary(range.start), calendar.boundary(range.today.plusDays(1)))
        return weeklyProgress(range, sessions, unit, metric, week)
    }
}

internal fun weeklyProgress(range: ProgressRange, sessions: List<ProgressSession>, unit: String,
                            metric: String, week: Int?): WeeklyProgress {
    require(metric in setOf("time", "volume", "cardio"))
    val groups = sessions.groupBy { ChronoUnit.WEEKS.between(range.start, it.day).toInt() }
    val selected = week ?: groups.keys.maxOrNull() ?: (range.weeks - 1)
    require(selected in 0 until range.weeks)
    val totals = List(range.weeks) { index ->
        val entries = groups[index].orEmpty()
        when (metric) {
            "volume" -> entries.sumOf { it.volume }
            "cardio" -> entries.sumOf { it.cardio }.toBigDecimal()
            else -> entries.sumOf { it.elapsed }.toBigDecimal()
        }
    }
    val peak = totals.max().toDouble()
    val weeks = totals.mapIndexed { index, total ->
        val start = range.start.plusWeeks(index.toLong())
        val last = minOf(start.plusDays(6), range.today)
        val entries = groups[index].orEmpty()
        val share = when {
            total.signum() == 0 || metric == "volume" -> 0.0
            metric == "cardio" -> 100.0
            else -> 100.0 * entries.filter { it.cardioOnly }.sumOf { it.elapsed } / total.toDouble()
        }
        val label = when {
            entries.isEmpty() -> "No workouts"
            metric == "volume" -> progressWeight(total, unit)
            else -> progressTime(total.toLong())
        }
        ProgressWeek(start.progressDate(), "${start.progressDate()} – ${last.progressDate()}", label,
            if (peak == 0.0) 0.0 else 100.0 * total.toDouble() / peak, share, entries)
    }
    return WeeklyProgress(sessions.size, progressTime(sessions.sumOf { it.elapsed }), progressTime(sessions.sumOf { it.cardio }),
        progressWeight(sessions.sumOf { it.volume }, unit), weeks, selected, metric)
}
