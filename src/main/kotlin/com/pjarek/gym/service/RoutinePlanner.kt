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
            count is total exercises per day, 0 if unspecified. unique means no repeats across days.
            Use comma-separated terms or empty strings. equipment is empty for unrestricted or full gym,
            otherwise list ALL allowed categories including body only if allowed. Categories: body only,
            bands, barbell, dumbbell, machine, cable, kettlebells, exercise ball, other.
            exclude is forbidden exercise keywords or equipment, e.g. jumping, deadlift, bodyweight.
            include is only explicitly required movement keywords, e.g. treadmill, assisted pull-up.
            Request: $request
        """.trimIndent(), fields(
            "name" to textField, "days" to number(1, 7), "minutes" to number(5, 180), "count" to number(0, 10),
            "equipment" to textField, "exclude" to textField, "include" to textField,
            "unique" to mapOf("type" to "boolean")
        ))
        return TrainingBrief(request, result.string("name"), result.int("days"), result.int("minutes"), result.int("count"),
            result.string("equipment"), result.string("exclude"), result.string("include"), result.path("unique").asBoolean(false))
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
        val used = mutableSetOf<String>()
        val days = (0 until brief.days).map { index ->
            val old = previous?.days?.getOrNull(index)
            if (onlyDay != null && index != onlyDay) return@map requireNotNull(old)
            val reserved = previous?.days.orEmpty().flatMapIndexed { i, day ->
                if (i == index) emptyList() else day.items.filter { it.locked || onlyDay != null }
            }
            val blocked = if (brief.unique) used + reserved.map { movement(it.name) } else emptySet()
            val focus = split[if (onlyDay == null) index else 0]
            val day = buildDay(brief, context, index, focus, old, preferences, blocked, recent)
            used.addAll(day.items.map { movement(it.name) })
            day
        }
        return TrainingDraft(brief, days).also(rules::validate)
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
            in workout order. Use one or two words per term. Include alternatives. Vary days and balance fatigue.
        """.trimIndent(), fields("days" to sequenceOfItems(fields(
            "name" to textField, "terms" to sequenceOfItems(textField, 1, 10)
        ), size, size)))
        val days = response.path("days")
        require(days.isArray && days.size() == size) { "Unexpected number of days. Try generating again." }
        return days.toList()
    }

    private fun buildDay(brief: TrainingBrief, context: String, index: Int, focus: JsonNode, old: DraftDay?,
                         preferences: Map<Long, Tracking>, blocked: Set<String>, recent: Set<Long>): DraftDay {
        val locks = old?.items.orEmpty().withIndex().filter { it.value.locked }
        val lockedKeys = locks.map { movement(it.value.name) }
        val terms = focus.path("terms")
        require(terms.isArray && terms.size() in 1..10) { "Invalid day outline. Please retry." }
        val queries = (brief.include.terms() + terms.toList().map { it.asString("").trim() }).filter { it.length >= 2 }.distinct()
        val choices = queries.map { term ->
            search.searchLibrary(term.take(60)).filter { row ->
                val key = movement(row["name"].toString())
                key !in blocked && key !in lockedKeys && brief.allows(row, preferences[row["id"]] ?: Tracking.suggest(row))
            }.sortedByDescending { it["id"] in recent }.take(6)
        }
        // Interleave results so broad searches don't crowd out other movement patterns.
        val options = (0..5).flatMap { rank -> choices.mapNotNull { it.getOrNull(rank) } }
            .distinctBy { movement(it["name"].toString()) }.take(30).associateBy { it["id"] as Long }
        val min = (if (brief.count == 0) 1 else brief.count) - locks.size
        val max = (if (brief.count == 0) 10 else brief.count) - locks.size
        require(max >= 0) { "Unlock some exercises before reducing the count." }
        if (max == 0 || (locks.isNotEmpty() && locks.size == old?.items?.size && min <= 0)) return requireNotNull(old)
        require(options.size >= maxOf(min, 1)) { "Too few matches for day ${index + 1}. Adjust equipment or exclusions." }
        val menu = options.map { (id, row) ->
            val familiar = if (id in recent) " · familiar" else ""
            "$id ${row["name"]} (${preferences[id] ?: Tracking.suggest(row)})$familiar"
        }.joinToString("\n")
        val name = focus.string("name")
        val schema = fields("items" to sequenceOfItems(fields(
            "id" to mapOf("type" to "integer", "enum" to options.keys),
            "sets" to number(1, 10), "reps" to number(1, 100), "seconds" to number(1, 10800),
            "rest" to number(0, 300)
        ), maxOf(min, 1), minOf(max, options.size)))
        var feedback = ""
        repeat(2) { attempt ->
            val response = model.ask("""
                $context
                Day ${index + 1}: $name. Previous: ${old?.items.orEmpty().joinToString { it.name }}
                Already fixed in place, do not return these: ${locks.map { it.value.name to it.value.seconds }} (seconds).
                Pick ${maxOf(min, 1)} to ${minOf(max, options.size)} distinct IDs in exercise order.
                Prefer familiar movements when they fit the goal. Keep variety across days.
                Set reps per set or seconds per set for TIMED/CARDIO. Use 1 for unused fields.
                CARDIO has one set. Rest seconds between sets. Allow 4 seconds per rep and 30s per transition.
                $feedback
                $menu
            """.trimIndent(), schema)
            try {
                val entries = response.path("items")
                require(entries.isArray && entries.size() in maxOf(min, 1)..max) { "Check the number of exercises." }
                val items = entries.toList().map { node ->
                    val id = node.path("id").asLong(-1)
                    val row = requireNotNull(options[id]) { "Choose only listed exercise IDs." }
                    val plan = PlanInput().apply {
                        sets = node.int("sets")
                        minReps = node.int("reps")
                        maxReps = minReps
                        target = node.int("seconds").toString()
                        rest = node.int("rest")
                    }.plan(preferences[id] ?: Tracking.suggest(row))
                    DraftItem(id, row["name"].toString(), plan)
                }.toMutableList()
                locks.forEach { items.add(it.index.coerceAtMost(items.size), it.value) }
                return DraftDay(name, items).also { rules.day(brief, it) }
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
