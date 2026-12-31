package com.pjarek.gym.service

import com.pjarek.gym.model.DraftItem
import com.pjarek.gym.model.Tracking
import com.pjarek.gym.model.TrainingBrief

internal data class PlannerChoice(val id: Long, val name: String, val tracking: Tracking, val familiar: Boolean) {
    val key = movement(name)

    fun item(input: PlanInput) = DraftItem(id, name, input.plan(tracking))
}

internal class PlannerChoices(
    private val search: ExerciseSearchService,
    private val brief: TrainingBrief,
    private val preferences: Map<Long, Tracking>,
    private val recent: Set<Long>
) {
    private val cache = mutableMapOf<String, List<Map<String, Any?>>>()
    private val pattern = DayPattern.reviewed(brief)
    private val alreadyChosen = mutableSetOf<String>()
    private val focus = listOf("chest", "shoulders", "biceps", "triceps", "quadriceps", "glutes", "lats", "abdominals")
        .filter { brief.request.contains(it, true) }
    private val preferLifts = brief.request.contains("hypertrophy", true) ||
        (focus.isNotEmpty() && "bodyweight" in brief.exclude.terms())

    fun remember(items: List<DraftItem>) {
        alreadyChosen.addAll(items.map { movement(it.name) })
    }

    private fun candidates(query: String, strength: Boolean): List<PlannerChoice> {
        val rows = cache.getOrPut(query) { search.searchLibrary(query) }
        val ranked = rows.sortedByDescending { row ->
            val muscles = row["primary_muscles"].toString()
            focus.any { muscles.contains(it, true) }
        }
        return ranked.mapNotNull { row ->
            val id = row["id"] as Long
            val type = preferences[id] ?: Tracking.suggest(row)
            if (strength && (type.timed || row["category"] !in strengthCategories)) return@mapNotNull null
            if (!brief.allows(row, type)) return@mapNotNull null
            PlannerChoice(id, row["name"].toString(), type, id in recent)
        }.sortedWith(compareBy<PlannerChoice> { it.key in alreadyChosen }.thenByDescending { it.familiar })
    }

    fun reserve(term: String, blocked: Set<String>, seconds: Int? = null): DraftItem {
        val query = if (term == "timed core") "abdominals" else term.take(100)
        val choice = candidates(query, false).firstOrNull {
            it.key !in blocked && matchesTerm(term, it.name, it.tracking) &&
                (seconds == null || (it.tracking == Tracking.CARDIO && it.name.contains("running", true)))
        }
        requireNotNull(choice) { "No eligible match for $term. Check allowed equipment and required movements." }
        return choice.item(PlanInput().apply {
            target = (seconds ?: if (choice.tracking == Tracking.CARDIO) 300 else 30).toString()
            rest = if (choice.tracking == Tracking.TIMED) 30 else 60
        })
    }

    fun options(terms: List<String>, blocked: Set<String>, minimum: Int): Map<Long, PlannerChoice> {
        val strength = pattern.strength != null || preferLifts
        val queries = terms.map { it.trim().lowercase().take(60) }.filter { it.length >= 2 }.distinct()
        val muscles = if (brief.request.contains("core", true) && pattern.strength == null) focus + "abdominals" else focus
        val results = (muscles + queries).distinct().map { query ->
            candidates(query, strength).filter { it.key !in blocked }.take(6)
        }
        // Interleave results so broad searches don't crowd out other movement patterns.
        val ranked = (0..5).flatMap { rank -> results.mapNotNull { it.getOrNull(rank) } }
        val additional = if (ranked.distinctBy { it.key }.size < minimum) {
            (muscles + listOf("squat", "pushup", "glutes", "abdominals", "row")).flatMap { query ->
                candidates(query, true).filter { it.key !in blocked }
            }
        } else emptyList()
        return (ranked + additional).distinctBy { it.key }.sortedBy { it.key in alreadyChosen }.take(30).associateBy { it.id }
    }
}

internal val strengthCategories = setOf("strength", "powerlifting", "olympic weightlifting", "strongman")
