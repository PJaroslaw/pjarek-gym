package com.pjarek.gym.model

import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

enum class Tracking(val label: String, val bodyweight: Boolean = false) {
    WEIGHTED("Weighted"),
    BODYWEIGHT("Bodyweight", true),
    ADDED("Bodyweight + added weight", true),
    ASSISTED("Machine assisted", true),
    BAND("Band assisted", true),
    TIMED("Timed"),
    CARDIO("Cardio");

    val timed get() = this == TIMED || this == CARDIO

    companion object {
        private val movement = Regex("""\b(pull ?ups?|chin ?ups?|chins|mixed grip chin|rope climbs?|inverted rows?|push ?ups?|dips?|muscle ?ups?)\b""")
        private val hold = Regex("""\b(planks?|dead hangs?|wall sits?|battling ropes?|isometric|hold)\b""")
        private val endurance = Regex("""\b(treadmill|jogging|running|cycling|bicycling|elliptical|rowing machine|stationary bike)\b""")

        fun suggest(exercise: Map<String, Any?>): Tracking {
            val name = exercise["name"].toString().lowercase().replace('-', ' ')
            val equipment = exercise["equipment"]?.toString()?.lowercase()
            val category = exercise["category"]?.toString()?.lowercase()
            return when {
                category == "cardio" || endurance.containsMatchIn(name) -> CARDIO
                movement.containsMatchIn(name) -> when {
                    "band" in name || equipment == "bands" -> BAND
                    "assisted" in name -> ASSISTED
                    "weighted" in name -> ADDED
                    else -> BODYWEIGHT
                }
                hold.containsMatchIn(name) -> TIMED
                equipment in listOf("body only", "bodyweight", "body weight") -> BODYWEIGHT
                else -> WEIGHTED
            }
        }
    }
}

fun durationSeconds(input: String?): Int {
    val message = "Enter a positive duration in seconds, m:ss or h:mm:ss."
    val parts = input.orEmpty().trim().split(':')
    require(parts.size in 1..3 && parts.first().matches(Regex("[0-9]{1,7}")) &&
        parts.drop(1).all { it.matches(Regex("[0-5][0-9]")) }) { message }
    val seconds = parts.fold(0L) { total, part -> total * 60 + part.toInt() }
    require(seconds in 1..Int.MAX_VALUE.toLong()) { message }
    return seconds.toInt()
}

fun clockLabel(seconds: Int): String = clockLabel(seconds.toLong())

fun clockLabel(seconds: Long): String = if (seconds >= 3600)
    String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds % 3600 / 60, seconds % 60)
else String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)

fun paceLabel(seconds: BigDecimal): String =
    clockLabel(seconds.setScale(0, RoundingMode.HALF_UP).longValueExact()) + " /km"

fun BigDecimal.distanceLabel() = stripTrailingZeros().toPlainString() + " km"

class SetInput(
    var reps: Int? = null,
    var weight: BigDecimal? = null,
    var mode: Tracking? = null,
    var assistance: BigDecimal? = null,
    var band: String? = null,
    var duration: String? = null,
    var distance: BigDecimal? = null,
    var cardio: String? = null
)

data class RecordedSet(
    val tracking: Tracking,
    val reps: Int? = null,
    val kilograms: BigDecimal? = null,
    val assistanceKg: BigDecimal? = null,
    val band: String? = null,
    val seconds: Int? = null,
    val distance: BigDecimal? = null,
    val cardio: CardioData? = null,
    val estimatedDistance: Boolean = false
)

data class ExercisePlan(val tracking: Tracking, val sets: Int, val minReps: Int?, val maxReps: Int?,
                        val targetSeconds: Int?, val rest: Int)
