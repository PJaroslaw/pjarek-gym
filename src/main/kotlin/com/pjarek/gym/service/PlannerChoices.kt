package com.pjarek.gym.service

import com.pjarek.gym.model.DraftItem
import com.pjarek.gym.model.Tracking
import com.pjarek.gym.model.TrainingBrief

internal data class PlannerChoice(
    val id: Long, val name: String, val tracking: Tracking,
    val familiar: Boolean, val family: String, val priority: Relevance
) {
    val key = movement(name)

    fun item(input: PlanInput) = DraftItem(id, name, input.plan(tracking))

    fun defaultItem(seconds: Int? = null) = item(PlanInput().apply {
        target = (seconds ?: if (this@PlannerChoice.tracking == Tracking.CARDIO) 300 else 30).toString()
        rest = if (this@PlannerChoice.tracking == Tracking.TIMED) 30 else 60
    })
}

internal class PlannerChoices(
    private val search: ExerciseSearchService,
    private val brief: TrainingBrief,
    private val preferences: Map<Long, Tracking>,
    private val recent: Set<Long>,
    change: String
) {
    private val cache = mutableMapOf<String, List<Map<String, Any?>>>()
    private val pattern = DayPattern.reviewed(brief)
    private val alreadyChosen = mutableSetOf<String>()
    private val focus = TrainingFocus(brief, change)

    fun remember(items: List<DraftItem>) {
        alreadyChosen.addAll(items.map { movement(it.name) })
    }

    private fun candidates(query: String, strength: Boolean): List<PlannerChoice> {
        val rows = cache.getOrPut(query) { search.searchLibrary(query) }
        return rows.mapNotNull { row ->
            val id = row["id"] as Long
            val type = preferences[id] ?: Tracking.suggest(row)
            if (strength && (type.timed || row["category"] !in strengthCategories)) return@mapNotNull null
            if (!brief.allows(row, type)) return@mapNotNull null
            val name = row["name"].toString()
            val family = movementFamily(name)
            PlannerChoice(id, name, type, id in recent, family, focus.relevance(family, row["primary_muscles"].toString()))
        }.sortedWith(compareBy<PlannerChoice> { it.key in alreadyChosen }.thenByDescending { it.familiar })
    }

    fun reserve(term: String, blocked: Set<String>, seconds: Int? = null): DraftItem {
        val query = if (term == "timed core") "abdominals" else term.take(100)
        val choice = candidates(query, false).firstOrNull {
            it.key !in blocked && matchesTerm(term, it.name, it.tracking) &&
                (seconds == null || (it.tracking == Tracking.CARDIO && it.name.contains("running", true)))
        }
        requireNotNull(choice) { "No eligible match for $term. Check allowed equipment and required movements." }
        return choice.defaultItem(seconds)
    }

    fun options(terms: List<String>, blocked: Set<String>, fixed: Collection<DraftItem>, minimum: Int): Map<Long, PlannerChoice> {
        val strength = pattern.strength != null || focus.preferLifts
        val queries = terms.map { it.trim().lowercase().take(60) }.filter { it.length >= 2 }.distinct()
        val unavailable = blocked + fixed.map { movement(it.name) }
        fun eligible(query: String) = candidates(query, strength).filterNot {
            it.key in unavailable || (focus.assistedPractice && it.family == "pull-up" && it.tracking == Tracking.ADDED)
        }
        val results = (focus.queries + queries).distinct().map { query ->
            eligible(query).sortedByDescending { it.priority }.take(12)
        }
        val ranked = (0..11).flatMap { rank -> results.mapNotNull { it.getOrNull(rank) } }
        val used = fixed.map { movementFamily(it.name) }.toSet()
        val pool = ranked.toMutableList()
        if (ranked.map { it.family }.toSet().minus(used).size < minimum) {
            listOf("squat", "pushup", "glutes", "abdominals", "row").forEach { pool.addAll(eligible(it)) }
        }
        val ordered = pool.distinctBy { it.key }.sortedWith(
            compareByDescending<PlannerChoice> { it.priority }.thenBy { it.key in alreadyChosen }
        )
        val diverse = ordered.filterNot { it.family in used }.distinctBy { it.family }
        val relevant = diverse.filter { it.priority != Relevance.OTHER }
        val enoughSupport = relevant.size >= minimum + 2 && relevant.any { it.priority == Relevance.SUPPORT }
        val menu = when {
            diverse.size < minimum -> (diverse + ordered).distinctBy { it.key }.take(minimum)
            focus.balanceDaily && brief.count > 0 && enoughSupport -> relevant
            else -> diverse
        }
        return menu.take(30).associateBy { it.id }
    }

    fun balance(items: MutableList<DraftItem>, options: Map<Long, PlannerChoice>, fixed: Collection<DraftItem>) {
        if (!focus.balanceDaily) return
        val selected = items.map { options.getValue(it.id) }.toMutableList()
        val required = (items.size + 1) / 2
        val hasPullUp = fixed.any { movementFamily(it.name) == "pull-up" }
        for (candidate in options.values) {
            val needsPull = focus.pullUps && !hasPullUp && selected.none { it.priority == Relevance.PRACTICE }
            if (!needsPull && selected.count { it.priority >= Relevance.PRIMARY } >= required) break
            if (candidate.priority < Relevance.PRIMARY || candidate in selected) continue
            val slot = selected.indices.minBy { selected[it].priority }
            if (selected[slot].priority >= candidate.priority) break
            selected[slot] = candidate
            items[slot] = candidate.defaultItem()
        }
    }
}

internal val strengthCategories = setOf("strength", "powerlifting", "olympic weightlifting", "strongman")
