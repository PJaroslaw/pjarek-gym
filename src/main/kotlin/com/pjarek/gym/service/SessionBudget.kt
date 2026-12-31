package com.pjarek.gym.service

import com.pjarek.gym.model.DraftDay
import com.pjarek.gym.model.ExercisePlan
import com.pjarek.gym.model.TrainingBrief

private val explicitVolume = Regex(
    """\b(sets?|reps?|repetitions?|rests?(?! (?:is|are|should|will|of the))|breaks?|circuits?|supersets?|intervals?|hiit|deload|recovery|short\w*|quick|light|easy|low volume|less volume|fewer|reduce\w*)\b|\d\s*[x×]\s*\d"""
)

internal fun automaticCount(minutes: Int): IntRange = when {
    minutes >= 60 -> 5..6
    minutes >= 40 -> 4..5
    minutes >= 25 -> 3..4
    else -> 1..3
}

internal fun DraftDay.useBudget(brief: TrainingBrief, change: String, minimum: Int = 0,
                                compounds: Set<Long> = emptySet()): DraftDay {
    val request = "${brief.request} $change".lowercase().replace('-', ' ')
    if (explicitVolume.containsMatchIn(request)) return this
    val working = items.indices.filter { !items[it].locked && !items[it].plan.tracking.timed }
    if (working.isEmpty()) return this
    val limit = brief.minutes * 60L
    val longSession = brief.minutes >= 60
    val beginner = "beginner" in request || "novice" in request
    val adjusted = items.toMutableList()
    val day = copy(items = adjusted)
    fun compound(i: Int) = items[i].id in compounds
    fun update(i: Int, plan: ExercisePlan) {
        adjusted[i] = adjusted[i].copy(plan = plan)
    }

    // Budget locked sets first. Start with three sets per lift when space permits.
    val lockedSets = items.filter { it.locked && !it.plan.tracking.timed }.sumOf { it.plan.sets }
    var available = 20 - lockedSets
    require(available >= working.size) { "Unlock exercises or reduce their sets to fit 20 working sets." }
    for ((position, i) in working.withIndex()) {
        val plan = items[i].plan
        val sets = (available / (working.size - position)).coerceIn(1, 3)
        available -= sets
        val range = when {
            compound(i) && plan.maxReps!! <= 10 -> 6..10
            compound(i) || plan.maxReps!! <= 8 -> 8..12
            else -> 12..15
        }
        val rest = when {
            compound(i) -> if (longSession) 150 else 120
            longSession -> 90
            else -> 60
        }
        update(i, plan.copy(sets = sets, minReps = range.first, maxReps = range.last, rest = rest))
    }

    // Short sessions give up accessory sets before compound sets. Keep timed work intact.
    val priority = working.sortedByDescending { compound(it) }
    for (i in priority.reversed()) {
        if (day.seconds <= limit) break
        update(i, adjusted[i].plan.copy(rest = if (compound(i)) 120 else 60))
    }
    for (sets in 2 downTo 1) {
        for (i in priority.reversed()) {
            if (day.seconds <= limit) break
            val plan = adjusted[i].plan
            if (plan.sets > sets) update(i, plan.copy(sets = sets))
        }
    }

    if (longSession) {
        val target = minimum * 60L
        for (i in priority) {
            if (day.seconds >= target || !compound(i)) break
            val plan = adjusted[i].plan
            update(i, plan.copy(rest = 180))
            if (day.seconds > limit) update(i, plan)
        }
        for (i in priority) {
            val sets = lockedSets + working.sumOf { adjusted[it].plan.sets }
            if (sets >= 20 || (day.seconds >= target && (sets >= 16 || beginner))) break
            val plan = adjusted[i].plan
            if (plan.sets != 3) continue
            update(i, plan.copy(sets = 4))
            if (day.seconds > limit) update(i, plan)
        }
    }
    // Retain a short prescription that already fits if normalizing it would cost working sets.
    if (!longSession && seconds <= limit && working.sumOf { items[it].plan.sets } <= 20 - lockedSets &&
        working.sumOf { adjusted[it].plan.sets } < working.sumOf { items[it].plan.sets }) return this
    return copy(items = adjusted.toList())
}
