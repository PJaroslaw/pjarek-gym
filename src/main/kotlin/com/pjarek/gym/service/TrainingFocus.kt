package com.pjarek.gym.service

import com.pjarek.gym.model.SessionSpec
import com.pjarek.gym.model.TrainingBrief

private val overheadPress = listOf("shoulder", "military", "arnold", "overhead", "pushpress", "cleanandpress",
    "kettlebellpress", "seateddumbbellpress", "standingdumbbellpress", "behindneck")
private val rowName = Regex("""\brows?\b""", RegexOption.IGNORE_CASE)

// Keep these broader groups separate from the stricter identity check used when saving a draft.
internal fun movementFamily(name: String): String {
    val key = movement(name)
    return when {
        "shrug" in key -> "shrug"
        "stepup" in key -> "step-up"
        "legcurl" in key || "hamstringcurl" in key -> "leg curl"
        "legextension" in key -> "leg extension"
        "legpress" in key && "calf" !in key -> "leg press"
        "deadlift" in key -> "deadlift"
        "pushdown" in key && "tricep" in key -> "triceps extension"
        "dip" in key && "dipping" !in key -> "dip"
        "inclinebenchpull" in key -> "row"
        "closegripdumbbellpress" in key -> "chest press"
        "muscleup" in key -> "muscle-up"
        "pullup" in key || "chinup" in key -> "pull-up"
        "pulldown" in key -> "pulldown"
        "glutebridge" in key || "hipbridge" in key || "hipthrust" in key || "buttliftbridge" in key -> "hip extension"
        "upright" in key && rowName.containsMatchIn(name) -> "upright row"
        rowName.containsMatchIn(name) -> "row"
        "calfraise" in key || "calfpress" in key -> "calf raise"
        "wristcurl" in key -> "wrist curl"
        "front" in key && "raise" in key && "leg" !in key -> "front raise"
        "pullover" in key -> "pullover"
        "rollout" in key || "abroller" in key -> "rollout"
        "reardelt" in key || "reverse" in key && "fly" in key -> "rear delts"
        "fly" in key || "cablecrossover" in key -> "chest fly"
        "tricep" in key && "extension" in key || "skullcrusher" in key -> "triceps extension"
        "turkishgetup" in key -> "Turkish get-up"
        "curl" in key && listOf("leg", "wrist", "hamstring").none { it in key } -> "arm curl"
        "lateralraise" in key || "sidelateral" in key -> "lateral raise"
        "press" in key && overheadPress.any { it in key } -> "shoulder press"
        "benchpress" in key || "chestpress" in key || "floorpress" in key ||
            "inclinedumbbellbench" in key || "declinedumbbellbench" in key ||
            ("press" in key && ("incline" in key || "decline" in key) && "leg" !in key) -> "chest press"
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
private val level = Regex("""\b(beginner|novice|intermediate|advanced|expert)\b""")
private val pullUp = Regex("""\bpull ?ups?\b""")
private val muscleNames = listOf("chest", "shoulders", "biceps", "triceps", "quadriceps", "hamstrings", "glutes", "lats", "abdominals", "forearms", "traps")
    .associateWith { Regex("""\b${it.removeSuffix("s")}s?\b""") }

private val movementGroups = mapOf(
    "push" to listOf("chest", "shoulders", "triceps"),
    "pull" to listOf("lats", "middle back", "biceps", "traps"),
    "legs" to listOf("quadriceps", "hamstrings", "glutes", "calves")
)

private val staples = mapOf(
    "push" to listOf("dumbbell bench press", "cable chest press", "dumbbell shoulder press", "side lateral raise",
        "triceps pushdown", "dumbbell flyes", "pushups"),
    "pull" to listOf("pullups", "wide-grip lat pulldown", "seated cable rows", "dumbbell bicep curl",
        "dumbbell shrug", "bent-arm barbell pullover"),
    "legs" to listOf("barbell squat", "leg press", "romanian deadlift", "barbell hip thrust", "lying leg curls",
        "standing calf raises", "leg extensions", "barbell lunge")
)

internal class TrainingFocus(brief: TrainingBrief, change: String, session: SessionSpec = SessionSpec("", brief.minutes)) {
    private val original = brief.request.lowercase().replace('-', ' ')
    private val update = change.lowercase().replace('-', ' ')
    private val groups = session.focus.lowercase().split(Regex("""\W+""")).filter { it in movementGroups }
    val movementSplit = session.kind == "strength" && groups.isNotEmpty()
    private val goal = when {
        movementSplit -> session.focus.lowercase()
        update.contains(Regex("""\b(instead|focus|replace|switch|avoid|without|exclude|no)\b""")) -> update
        else -> "$original. $update"
    }.replace(negativeClause, "")
    private val daily = !specificSchedule.containsMatchIn(goal)
    val pullUps = daily && goal.split('.', ';', '\n').any { pullUp.containsMatchIn(it) && skill.containsMatchIn(it) }
    private val experience = level.find(update.replace(negativeClause, ""))?.value
        ?: level.find(original.replace(negativeClause, ""))?.value
    val muscles = buildSet {
        if (movementSplit) groups.forEach { addAll(movementGroups.getValue(it)) }
        addAll(muscleNames.filterValues { it.containsMatchIn(goal) }.keys)
        if (Regex("""\b(core|abs)\b""").containsMatchIn(goal) && !DayPattern.reviewed(brief).coreFinish) add("abdominals")
        if (pullUps) add("lats")
    }
    private val pressing = "chest" in muscles && "shoulders" in muscles
    val balanceDaily = daily && muscles.isNotEmpty()
    private val basics = groups.flatMap { staples.getValue(it) }
    val preferred = if (movementSplit) basics.map(::movement).toSet() else emptySet()
    val queries = when {
        movementSplit -> basics + muscles
        pullUps -> listOf("pull up", "lat pulldown", "row", "face pull", "biceps", "abdominals") + muscles
        pressing -> muscles + listOf("bench press", "fly", "shoulder press", "lateral raise", "triceps", "row")
        else -> muscles
    }
    private val assisted = brief.include.terms().any { movement(it) == "assistedpullup" }
    val assistedPractice = assisted &&
        "weighted pull" !in goal && "weighted chin" !in goal
    val preferLifts = pullUps || "hypertrophy" in goal || (muscles.isNotEmpty() && "bodyweight" in brief.exclude.terms())

    private val requested = movement("$original $update".replace(negativeClause, ""))

    fun allowsSuggestion(name: String, family: String, difficulty: String, category: String = ""): Boolean {
        val beginner = experience == "beginner" || experience == "novice"
        val advanced = experience == "advanced" || experience == "expert"
        val key = movement(name)
        if (key !in requested) {
            if (category == "olympic weightlifting" && "olympic" !in requested && "weightlifting" !in requested) return false
            if (category == "strongman" && "strongman" !in requested) return false
            if (listOf("balanceboard", "cubanpress", "clockpushup", "gironda", "behindtheback", "behindneck",
                    "hangclean", "powerclean", "cleanand", "snatch", "jerk").any { it in key }) return false
        }
        if (beginner && difficulty == "intermediate") return false
        if (!advanced && difficulty in setOf("advanced", "expert")) return false
        if (family == "muscle-up" && (assisted || !advanced)) return false
        if (family == "pull-up" && (assisted || !advanced)) {
            if (listOf("kipping", "onearm", "rear", "behindneck", "rocky").any { it in key }) return false
        }
        return true
    }

    fun relevance(family: String, trained: Set<String>): Relevance {
        return when {
            pullUps && family == "pull-up" -> Relevance.PRACTICE
            trained.any { it in muscles } -> Relevance.PRIMARY
            pullUps && trained.any { it in listOf("middle back", "biceps", "forearms", "abdominals", "traps") } -> Relevance.SUPPORT
            pressing && trained.any { it in listOf("triceps", "middle back") } -> Relevance.SUPPORT
            else -> Relevance.OTHER
        }
    }
}
