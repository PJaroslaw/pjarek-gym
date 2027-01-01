package com.pjarek.gym.service

import com.pjarek.gym.model.TrainingBrief
import tools.jackson.databind.JsonNode

private val quantities = listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten")
private val numberWord = Regex("\\b(${quantities.joinToString("|")})\\b")
private val negative = Regex("""\b(?:no|without|avoid|exclude|excluding|never|(?:do not|don't|must not) (?:use|want|include|add))\s+([^.;\n]+)""")
private val repeats = Regex("""\b(no (?:repeats?|duplicates?)|(?:never|do not|don't) repeat|unique exercises|different exercises (?:each|every|across))\b""")
private val withoutGear = Regex("""\b(no equipment|without (?:any )?equipment|equipment free|body ?weight only)\b""")
private val goalTerms = setOf("core", "cardio", "shoulders", "chest", "legs", "back", "arms", "push", "pull",
    "upper body", "lower body", "full body", "upper", "lower", "abs")
private val goalPhrase = Regex("""\b(progressions?|progress|improvements?|goals?|hypertrophy|endurance|fitness|strength|training|practice|workouts?|focus|sessions?|exercises?)\b""")
private val inclusion = Regex("""\b(include|including|must|require|add|start|finish|begin|end|with|every|each)\b""")
private val trailingRequirement = Regex("""\b((?:each|every) (?:day|session|workout)|daily|(?:is |are )?required)\b""")

private fun String.normalized() = lowercase().replace('’', '\'').replace('-', ' ').replace(Regex("\\s+"), " ").trim()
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

private val exerciseList = Regex(
    """\b(?:i (?:also )?want|i(?:'d| would) like|include|including|add|require|must have)\b\s*:?\s*(?:to (?:include|add|do|have) )?(?:(?:the following )?(?:exercises|lifts):? )?"""
)
private val negatedCue = Regex("""\b(?:not|never|don't|avoid|without|don't want|do not want)(?: to)?$""")
private val goalStart = Regex("""^(?:to )?(?:improve|increase|master|practice|focus on|work on|get better at)\b""")
private val listSeparator = Regex("""\s*(?:,|&|\band\b)\s*""")
private val listEnd = Regex("""\b(?:but|without|except|avoid|exclude|instead of|no|not|don't)\b""")
private val listSuffix = Regex("""\s+(?:(?:in|on|as part of) (?:the |my )?(?:routine|plan|workouts?)|(?:to be )?included|required)$""")

/** Only promote whole catalog names. A fuzzy hit on part of a goal is not a requirement. */
internal fun String.listedExercises(search: ExerciseSearchService): List<String> {
    val names = mutableSetOf<String>()
    for (sentence in split('.', ';', '!', '?', '\n').map { it.normalized() }) {
        for (cue in exerciseList.findAll(sentence)) {
            val prefix = sentence.take(cue.range.first).trimEnd()
            if (negatedCue.containsMatchIn(prefix)) continue
            val positive = sentence.substring(cue.range.last + 1).split(listEnd, limit = 2).first()
            if (" or " in positive || goalStart.containsMatchIn(positive)) continue
            for (part in positive.split(listSeparator)) {
                val name = part.trim().removePrefix("a ").removePrefix("the ").replace(listSuffix, "")
                if (name.length in 2..100 && name !in goalTerms && !goalPhrase.containsMatchIn(name)) names.add(name)
            }
        }
    }
    return names.take(12).mapNotNull { name ->
        val query = if (movement(name) == "deadlift") "barbell deadlift" else name
        val exact = movement(query)
        search.search(query).mapNotNull { it["name"] as? String }
            .firstOrNull { movement(it) == exact && ',' !in it }?.lowercase()
    }
}

private fun String.quantity(unit: String): Int? =
    Regex("\\b(\\d{1,3})\\s+(?:$unit)\\b").find(this)?.groupValues?.get(1)?.toInt()

/** Only model suggestions supported by the request become hard constraints. Reviewed fields remain editable. */
internal fun JsonNode.toTrainingBrief(request: String, listed: List<String> = emptyList()): TrainingBrief {
    val source = request.normalized()
    val text = numberWord.replace(source) { quantities.indexOf(it.value).toString() }
    val forbidden = request.split('.', ';', '!', '?', '\n').flatMap { sentence ->
        negative.findAll(sentence.normalized()).map {
            val clause = it.groupValues[1].removePrefix("to include ").removePrefix("to add ")
                .substringBefore(" but ").substringBefore(" then ")
            exerciseList.findAll(clause).firstOrNull { cue -> cue.range.first > 0 }
                ?.let { cue -> clause.take(cue.range.first) } ?: clause
        }
    }
    val noGear = withoutGear.containsMatchIn(text)
    val equipmentText = listed.fold(text) { value, name -> value.replace(name.normalized(), "") }
    val equipment = when {
        noGear -> "body only"
        "full gym" in text || "commercial gym" in text -> ""
        else -> string("equipment").terms().filter { term ->
            (equipmentText.mentions(term) || term == "body only" && text.mentions("bodyweight")) &&
                forbidden.none { it.mentions(term) }
        }.joinToString()
    }
    val exclusions = (string("exclude").terms() + listOf("jumping", "deadlift", "bench press", "barbell", "bodyweight"))
        .filter { term -> forbidden.any { it.mentions(term) } }
        .filterNot { it in listOf("equipment", "furniture", "repeats", "duplicates") || noGear && it == "bodyweight" }
        .distinctBy { movement(it) }
    val requested = request.requestedMovements()
    val required = listed.filterNot { name ->
        forbidden.any { it.mentions(name) } || exclusions.any { name.normalized().mentions(it) }
    }.toMutableList()
    val suggested = string("include").terms().filter { term ->
        term.normalized() !in goalTerms && !goalPhrase.containsMatchIn(term.normalized()) &&
            required.none { it.normalized().mentions(term) || movement(it) == movement(term) } &&
            requested.any { it.mentions(term) } && forbidden.none { it.mentions(term) }
    }
    required.addAll(suggested)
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
