package com.pjarek.gym.service

import com.pjarek.gym.model.DraftDay
import com.pjarek.gym.model.ExercisePlan
import com.pjarek.gym.model.SessionSpec
import com.pjarek.gym.model.Tracking
import com.pjarek.gym.model.TrainingBrief
import com.pjarek.gym.model.TrainingDraft
import com.pjarek.gym.repository.ExerciseRepository
import org.springframework.stereotype.Service

internal fun String.terms() = split(',').map { it.trim().lowercase() }.filter { it.isNotBlank() }.distinct()

private fun String.compact() = lowercase().replace(Regex("[^a-z0-9]"), "").replace(Regex("presses$"), "press").replace(Regex("(?<!s)s$"), "")

internal fun movement(name: String): String {
    val key = name.compact()
    return when (key) {
        "flatdumbbellpress", "dumbbellbenchpress", "dumbbellflatbenchpress" -> "dumbbellbenchpress"
        "dumbbelllateralraise", "lateralraisedumbbell", "sidelateralraise" -> "dumbbelllateralraise"
        "reverseflycable", "cablereversefly", "reardeltflycable", "cablereardeltfly" -> "cablereversefly"
        else -> key
    }
}

internal fun matchesTerm(term: String, name: String, tracking: Tracking): Boolean {
    val key = term.compact()
    val candidate = name.compact()
    return when (key) {
        "assistedpullup" -> "pullup" in candidate && tracking in listOf(Tracking.ASSISTED, Tracking.BAND)
        "timedcore" -> tracking == Tracking.TIMED && listOf("plank", "hollowhold", "sidebridge").any { it in candidate }
        "bodyweight" -> tracking.bodyweight || "bodyweight" in candidate
        "jump", "jumping" -> listOf("jump", "plyo", "burpee", "hop", "skipping").any { it in candidate }
        else -> key.isNotBlank() && (key in candidate || movement(term) == movement(name))
    }
}

private val needsProp = Regex(
    """dumbbell|barbell|kettlebell|towel|elevated|hanging|incline push.?up|decline (?:oblique |reverse )?crunch|step.?up""",
    RegexOption.IGNORE_CASE
)

internal fun TrainingBrief.allows(row: Map<String, Any?>, tracking: Tracking): Boolean {
    val gear = row["equipment"].toString().lowercase()
    val name = row["name"].toString()
    val allowed = equipment.terms()
    if (allowed == listOf("body only") && needsProp.containsMatchIn(name)) return false
    if (allowed.isNotEmpty() && gear !in allowed) return false
    if (allowed == listOf("body only") && (tracking !in listOf(Tracking.BODYWEIGHT, Tracking.TIMED, Tracking.CARDIO) ||
            Regex("pull.?up|chin.?up|bench|chair|bar |suspend|box |hanging|dumbbell|towel|elevated|dip\\b|ball", RegexOption.IGNORE_CASE).containsMatchIn(name))) return false
    return exclude.terms().none {
        it == gear || (it == "bodyweight" && gear == "body only") ||
            (it in setOf("jump", "jumping") && row["category"] == "plyometrics") || matchesTerm(it, name, tracking)
    }
}

internal fun ExercisePlan.checked(): ExercisePlan {
    val normalized = PlanInput().also {
        it.tracking = tracking
        it.sets = sets
        it.minReps = minReps ?: 0
        it.maxReps = maxReps ?: 0
        it.target = targetSeconds?.toString()
        it.rest = rest
    }.plan(tracking)
    require(normalized == this) { "Check exercise targets and tracking." }
    return this
}

@Service
class DraftRules(private val exercises: ExerciseRepository) {
    fun day(brief: TrainingBrief, day: DraftDay, spec: SessionSpec = SessionSpec("", brief.minutes)) {
        require(day.name.isNotBlank() && day.name.length <= 120 && day.items.size in 1..10) {
            "Use a named day with 1–10 exercises."
        }
        for (term in spec.required.terms()) {
            require(day.items.any { matchesTerm(term, it.name, it.plan.tracking) }) {
                "${day.name} requires $term. Check required movements or unlock conflicting exercises."
            }
        }
        day.items.forEach { it.plan.checked() }
        if (spec.cardio) {
            val activity = day.items.singleOrNull()?.plan
            require(activity?.tracking == Tracking.CARDIO && activity.targetSeconds == spec.minutes * 60) {
                "Use one ${spec.minutes}-minute cardio activity for ${day.name}."
            }
            return
        }
        require(day.minutes >= spec.minimum) {
            "${day.name} takes about ${day.minutes} minutes. Increase the exercise count or lower the ${spec.minimum}-minute minimum."
        }
        require(brief.count == 0 || day.items.size == brief.count) { "Use exactly ${brief.count} exercises per day." }
        require(day.items.map { movement(it.name) }.distinct().size == day.items.size) { "Repeated exercise in ${day.name}." }
        val pattern = DayPattern.reviewed(brief)
        pattern.runSeconds?.let { seconds ->
            val first = day.items.first()
            require(first.plan.tracking == Tracking.CARDIO && first.plan.targetSeconds == seconds &&
                first.name.contains("treadmill", true) && first.name.contains("running", true)) {
                "Start with the requested treadmill run."
            }
        }
        if (pattern.coreFinish) {
            val last = day.items.last()
            require(matchesTerm("timed core", last.name, last.plan.tracking)) { "Finish with a timed core hold." }
        }
        require(day.minutes <= spec.minutes) { "${day.name} takes about ${day.minutes} minutes. Reduce sets or rest to fit ${spec.minutes} minutes." }
    }

    fun validate(draft: TrainingDraft) {
        val brief = draft.brief
        require(draft.days.size == brief.days) { "Check the number of training days." }
        draft.days.forEachIndexed { index, day -> day(brief, day, brief.session(index)) }
        val items = draft.days.flatMap { it.items }
        if (brief.unique) {
            require(items.distinctBy { it.id }.size == items.size && items.distinctBy { movement(it.name) }.size == items.size) {
                "Choose different exercises across days."
            }
        }
        val pattern = DayPattern.reviewed(brief)
        val strengthSlots = draft.days.flatMapIndexed { index, day ->
            val spec = brief.session(index)
            if (spec.cardio || (pattern.strength == null && spec.kind != "strength")) return@flatMapIndexed emptyList()
            day.items.drop(if (pattern.runSeconds == null) 0 else 1).dropLast(if (pattern.coreFinish) 1 else 0)
        }.toSet()
        for (item in items) {
            require(exercises.active(item.id)) { "${item.name} is no longer available." }
            val row = exercises.find(item.id)
            if (item in strengthSlots) {
                require(!item.plan.tracking.timed && row["category"] in strengthCategories) {
                    "Use a strength movement in place of ${item.name}."
                }
            }
            require(row["name"] == item.name && brief.allows(row, item.plan.tracking)) {
                "${item.name} conflicts with your equipment or exclusions. Check the plan."
            }
        }
        for (term in brief.include.terms()) {
            require(items.any { matchesTerm(term, it.name, it.plan.tracking) }) { "Missing requested movement: $term." }
        }
    }
}
