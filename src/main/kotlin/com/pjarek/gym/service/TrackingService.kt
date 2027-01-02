package com.pjarek.gym.service

import com.pjarek.gym.model.CardioData
import com.pjarek.gym.model.RecordedSet
import com.pjarek.gym.model.SetInput
import com.pjarek.gym.model.Tracking
import com.pjarek.gym.model.WeightUnits
import com.pjarek.gym.model.clockLabel
import com.pjarek.gym.model.distanceLabel
import com.pjarek.gym.model.durationSeconds
import com.pjarek.gym.model.paceLabel
import com.pjarek.gym.repository.ExerciseRepository
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.UUID
import org.springframework.stereotype.Service

@Service
class TrackingService(private val exercises: ExerciseRepository) {
    fun default(owner: UUID, exerciseId: Long): Tracking {
        require(exercises.active(exerciseId)) { "Choose an exercise from the library." }
        return exercises.preference(owner, exerciseId) ?: Tracking.suggest(exercises.find(exerciseId))
    }

    fun preference(owner: UUID, exerciseId: Long): Tracking? = exercises.preference(owner, exerciseId)

    fun save(owner: UUID, exerciseId: Long, tracking: Tracking?) {
        require(exercises.active(exerciseId))
        exercises.savePreference(owner, exerciseId, tracking)
    }

    fun suggestions(owner: UUID, items: List<Map<String, Any?>>): List<Map<String, Any?>> {
        val preferences = exercises.preferences(owner)
        return items.map {
            val suggestion = preferences[(it["exercise_id"] ?: it["id"]) as Long] ?: Tracking.suggest(it)
            it + mapOf("suggestion" to suggestion.name, "suggestionLabel" to suggestion.label)
        }
    }
}

fun SetInput.record(tracking: Tracking, unit: String): RecordedSet {
    val selected = mode ?: tracking
    require(selected == tracking || (selected.bodyweight && tracking.bodyweight)) { "Choose a compatible set mode." }
    require((weight == null || selected in listOf(Tracking.WEIGHTED, Tracking.ADDED)) &&
        (assistance == null || selected == Tracking.ASSISTED) && (band.isNullOrBlank() || selected == Tracking.BAND) &&
        ((distance == null && cardio.isNullOrBlank()) || selected == Tracking.CARDIO) && (duration.isNullOrBlank() || selected.timed) &&
        (reps == null || !selected.timed)) { "Enter only values for the chosen tracking mode." }

    if (selected.timed) {
        val data = CardioData.parse(cardio)
        val seconds = when {
            !duration.isNullOrBlank() -> durationSeconds(duration)
            data != null && data.seconds > 0 -> data.seconds
            data?.speed != null && distance != null -> distance!!.multiply(3600.toBigDecimal())
                .divide(BigDecimal.valueOf(data.speed), 0, RoundingMode.HALF_UP)
                .also { require(it in BigDecimal.ONE..Int.MAX_VALUE.toBigDecimal()) { "Check the distance and speed." } }.toInt()
            else -> durationSeconds(duration)
        }
        val km = distance ?: data?.distance(seconds)
        require(km == null || (km > BigDecimal.ZERO && km < BigDecimal("1000000") && km.stripTrailingZeros().scale() <= 3)) {
            "Enter a positive distance in kilometres with up to three decimals."
        }
        return RecordedSet(selected, seconds = seconds, distance = km, cardio = data,
            estimatedDistance = distance == null && km != null)
    }
    val count = requireNotNull(reps) { "Enter the reps for each set." }
    require(count in 0..1000) { "Enter 0–1,000 reps." }
    fun load(value: BigDecimal?): BigDecimal {
        require(value != null && WeightUnits.isValidInput(value, unit) &&
            (selected == Tracking.WEIGHTED || value.signum() > 0)) { "Enter a valid load in $unit." }
        return WeightUnits.toKilograms(value, unit)
    }
    return when (selected) {
        Tracking.WEIGHTED, Tracking.ADDED -> RecordedSet(selected, count, kilograms = load(weight))
        Tracking.ASSISTED -> RecordedSet(selected, count, assistanceKg = load(assistance))
        Tracking.BAND -> {
            val label = band.orEmpty().trim()
            require(label.length in 1..80) { "Enter the band label or resistance." }
            RecordedSet(selected, count, band = label)
        }
        Tracking.BODYWEIGHT -> RecordedSet(selected, count)
        else -> error("Expected a repetition-based exercise")
    }
}

fun Map<String, Any?>.withPlanLabel(): Map<String, Any?> {
    val tracking = Tracking.valueOf(this["tracking"] as String)
    val count = this["planned_sets"] as Int
    val target = this["target_seconds"] as Int?
    val label = when {
        count == 0 -> tracking.label
        tracking.timed && target == null -> tracking.label
        tracking == Tracking.CARDIO -> "Cardio · " + clockLabel(requireNotNull(target))
        tracking == Tracking.TIMED -> "$count sets · " + clockLabel(requireNotNull(target))
        this["min_reps"] == null -> tracking.label
        else -> "$count sets · ${this["min_reps"]}–${this["max_reps"]} reps" +
            if (tracking.bodyweight) " · ${tracking.label}" else ""
    }
    return this + mapOf("planLabel" to label, "targetLabel" to target?.let(::clockLabel))
}

fun Map<String, Any?>.withMeasurements(unit: String): Map<String, Any?> {
    val mode = Tracking.valueOf(this["tracking"] as String)
    val weight = (this["weight"] as BigDecimal?)?.let { WeightUnits.fromKilograms(it, unit) }
    val assistance = (this["assistance_kg"] as BigDecimal?)?.let { WeightUnits.fromKilograms(it, unit) }
    val time = (this["duration_seconds"] as Int?)?.let(::clockLabel)
    val distance = this["distance_km"] as BigDecimal?
    val detail = when (mode) {
        Tracking.WEIGHTED -> "$weight $unit"
        Tracking.ADDED -> "+$weight $unit"
        Tracking.ASSISTED -> "$assistance $unit assistance"
        Tracking.BAND -> "Band · ${this["band"]}"
        Tracking.BODYWEIGHT -> "Bodyweight"
        Tracking.TIMED -> "Timed"
        Tracking.CARDIO -> if (distance == null) "Cardio" else {
            val pace = (this["duration_seconds"] as Int).toBigDecimal().divide(distance, 6, RoundingMode.HALF_UP)
            "${distance.distanceLabel()} · ${paceLabel(pace)}"
        }
    }
    val cardio = CardioData.parse(this["cardio"]?.toString())
    val estimated = this["estimated_distance"] == true
    val input = SetInput(this["reps"] as Int?, weight, mode, assistance, this["band"] as String?, time,
        distance.takeUnless { estimated }, cardio?.json)
    val metrics = cardio?.summary(distance).orEmpty()
    val description = listOf(if (estimated) "Est. $detail" else detail, metrics)
        .filter(String::isNotBlank).joinToString(" · ")
    return this + mapOf("input" to input, "result" to (time ?: "${this["reps"]} reps"), "detail" to description,
        "intervals" to cardio?.breakdown().orEmpty())
}
