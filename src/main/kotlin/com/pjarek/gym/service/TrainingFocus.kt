package com.pjarek.gym.service

import com.pjarek.gym.model.TrainingBrief

private val rowName = Regex("""\brows?\b""", RegexOption.IGNORE_CASE)

// Keep these broader groups separate from the stricter identity check used when saving a draft.
internal fun movementFamily(name: String): String {
    val key = movement(name)
    return when {
        "pullup" in key || "chinup" in key -> "pull-up"
        "pulldown" in key -> "pulldown"
        "glutebridge" in key || "hipbridge" in key || "hipthrust" in key || "buttliftbridge" in key -> "hip extension"
        "upright" in key && rowName.containsMatchIn(name) -> "upright row"
        rowName.containsMatchIn(name) -> "row"
        "calfraise" in key || "calfpress" in key -> "calf raise"
        "wristcurl" in key -> "wrist curl"
        "pullover" in key -> "pullover"
        "rollout" in key || "abroller" in key -> "rollout"
        "reardelt" in key || "reverse" in key && "fly" in key -> "rear delts"
        "fly" in key || "cablecrossover" in key -> "chest fly"
        "tricep" in key && "extension" in key || "skullcrusher" in key -> "triceps extension"
        "turkishgetup" in key -> "Turkish get-up"
        "curl" in key && listOf("leg", "wrist", "hamstring").none { it in key } -> "arm curl"
        "lateralraise" in key -> "lateral raise"
        "benchpress" in key || "chestpress" in key -> "chest press"
        "shoulderpress" in key || "militarypress" in key -> "shoulder press"
        "pushup" in key -> "push-up"
        "crunch" in key -> "crunch"
        "situp" in key -> "sit-up"
        "plank" in key -> "plank"
        "lunge" in key -> "lunge"
        "squat" in key -> "squat"
        else -> key
    }
}

internal enum class Relevance { OTHER, SUPPORT, PRIMARY, PRACTICE }

private val negativeClause = Regex("""\b(no|without|avoid|exclude|excluding|never|do not use)\b[^.;\n]*""")
private val specificSchedule = Regex("""\b(once|twice|only on|split|times? (?:a|per) week|day \d+)\b""")
private val skill = Regex("""\b(progress\w*|improv\w*|focus\w*|goal|master\w*|increase|strength|first pull ?up)\b""")
private val pullUp = Regex("""\bpull ?ups?\b""")
private val muscleNames = listOf("chest", "shoulders", "biceps", "triceps", "quadriceps", "glutes", "lats", "abdominals")
    .associateWith { Regex("""\b${it.removeSuffix("s")}s?\b""") }

internal class TrainingFocus(brief: TrainingBrief, change: String) {
    private val original = brief.request.lowercase().replace('-', ' ')
    private val update = change.lowercase().replace('-', ' ')
    private val goal = when {
        update.contains(Regex("""\b(instead|focus|replace|switch|avoid|without|exclude|no)\b""")) -> update
        else -> "$original. $update"
    }.replace(negativeClause, "")
    private val daily = !specificSchedule.containsMatchIn(goal)
    val pullUps = daily && goal.split('.', ';', '\n').any { pullUp.containsMatchIn(it) && skill.containsMatchIn(it) }
    private val muscles = buildSet {
        addAll(muscleNames.filterValues { it.containsMatchIn(goal) }.keys)
        if (Regex("""\b(core|abs)\b""").containsMatchIn(goal) && !DayPattern.reviewed(brief).coreFinish) add("abdominals")
        if (pullUps) add("lats")
    }
    private val pressing = "chest" in muscles && "shoulders" in muscles
    val balanceDaily = daily && muscles.isNotEmpty()
    val queries = when {
        pullUps -> listOf("pull up", "lat pulldown", "row", "face pull", "biceps", "abdominals") + muscles
        pressing -> muscles + listOf("bench press", "fly", "shoulder press", "lateral raise", "triceps", "row")
        else -> muscles
    }
    val assistedPractice = pullUps && brief.include.terms().any { movement(it) == "assistedpullup" } &&
        "weighted pull" !in goal && "weighted chin" !in goal
    val preferLifts = pullUps || "hypertrophy" in goal || (muscles.isNotEmpty() && "bodyweight" in brief.exclude.terms())

    fun relevance(family: String, primary: String): Relevance {
        val trained = primary.terms()
        return when {
            pullUps && family == "pull-up" -> Relevance.PRACTICE
            trained.any { it in muscles } -> Relevance.PRIMARY
            pullUps && trained.any { it in listOf("middle back", "biceps", "forearms", "abdominals", "traps") } -> Relevance.SUPPORT
            pressing && trained.any { it in listOf("triceps", "middle back") } -> Relevance.SUPPORT
            else -> Relevance.OTHER
        }
    }
}
