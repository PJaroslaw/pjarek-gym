package com.pjarek.gym.service

import com.pjarek.gym.model.DraftDay
import com.pjarek.gym.model.ExercisePlan
import com.pjarek.gym.model.Tracking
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

private fun ExercisePlan.withRange(compound: Boolean, limits: PrescriptionLimits): ExercisePlan {
    val reps = maxReps ?: return this
    if (minReps == reps && limits.keepReps(reps)) return this
    val range = when {
        compound && reps <= 10 -> 6..10
        compound || reps <= 8 -> 8..12
        else -> 12..15
    }
    return copy(minReps = range.first, maxReps = range.last)
}

internal fun DraftDay.useBudget(brief: TrainingBrief, change: String, minimum: Int = 0,
                                compounds: Set<Long> = emptySet(), secondaryWork: Set<Long> = emptySet()): DraftDay {
    val request = "${brief.request} $change".lowercase().replace('-', ' ')
    val limits = PrescriptionLimits(brief.request, change)
    val explicit = explicitVolume.containsMatchIn(request)
    val beginner = Regex("""\b(beginner|novice)\b""").containsMatchIn(request)
    val limit = brief.minutes * 60L
    val longSession = brief.minutes >= 60
    fun compound(i: Int) = items[i].id in compounds
    fun rest(i: Int): IntRange = when {
        items[i].plan.tracking == Tracking.BODYWEIGHT -> if (beginner) 30..45 else 60..90
        compound(i) -> if (beginner) 90..120 else 120..180
        else -> if (beginner) 45..60 else 60..90
    }
    val adjusted = items.mapIndexed { i, item ->
        val plan = item.plan
        when {
            item.locked || plan.tracking == Tracking.CARDIO -> item
            plan.tracking == Tracking.TIMED && !explicit && beginner ->
                item.copy(plan = plan.copy(rest = plan.rest.coerceIn(30, 60)))
            else -> item.copy(plan = plan.withRange(compound(i), limits))
        }
    }.toMutableList()
    val day = copy(items = adjusted)
    val working = items.indices.filter { !items[it].locked && !items[it].plan.tracking.timed }
    if (explicit || working.isEmpty()) return day
    fun update(i: Int, plan: ExercisePlan) {
        adjusted[i] = adjusted[i].copy(plan = plan)
    }

    // Budget locked sets first. Start with three sets per lift when space permits.
    val lockedSets = items.filter { it.locked && !it.plan.tracking.timed }.sumOf { it.plan.sets }
    var available = 20 - lockedSets
    require(available >= working.size) { "Unlock exercises or reduce their sets to fit 20 working sets." }
    for ((position, i) in working.withIndex()) {
        val sets = (available / (working.size - position)).coerceIn(1, 3)
        available -= sets
        val bounds = rest(i)
        val recovery = if (longSession) minOf(150, bounds.last) else bounds.first
        update(i, adjusted[i].plan.copy(sets = sets, rest = recovery))
    }

    // Short sessions give up accessory sets before compound sets. Keep timed work intact.
    val priority = working.sortedWith(compareByDescending<Int> { compound(it) }.thenBy { items[it].id in secondaryWork })
    for (i in priority.reversed()) {
        if (day.seconds <= limit) break
        update(i, adjusted[i].plan.copy(rest = rest(i).first))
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
            update(i, plan.copy(rest = rest(i).last))
            if (day.seconds > limit) update(i, plan)
        }
        for (i in priority.sortedBy { items[it].id in secondaryWork }) {
            val sets = lockedSets + working.sumOf { adjusted[it].plan.sets }
            if (sets >= 20 || (day.seconds >= target && (sets >= 16 || beginner))) break
            val plan = adjusted[i].plan
            if (plan.sets != 3) continue
            update(i, plan.copy(sets = 4))
            if (day.seconds > limit) update(i, plan)
        }
    }
    return day
}
