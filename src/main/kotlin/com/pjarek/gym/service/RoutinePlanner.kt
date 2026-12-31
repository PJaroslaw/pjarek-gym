package com.pjarek.gym.service

import com.pjarek.gym.model.DraftDay
import com.pjarek.gym.model.DraftItem
import com.pjarek.gym.model.Tracking
import com.pjarek.gym.model.TrainingBrief
import com.pjarek.gym.model.TrainingDraft
import com.pjarek.gym.repository.ExerciseRepository
import java.util.UUID
import org.springframework.stereotype.Service
import tools.jackson.databind.JsonNode

@Service
class RoutinePlanner(
    private val model: PlanningModel,
    private val search: ExerciseSearchService,
    private val exercises: ExerciseRepository,
    private val rules: DraftRules
) {
    val enabled get() = model.enabled

    fun interpret(request: String): TrainingBrief {
        require(request.isNotBlank() && request.length <= 1500) { "Describe your training in up to 1500 characters." }
        val result = model.ask("""
            Extract preferences. name is a short title. Default to 3 days and 45 minutes per day.
            count is total exercises per day, 0 if unspecified. Do not infer missing restrictions.
            Use comma-separated terms or empty strings. equipment is empty for unrestricted or full gym,
            otherwise list ALL allowed categories including body only if allowed. Categories: body only,
            bands, barbell, dumbbell, machine, cable, kettlebells, exercise ball, other.
            For no equipment use body only. Copy only explicit exclusions into exclude.
            For include copy only explicitly required exercise names. Omit goals, muscles and equipment.
            Leave both lists empty if none. Do not add unstated restrictions.
            Request: $request
        """.trimIndent(), fields(
            "name" to textField, "days" to number(1, 7), "minutes" to number(5, 180), "count" to number(0, 10),
            "equipment" to textField, "exclude" to textField, "include" to textField
        ))
        return result.toTrainingBrief(request)
    }

    fun generate(owner: UUID, brief: TrainingBrief, previous: TrainingDraft? = null, onlyDay: Int? = null,
                 change: String = ""): TrainingDraft {
        require(change.length <= 500) { "Use up to 500 characters for the change request." }
        val history = previous?.takeIf { it.brief.request == brief.request }?.refinements.orEmpty()
        val refinements = if (change.isBlank()) history else (history + change).takeLast(2)
        val latest = refinements.lastOrNull().orEmpty()
        val earlier = refinements.getOrNull(refinements.lastIndex - 1)
        return plan(owner, brief, previous, onlyDay, latest, earlier).copy(refinements = refinements)
    }

    private fun plan(owner: UUID, brief: TrainingBrief, previous: TrainingDraft?, onlyDay: Int?,
                     change: String, earlier: String?): TrainingDraft {
        require(onlyDay == null || (previous != null && onlyDay in previous.days.indices && previous.brief == brief))
        require(previous?.days?.drop(brief.days)?.none { day -> day.items.any { it.locked } } != false) {
            "Unlock exercises before removing their day."
        }
        val preferences = exercises.preferences(owner)
        val recent = if (brief.personalize) exercises.recentMovements(owner) else emptySet()
        val context = """
            Original goal: ${brief.request}
            Previous change: ${earlier.orEmpty()}
            Latest change: $change
            These reviewed rules take precedence: ${brief.days} days, at most ${brief.minutes} minutes each,
            ${if (brief.count == 0) "choose a suitable exercise count" else "exactly ${brief.count} exercises per day"}.
            Allowed equipment: ${brief.equipment.ifBlank { "full gym" }}. Exclude: ${brief.exclude}.
            Required across week: ${brief.include}. No repeats across days: ${brief.unique}.
        """.trimIndent()
        val split = outline(context, brief, previous, onlyDay)
        val choices = PlannerChoices(search, brief, preferences, recent, change)
        val pattern = DayPattern.reviewed(brief)
        val preserved = previous?.days.orEmpty().flatMapIndexed { index, day ->
            day.items.filter { it.locked || (onlyDay != null && index != onlyDay) }
        }
        val planned = preserved.toMutableList()
        choices.remember(preserved)
        val days = (0 until brief.days).map { index ->
            val old = previous?.days?.getOrNull(index)
            if (onlyDay != null && index != onlyDay) return@map requireNotNull(old)
            val blocked = if (brief.unique) planned.map { movement(it.name) }.toSet() else emptySet()
            val focus = split[if (onlyDay == null) index else 0]
            val needed = brief.include.terms().filter { term ->
                planned.none { matchesTerm(term, it.name, it.plan.tracking) }
            }
            val fixed = reserve(brief, pattern, old, choices, blocked, needed, if (onlyDay == null) brief.days - index else 1)
            val day = buildDay(brief, context, index, focus, old, choices, blocked, fixed, change)
            choices.remember(day.items)
            planned.addAll(day.items)
            day
        }
        return TrainingDraft(brief, days).also(rules::validate)
    }

    private fun reserve(brief: TrainingBrief, pattern: DayPattern, old: DraftDay?, choices: PlannerChoices,
                        blocked: Set<String>, needed: List<String>, daysLeft: Int): Map<Int, DraftItem> {
        val fixed = mutableMapOf<Int, DraftItem>()
        old?.items?.forEachIndexed { index, item -> if (item.locked) fixed[index] = item }
        val capacity = brief.count.takeIf { it > 0 } ?: 10
        require(fixed.size <= capacity) { "Unlock exercises before reducing the count." }
        fun place(index: Int, term: String, seconds: Int? = null) {
            val existing = fixed[index]
            if (existing == null) {
                fixed[index] = choices.reserve(term, blocked + fixed.values.map { movement(it.name) }, seconds)
            } else {
                require(matchesTerm(term, existing.name, existing.plan.tracking) &&
                    (seconds == null || existing.plan.targetSeconds == seconds)) {
                    "Unlock the exercise in the requested position for $term."
                }
            }
        }
        pattern.runSeconds?.let { place(0, "treadmill", it) }
        if (pattern.coreFinish) place(capacity - 1, "timed core")
        val remaining = needed.filter { term -> fixed.values.none { matchesTerm(term, it.name, it.plan.tracking) } }
        val share = (remaining.size + daysLeft - 1) / daysLeft
        val positions = (0 until capacity).filterNot(fixed::containsKey).take(capacity - fixed.size)
        remaining.take(share).zip(positions).forEach { (term, position) -> place(position, term) }
        return fixed.toSortedMap()
    }

    private fun outline(context: String, brief: TrainingBrief, previous: TrainingDraft?, onlyDay: Int?): List<JsonNode> {
        val size = if (onlyDay == null) brief.days else 1
        val current = previous?.days?.mapIndexed { i, day ->
            "Day ${i + 1}: ${day.items.joinToString { it.name }}"
        }.orEmpty().joinToString("\n")
        val response = model.ask("""
            $context
            Current plan: $current
            Design $size day(s) ${if (onlyDay == null) "for the week" else "only for day ${onlyDay + 1}"}.
            Give each a short name and 4–10 short English search terms for suitable movements or muscles
            in workout order. Support the main goal every day unless a different split was requested.
            For skill progression, include practice and complementary work. Avoid redundant variations.
            Use one or two words per term. Include alternatives. Vary days and balance fatigue.
        """.trimIndent(), fields("days" to sequenceOfItems(fields(
            "name" to textField, "terms" to sequenceOfItems(textField, 1, 10)
        ), size, size)))
        val days = response.path("days")
        require(days.isArray && days.size() == size) { "Unexpected number of days. Try generating again." }
        return days.toList()
    }

    private fun buildDay(brief: TrainingBrief, context: String, index: Int, focus: JsonNode, old: DraftDay?,
                         choices: PlannerChoices, blocked: Set<String>, fixed: Map<Int, DraftItem>, change: String): DraftDay {
        val min = maxOf(1, brief.count - fixed.size)
        val max = (if (brief.count == 0) 10 else brief.count) - fixed.size
        val name = focus.string("name")
        if (max == 0 || (brief.count == 0 && old != null && old.items.all { it.locked } && fixed.size == old.items.size)) {
            return DraftDay(old?.name ?: name, fixed.values.toList()).useBudget(brief, change)
        }
        val terms = focus.path("terms")
        require(terms.isArray && terms.size() in 1..10) { "Invalid day outline. Please retry." }
        val options = choices.options(terms.toList().map { it.asString("") },
            blocked, fixed.values, min)
        require(options.size >= min) { "Too few matches for day ${index + 1}. Adjust equipment or exclusions." }
        val menu = options.values.joinToString("\n") {
            val familiar = if (it.familiar) " · familiar" else ""
            "${it.id} ${it.name} (${it.tracking})$familiar"
        }
        val schema = fields("items" to sequenceOfItems(fields(
            "id" to mapOf("type" to "integer", "enum" to options.keys),
            "sets" to number(1, 10), "target" to number(1, 10800),
            "rest" to number(0, 300)
        ), min, minOf(max, options.size)))
        var feedback = ""
        repeat(2) { attempt ->
            val response = model.ask("""
                $context
                Day ${index + 1}: $name. Previous: ${old?.items.orEmpty().joinToString { it.name }}
                Already fixed in place, do not return these: ${fixed.values.map { it.name to it.seconds }} (seconds).
                Pick $min to ${minOf(max, options.size)} distinct IDs in exercise order.
                Prefer earlier suitable choices and familiar movements. Keep variety across days.
                Choose exercises supporting the main goal. Avoid redundant variations within a session.
                Aim for 75–90% of the time budget if useful, respecting explicit requests for shorter sessions.
                Use target for reps per set (typically 6–15), or seconds per set for TIMED/CARDIO.
                Use realistic working sets, usually 2–4. Return only the remaining exercises.
                CARDIO has one set. Rest seconds between sets. Allow 4 seconds per rep and 30s per transition.
                $feedback
                $menu
            """.trimIndent(), schema)
            try {
                val entries = response.path("items")
                require(entries.isArray && entries.size() in min..max) { "Check the number of exercises." }
                val items = entries.toList().map { node ->
                    val id = node.path("id").asLong(-1)
                    val choice = requireNotNull(options[id]) { "Choose only listed exercise IDs." }
                    choice.item(node.prescription(choice.tracking))
                }.toMutableList()
                require(items.distinctBy { it.id }.size == items.size) { "Choose distinct exercise IDs." }
                choices.balance(items, options, fixed.values)
                fixed.forEach { (slot, item) -> items.add(slot.coerceAtMost(items.size), item) }
                return DraftDay(name, items).useBudget(brief, change).also { rules.day(brief, it) }
            } catch (error: IllegalArgumentException) {
                if (attempt == 1) throw error
                feedback = "Correct this issue: ${error.message}"
            }
        }
        error("No generation attempt")
    }
}

private fun JsonNode.prescription(type: Tracking): PlanInput = PlanInput().apply {
    sets = int("sets")
    rest = int("rest")
    val value = int("target")
    require(value > 0) { "Provide a positive working target." }
    when {
        type == Tracking.CARDIO -> target = (if (value == 1) 300 else value).toString()
        type == Tracking.TIMED -> target = (if (value == 1) 30 else value).toString()
        sets == 1 && value == 1 -> sets = 3
        else -> {
            minReps = value
            maxReps = value
        }
    }
}

internal fun JsonNode.string(field: String) = path(field).asString("").trim()
internal fun JsonNode.int(field: String) = path(field).asInt(-1)
