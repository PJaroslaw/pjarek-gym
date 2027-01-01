package com.pjarek.gym.service

import com.pjarek.gym.model.DraftDay
import com.pjarek.gym.model.DraftItem
import com.pjarek.gym.model.SessionSpec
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

    fun warmUp() = model.warmUp()

    fun interpret(request: String): TrainingBrief {
        require(request.isNotBlank() && request.length <= 1500) { "Describe your training in up to 1500 characters." }
        val result = model.ask("""
            Extract preferences. name is a short title. Default to 3 days and 45 minutes per day.
            Give one short focus label per day in focuses. Respect dedicated cardio days and requested splits.
            Use the upper end of ranges for weekly visits and session minutes. Convert hours to minutes.
            count is total exercises per day, 0 if unspecified. Do not infer missing restrictions.
            Use comma-separated terms or empty strings. equipment is empty for unrestricted or full gym,
            otherwise list ALL allowed categories including body only if allowed. Categories: body only,
            bands, barbell, dumbbell, machine, cable, kettlebells, exercise ball, other.
            For no equipment use body only. Copy only explicit exclusions into exclude.
            For include copy only explicitly required exercise names. Omit goals, muscles and equipment.
            Treat "I want" followed by named lifts as an explicit list. Preserve equipment in each name.
            Leave both lists empty if none. Do not add unstated restrictions.
            Request: $request
        """.trimIndent(), fields(
            "name" to textField, "days" to number(1, 7), "minutes" to number(5, 180), "count" to number(0, 10),
            "focuses" to sequenceOfItems(textField, 1, 7), "equipment" to textField, "exclude" to textField, "include" to textField
        ))
        return result.toTrainingBrief(request, request.listedExercises(search))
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
        require(previous == null || previous.days.size == brief.days || previous.days.none { d -> d.items.any { it.locked } }) {
            "Unlock exercises before changing the number of sessions."
        }
        val cardioCount = brief.sessions.count { it.cardio }
        require(cardioCount <= brief.maxVisits && (cardioCount == brief.days || cardioCount < brief.maxVisits)) {
            "The cardio sessions fill all available visits. Increase weekly visits or remove a cardio session."
        }
        val preferences = exercises.preferences(owner)
        val recent = if (brief.personalize) exercises.recentMovements(owner) else emptySet()
        val context = """
            Original goal: ${brief.request}
            Previous change: ${earlier.orEmpty()}
            Latest change: $change
            The reviewed split takes precedence. ${brief.minVisits}–${brief.maxVisits} visits per week.
            Allowed equipment: ${brief.equipment.ifBlank { "full gym" }}. Exclude: ${brief.exclude}.
            Required across the routine: ${brief.include}. No repeats across sessions: ${brief.unique}.
        """.trimIndent()
        val indices = (0 until brief.days).filter { onlyDay == null || it == onlyDay }
        val training = indices.filterNot { brief.session(it).cardio }
        val split = if (training.isEmpty()) emptyList() else outline(context, brief, previous, training)
        val pattern = DayPattern.reviewed(brief)
        val known = MutableList(brief.days) { index ->
            previous?.days?.getOrNull(index)?.items.orEmpty().filter { it.locked || index !in indices }
        }
        val muscles = mutableMapOf<Long, Set<String>>()
        val balance = TrainingSplitBalancer(brief) { id ->
            muscles.getOrPut(id) { exercises.find(id)["primary_muscles"].toString().terms().toSet() }
        }
        val assigned = brief.sessions.flatMap { it.required.terms() }.toSet()
        var lastDay = emptyList<DraftItem>()
        val days = (0 until brief.days).map { index ->
            val old = previous?.days?.getOrNull(index)
            if (index !in indices) return@map requireNotNull(old)
            val spec = brief.session(index)
            val daily = brief.copy(minutes = spec.minutes)
            val planned = known.flatten()
            val splitDay = balance.day(index, known, training.filter { it >= index })
            val choices = PlannerChoices(search, daily, preferences, recent, change, spec, splitDay)
            choices.remember(planned, if (onlyDay == null) lastDay else previous?.days?.getOrNull(index - 1)?.items.orEmpty())
            val blocked = if (brief.unique) buildSet {
                addAll(planned.map { movement(it.name) })
                // Leave exact lifts assigned to a later session available for that day.
                for (later in training.filter { it > index }) {
                    addAll(brief.session(later).required.terms().map(::movement))
                }
            } else emptySet()
            val day = if (spec.cardio) {
                val locked = old?.items.orEmpty().filter { it.locked }
                require(locked.size <= 1) { "Unlock extra movements before switching to a cardio session." }
                val activity = locked.singleOrNull() ?: choices.reserve(spec.required, blocked, spec.minutes * 60)
                DraftDay(spec.focus.ifBlank { "Cardio" }, listOf(activity))
            } else {
                val needed = brief.include.terms().filter { term ->
                    term !in assigned && planned.none { matchesTerm(term, it.name, it.plan.tracking) }
                }
                val position = training.indexOf(index)
                val fixed = reserve(daily, pattern, old, choices, blocked, needed, training.size - position, spec)
                buildDay(daily, context, index, split[position], old, choices, blocked, fixed, change)
            }
            lastDay = day.items
            known[index] = day.items
            day
        }
        return TrainingDraft(brief, days).also(rules::validate)
    }

    private fun reserve(brief: TrainingBrief, pattern: DayPattern, old: DraftDay?, choices: PlannerChoices,
                        blocked: Set<String>, needed: List<String>, daysLeft: Int, spec: SessionSpec): Map<Int, DraftItem> {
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
        for (term in spec.required.terms()) {
            if (fixed.values.any { matchesTerm(term, it.name, it.plan.tracking) }) continue
            val slot = (0 until capacity).firstOrNull { it !in fixed }
            require(slot != null && fixed.size < capacity) { "Increase the exercise count or remove a required movement in ${spec.focus}." }
            place(slot, term)
        }
        require(spec.kind != "strength" || fixed.values.none { it.plan.tracking.timed } || pattern.runSeconds != null || pattern.coreFinish) {
            "Choose Mixed for ${spec.focus} to include timed movements."
        }
        val remaining = needed.filter { term -> fixed.values.none { matchesTerm(term, it.name, it.plan.tracking) } }
        val share = (remaining.size + daysLeft - 1) / daysLeft
        val positions = (0 until capacity).filterNot(fixed::containsKey).take(capacity - fixed.size)
        val slots = choices.splitDay?.weeklySlots(remaining, positions)
            ?: remaining.take(share).zip(positions)
        slots.forEach { (term, position) -> place(position, term) }
        return fixed.toSortedMap()
    }

    private fun outline(context: String, brief: TrainingBrief, previous: TrainingDraft?, training: List<Int>): List<JsonNode> {
        val size = training.size
        val order = training.joinToString("\n") { index ->
            val day = brief.session(index)
            "Session ${index + 1}: ${day.kind}, ${day.focus.ifBlank { "choose focus" }}, up to ${day.minutes} minutes. Include ${day.required}."
        }
        val current = previous?.days?.mapIndexed { i, day ->
            "Day ${i + 1}: ${day.items.joinToString { it.name }}"
        }.orEmpty().joinToString("\n")
        val response = model.ask("""
            $context
            Current plan: $current
            Design exactly $size sessions in this order. Omit dedicated cardio days handled separately.
            $order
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
        val spec = brief.session(index)
        val count = when {
            brief.count > 0 -> brief.count..brief.count
            spec.kind == "strength" -> automaticCount(spec.minutes)
            else -> 1..automaticCount(spec.minutes).last
        }
        val min = maxOf(1, count.first - fixed.size)
        val max = (count.last - fixed.size).coerceAtLeast(0)
        val reserved = fixed.values.associate { it.id to exercises.find(it.id) }
        val compounds = reserved.filterValues { it["mechanic"] == "compound" }.keys
        fun primary(id: Long) = reserved.getValue(id)["primary_muscles"].toString()
        val name = spec.focus.ifBlank { focus.string("name") }
        if (max == 0 || (brief.count == 0 && old != null && old.items.all { it.locked } && fixed.size == old.items.size)) {
            return DraftDay(spec.focus.ifBlank { old?.name ?: name }, fixed.values.toList())
                .withTrainingTitle(spec) { primary(it).terms().toSet() }
                .useBudget(brief, change, spec.minimum, compounds)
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
        val limits = PrescriptionLimits(brief.request, change)
        var feedback = ""
        repeat(2) { attempt ->
            val response = model.ask("""
                $context
                Session ${index + 1}: $name (${spec.kind}), ${spec.minimum}–${spec.minutes} minutes.
                Previous: ${old?.items.orEmpty().joinToString { it.name }}
                Already fixed in place, do not return these: ${fixed.values.map { it.name to it.seconds }} (seconds).
                Pick $min to ${minOf(max, options.size)} distinct IDs in exercise order.
                Prefer earlier suitable choices and familiar movements. Keep variety across days.
                Spread work across all requested muscles, matching the athlete's level.
                Start with conventional compound lifts, then accessories. Avoid redundant variations.
                Allow up to 10 minutes for warming up and 2 minutes per equipment change.
                Use target for reps per set (typically 6–15), or seconds per set for TIMED/CARDIO.
                Use realistic working sets, usually 2–4. Return only the remaining exercises.
                CARDIO has one set. Rest 120–180s for heavy lifts, 60–90s for isolation, 30–60s for beginner floor work.
                For pull-up goals start with practice and include complementary rows, arm or core exercises.
                $feedback
                $menu
            """.trimIndent(), schema)
            try {
                val entries = response.path("items")
                require(entries.isArray && entries.size() in min..max) { "Check the number of exercises." }
                val items = entries.toList().map { node ->
                    val id = node.path("id").asLong(-1)
                    val choice = requireNotNull(options[id]) { "Choose only listed exercise IDs." }
                    choice.item(limits.read(node, choice.tracking))
                }.toMutableList()
                require(items.distinctBy { it.id }.size == items.size) { "Choose distinct exercise IDs." }
                choices.balance(items, options, fixed.values, ::primary)
                val secondary = if (choices.splitDay == null) emptySet() else (items + fixed.values).filter {
                    choices.splitDay.isSecondary(movementFamily(it.name), options[it.id]?.primary ?: primary(it.id).terms().toSet())
                }.map { it.id }.toSet()
                val lifts = compounds + items.filter { options.getValue(it.id).compound }.map { it.id }
                if (items.none { it.plan.tracking.timed }) {
                    items.sortWith(compareByDescending<DraftItem> { options.getValue(it.id).priority == Relevance.PRACTICE }
                        .thenByDescending { options.getValue(it.id).mainLift }
                        .thenByDescending { it.id in lifts }
                        .thenBy { it.id in secondary }
                        .thenByDescending { options.getValue(it.id).priority }
                        .thenByDescending { options.getValue(it.id).family.endsWith(" press") })
                }
                fixed.forEach { (slot, item) -> items.add(slot.coerceAtMost(items.size), item) }
                return DraftDay(name, items)
                    .withTrainingTitle(spec) { options[it]?.primary ?: primary(it).terms().toSet() }
                    .useBudget(brief, change, spec.minimum, lifts, secondary)
                    .also { rules.day(brief, it, spec) }
            } catch (error: IllegalArgumentException) {
                if (attempt == 1) throw error
                feedback = "Correct this issue: ${error.message}"
            }
        }
        error("No generation attempt")
    }
}

internal fun JsonNode.string(field: String) = path(field).asString("").trim()
internal fun JsonNode.int(field: String) = path(field).asInt(-1)
