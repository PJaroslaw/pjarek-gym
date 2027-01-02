package com.pjarek.gym.service

import java.math.BigDecimal
import java.math.RoundingMode

internal class WeeklyScale(peak: BigDecimal, step: Long, val label: (BigDecimal) -> String) {
    private val intervals = peak.divide(step.toBigDecimal(), 0, RoundingMode.CEILING).toInt().coerceAtLeast(1)
    private val ceiling = intervals * step.toDouble()
    val ticks = (0..intervals).map { label((it * step).toBigDecimal()) }

    fun height(total: BigDecimal) = 100.0 * total.toDouble() / ceiling
}

internal fun weeklyScale(metric: String, peak: BigDecimal): WeeklyScale {
    val maximum = peak.setScale(0, RoundingMode.CEILING).longValueExact()
    val minimumStep = ((maximum + 4) / 5).coerceAtLeast(1)
    return when (metric) {
        "sessions" -> WeeklyScale(peak, minimumStep) { it.toPlainString() }
        "volume" -> WeeklyScale(peak, roundedStep(minimumStep), ::compactWeight)
        else -> {
            val step = listOf(1L, 5, 10, 15, 30, 60, 120, 300, 600, 900, 1800, 3600)
                .firstOrNull { it >= minimumStep } ?: roundedStep((minimumStep + 3599) / 3600) * 3600
            WeeklyScale(peak, step) { compactDuration(it.toLong()) }
        }
    }
}

private fun roundedStep(minimum: Long): Long {
    var factor = 1L
    while (minimum > 10 * factor) factor *= 10
    return listOf(1L, 2, 5, 10).first { it * factor >= minimum } * factor
}

private fun compactDuration(seconds: Long): String = when {
    seconds == 0L -> "0"
    seconds < 60 -> "${seconds}s"
    seconds < 3600 -> "${seconds / 60}m"
    seconds / 60 % 60 == 0L -> "${seconds / 3600}h"
    else -> "${seconds / 3600}:${(seconds / 60 % 60).toString().padStart(2, '0')}"
}

private fun compactWeight(value: BigDecimal): String {
    if (value.signum() == 0) return "0"
    if (value < BigDecimal.ONE) return "<1"
    val suffix = listOf("", "k", "M", "B")
    var amount = value
    var index = 0
    while (amount >= BigDecimal("999.5") && index < suffix.lastIndex) {
        amount = amount.movePointLeft(3)
        index++
    }
    val precision = if (amount < BigDecimal.TEN) 1 else 0
    return amount.setScale(precision, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() + suffix[index]
}
