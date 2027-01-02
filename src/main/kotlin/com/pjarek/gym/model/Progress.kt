package com.pjarek.gym.model

import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import java.util.UUID

private val shortDate = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
fun LocalDate.progressDate(): String = format(shortDate)

class ProgressRange(val weeks: Int, val today: LocalDate = LocalDate.now()) {
    init {
        require(weeks == 4 || weeks == 8)
    }

    val start: LocalDate = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusWeeks(weeks - 1L)
    val label = "${start.progressDate()} – ${today.progressDate()} ${today.year}"
}

fun progressTime(seconds: Long): String = when {
    seconds < 60 -> "${seconds}s"
    seconds < 3600 -> "${seconds / 60}m"
    else -> "${seconds / 3600}h ${seconds / 60 % 60}m"
}

fun progressWeight(kg: BigDecimal, unit: String): String =
    WeightUnits.fromKilograms(kg, unit).stripTrailingZeros().toPlainString() + " " + unit.lowercase()

data class ProgressSession(
    val id: UUID, val title: String, val day: LocalDate, val elapsed: Long,
    val cardio: Long, val volume: BigDecimal, val cardioOnly: Boolean
) {
    val date get() = day.progressDate()
    val duration get() = progressTime(elapsed)
    fun metricLabel(metric: String, unit: String): String = when (metric) {
        "volume" -> progressWeight(volume, unit)
        "cardio" -> if (cardio > 0) progressTime(cardio) else "No cardio"
        else -> if (cardioOnly) "Cardio" else ""
    }
}

data class ProgressWeek(
    val date: String, val period: String, val value: String, val barLabel: String, val height: Double,
    val cardioShare: Double, val sessions: List<ProgressSession>
)

data class WeeklyProgress(
    val sessions: Int, val duration: String, val cardio: String, val volume: String,
    val weeks: List<ProgressWeek>, val selected: Int, val metric: String,
    val heading: String, val ticks: List<String>
) {
    val current get() = weeks[selected]
}
