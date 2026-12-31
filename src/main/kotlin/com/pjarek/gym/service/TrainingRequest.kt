package com.pjarek.gym.service

import com.pjarek.gym.model.TrainingBrief
import tools.jackson.databind.JsonNode

private val quantities = listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten")
private val numberWord = Regex("\\b(${quantities.joinToString("|")})\\b")
private val negative = Regex("""\b(?:no|without|avoid|exclude|excluding|never|do not use)\s+([^.;\n]+)""")
private val repeats = Regex("""\b(no (?:repeats?|duplicates?)|(?:never|do not|don't) repeat|unique exercises|different exercises (?:each|every|across))\b""")
private val withoutGear = Regex("""\b(no equipment|without (?:any )?equipment|equipment free|body ?weight only)\b""")
private val goalTerms = setOf("core", "cardio", "shoulders", "chest", "legs", "back", "arms")
private val goalPhrase = Regex("""\b(progressions?|progress|improvements?|goals?|hypertrophy|endurance|fitness|strength|training|practice|workouts?|focus|sessions?|exercises?)\b""")
private val inclusion = Regex("""\b(include|including|must|require|add|start|finish|begin|end|with|every|each)\b""")
private val trailingRequirement = Regex("""\b((?:each|every) (?:day|session|workout)|daily|(?:is |are )?required)\b""")

private fun String.normalized() = lowercase().replace('-', ' ').replace(Regex("\\s+"), " ").trim()
private fun String.mentions(term: String): Boolean {
    val key = term.normalized().replace(Regex("(?<!s)s$"), "")
    return key.length >= 2 && Regex("\\b${Regex.escape(key)}(?:es|s)?\\b").containsMatchIn(this)
}

private fun String.requestedMovements(): List<String> =
    split('.', ';', '!', '?', '\n').flatMap { sentence ->
        val text = sentence.normalized()
        listOfNotNull(
            inclusion.find(text)?.let { text.substring(it.range.last + 1) },
            trailingRequirement.find(text)?.let { text.take(it.range.first) }
        )
    }

private fun String.quantity(unit: String): Int? =
    Regex("\\b(\\d{1,3})\\s+(?:$unit)\\b").find(this)?.groupValues?.get(1)?.toInt()

/** Only model suggestions supported by the request become hard constraints. Reviewed fields remain editable. */
internal fun JsonNode.toTrainingBrief(request: String): TrainingBrief {
    val source = request.normalized()
    val text = numberWord.replace(source) { quantities.indexOf(it.value).toString() }
    val forbidden = negative.findAll(text).map { it.groupValues[1].substringBefore(" but ").substringBefore(" then ") }.toList()
    val noGear = withoutGear.containsMatchIn(text)
    val equipment = when {
        noGear -> "body only"
        "full gym" in text || "commercial gym" in text -> ""
        else -> string("equipment").terms().filter { term ->
            (text.mentions(term) || term == "body only" && text.mentions("bodyweight")) &&
                forbidden.none { it.mentions(term) }
        }.joinToString()
    }
    val exclusions = (string("exclude").terms() + listOf("jumping", "deadlift", "bench press", "barbell", "bodyweight"))
        .filter { term -> forbidden.any { it.mentions(term) } }
        .filterNot { it in listOf("equipment", "furniture", "repeats", "duplicates") || noGear && it == "bodyweight" }
        .distinctBy { movement(it) }
    val requested = request.requestedMovements()
    val required = string("include").terms().filter { term ->
        term !in goalTerms && !goalPhrase.containsMatchIn(term.normalized()) &&
            requested.any { it.mentions(term) } && forbidden.none { it.mentions(term) }
    }.toMutableList()
    if (Regex("""\b(?:include|add|require|with)\s+(?:band |machine )?assisted pull ?ups?\b""").containsMatchIn(text) &&
        forbidden.none { it.mentions("assisted pull-up") }) {
        required.removeAll { movement(it) in setOf("pullup", "assistedpullup") }
        required.add("assisted pull-up")
    }
    val pattern = DayPattern.from(text)
    if (pattern.runSeconds != null) {
        required.removeAll { "treadmill" in it || it in listOf("run", "running", "jog", "jogging") }
        required.add("treadmill")
    }
    if (pattern.coreFinish) {
        required.removeAll { it.contains("core") || it in listOf("hold", "timed hold") }
        required.add("timed core")
    }
    if (pattern.strength != null) required.removeAll { it.contains("strength exercise") }
    val total = text.quantity("exercises? (?:each day|per day|per session|a day|daily)")
    val timedText = numberWord.replace(request.lowercase()) { quantities.indexOf(it.value).toString() }
        .replace(Regex("\\s+"), " ").replace(Regex("""(?<=\d)-(?=min|hour|hr)"""), " ")
        .replace(Regex("""\b(\d{1,3})\s*(?:hours?|hrs?|h)\s*(\d{1,2})\s*(?:minutes?|mins?|m)\b""")) {
            "${it.groupValues[1].toInt() * 60 + it.groupValues[2].toInt()} minutes"
        }
    val schedule = trainingSchedule(timedText, text.quantity("days?") ?: int("days"),
        if (pattern.runSeconds != null) 45 else int("minutes").takeIf { it in 5..180 } ?: 45,
        pattern, path("focuses").toList().map { it.asString("").trim() })
    val dedicated = schedule.sessions.filter { it.cardio }
    if (dedicated.isNotEmpty()) required.removeAll { term -> dedicated.any { it.required in term } }
    val count = total ?: pattern.total ?: if (schedule.sessions.any { it.kind != "training" }) 0 else int("count")
    return TrainingBrief(request, string("name"), schedule.sessions.size, schedule.sessions.maxOf { it.minutes },
        count, equipment, exclusions.joinToString(),
        required.distinctBy { movement(it) }.joinToString(), repeats.containsMatchIn(text),
        minVisits = schedule.visits.first, maxVisits = schedule.visits.last, sessions = schedule.sessions)
}

internal data class DayPattern(val runSeconds: Int?, val coreFinish: Boolean, val strength: Int?) {
    val total get() = strength?.plus(if (coreFinish) 1 else 0)?.plus(if (runSeconds == null) 0 else 1)

    companion object {
        fun from(request: String): DayPattern {
            val text = numberWord.replace(request.normalized()) { quantities.indexOf(it.value).toString() }
            val daily = Regex("""\b(?:each|every|per) (?:day|session|workout)\b|\bdaily\b""").containsMatchIn(text)
            if (!daily) return DayPattern(null, false, null)
            val start = text.split('.', ',', ';').firstOrNull {
                "treadmill" in it && Regex("""\b(first|start|begin)\b""").containsMatchIn(it) &&
                    Regex("""\b(run|running|jog|jogging)\b""").containsMatchIn(it)
            }
            val run = start?.quantity("min(?:ute)?s?")?.times(60)
            val hold = Regex("""\b(finish|end)\b[^.;]*\btimed core\b""").containsMatchIn(text)
            return DayPattern(run, hold, if (run != null || hold) text.quantity("strength exercises?") else null)
        }

        fun reviewed(brief: TrainingBrief): DayPattern {
            val hints = from(brief.request)
            val terms = brief.include.terms()
            return hints.copy(runSeconds = hints.runSeconds.takeIf { "treadmill" in terms },
                coreFinish = hints.coreFinish && "timed core" in terms)
        }
    }
}
