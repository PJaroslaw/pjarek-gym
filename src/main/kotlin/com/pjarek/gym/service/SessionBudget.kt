package com.pjarek.gym.service

import com.pjarek.gym.model.DraftDay
import com.pjarek.gym.model.ExercisePlan
import com.pjarek.gym.model.TrainingBrief

private val explicitVolume = Regex(
    """\b(sets?|reps?|repetitions?|rests?(?! (?:is|are|should|will|of the))|breaks?|circuits?|supersets?|intervals?|deload|recovery|short\w*|quick|light|easy|low volume|less volume|fewer|reduce\w*|under|at most|up to)\b|\d\s*[x×]\s*\d"""
)

internal fun DraftDay.useBudget(brief: TrainingBrief, change: String, minimum: Int = 0): DraftDay {
    val request = "${brief.request} $change".lowercase().replace('-', ' ')
    if (items.size < 2 || explicitVolume.containsMatchIn(request)) return this
    val target = maxOf(minimum * 60L, brief.minutes * 60L * 3 / 4)
    val limit = brief.minutes * 60L
    var seconds = items.sumOf { it.seconds } + 30L * (items.size - 1)
    if (seconds >= target) return this

    val adjusted = items.toMutableList()
    val working = items.indices.filter {
        val item = items[it]
        !item.locked && !item.plan.tracking.timed && item.plan.maxReps!! in 4..20
    }
    fun improve(indices: List<Int>, update: (ExercisePlan) -> ExercisePlan) {
        for (index in indices) {
            if (seconds >= target) break
            val item = adjusted[index]
            val next = item.copy(plan = update(item.plan))
            val extra = next.seconds - item.seconds
            if (extra > 0 && seconds + extra <= limit) {
                adjusted[index] = next
                seconds += extra
            }
        }
    }

    improve(working) { it.copy(rest = 60) }
    improve(working) { it.copy(sets = 3) }
    improve(working) { it.copy(rest = 90) }
    if ("beginner" !in request) {
        improve(working.take(2)) { it.copy(sets = 4) }
        improve(working.filter { adjusted[it].plan.maxReps!! <= 12 }) { it.copy(rest = 120) }
    }
    if (seconds < minimum * 60L && "beginner" !in request) {
        improve(working) { it.copy(rest = 120) }
        improve(working) { it.copy(sets = 4) }
    }
    return copy(items = adjusted)
}
