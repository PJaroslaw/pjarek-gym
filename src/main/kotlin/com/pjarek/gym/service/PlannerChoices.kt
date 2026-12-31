package com.pjarek.gym.service

import com.pjarek.gym.model.DraftItem
import com.pjarek.gym.model.SessionSpec
import com.pjarek.gym.model.Tracking
import com.pjarek.gym.model.TrainingBrief

internal data class PlannerChoice(
    val id: Long, val name: String, val tracking: Tracking,
    val familiar: Boolean, val family: String, val primary: Set<String>, val priority: Relevance,
    val compound: Boolean = false
) {
    val key = movement(name)
    val mainLift = compound && family in setOf("chest press", "row", "pull-up", "pulldown", "squat", "leg press", "deadlift")

    fun item(input: PlanInput) = DraftItem(id, name, input.plan(tracking))

    fun defaultItem(seconds: Int? = null) = item(PlanInput().apply {
        target = (seconds ?: if (this@PlannerChoice.tracking == Tracking.CARDIO) 300 else 30).toString()
        rest = if (this@PlannerChoice.tracking == Tracking.TIMED) 30 else 60
    })
}

private val basicFamilies = setOf(
    "chest press", "shoulder press", "lateral raise", "triceps extension", "chest fly", "push-up", "dip",
    "pull-up", "pulldown", "row", "shrug", "arm curl", "pullover", "squat", "leg press", "deadlift",
    "hip extension", "leg curl", "leg extension", "calf raise", "lunge", "step-up"
)

internal class PlannerChoices(
    private val search: ExerciseSearchService,
    private val brief: TrainingBrief,
    private val preferences: Map<Long, Tracking>,
    private val recent: Set<Long>,
    change: String,
    private val session: SessionSpec = SessionSpec("", brief.minutes)
) {
    private val cache = mutableMapOf<String, List<Map<String, Any?>>>()
    private val pattern = DayPattern.reviewed(brief)
    private val alreadyChosen = mutableSetOf<String>()
    private val focus = TrainingFocus(brief, change, session)

    fun remember(items: List<DraftItem>) {
        alreadyChosen.addAll(items.map { movement(it.name) })
    }

    private fun candidates(query: String, strength: Boolean, required: Boolean = false): List<PlannerChoice> {
        val rows = cache.getOrPut(query) { search.searchLibrary(query) }
        return rows.mapNotNull { row ->
            val id = row["id"] as Long
            val type = preferences[id] ?: Tracking.suggest(row)
            if (strength && (type.timed || row["category"] !in strengthCategories)) return@mapNotNull null
            if (!brief.allows(row, type)) return@mapNotNull null
            val name = row["name"].toString()
            val family = movementFamily(name)
            if (!required && !focus.allowsSuggestion(name, family, row["difficulty"].toString(),
                    row["category"].toString())) return@mapNotNull null
            val primary = row["primary_muscles"].toString().terms().toSet()
            if (!required && focus.movementSplit && primary.none { it in focus.muscles }) return@mapNotNull null
            PlannerChoice(id, name, type, id in recent, family, primary, focus.relevance(family, primary),
                row["mechanic"] == "compound")
        }.sortedWith(compareBy<PlannerChoice> { it.key in alreadyChosen }.thenByDescending { it.familiar })
    }

    fun reserve(term: String, blocked: Set<String>, seconds: Int? = null): DraftItem {
        val query = if (term == "timed core") "abdominals" else term.take(100)
        val choice = candidates(query, false, required = true).firstOrNull {
            it.key !in blocked && matchesTerm(term, it.name, it.tracking) &&
                (seconds == null || (it.tracking == Tracking.CARDIO && (session.cardio || it.name.contains("running", true))))
        }
        requireNotNull(choice) { "No eligible match for $term. Check allowed equipment and required movements." }
        return choice.defaultItem(seconds)
    }

    fun options(terms: List<String>, blocked: Set<String>, fixed: Collection<DraftItem>, minimum: Int): Map<Long, PlannerChoice> {
        val strength = session.kind == "strength" || pattern.strength != null || focus.preferLifts
        val queries = terms.map { it.trim().lowercase().take(60) }.filter { it.length >= 2 }.distinct()
        val unavailable = blocked + fixed.map { movement(it.name) }
        fun eligible(query: String) = candidates(query, strength).filterNot {
            it.key in unavailable || (focus.assistedPractice && it.family == "pull-up" && it.tracking == Tracking.ADDED)
        }
        val sessionQueries = session.focus.lowercase().split(Regex("""[,+/&]""")).map { it.trim().take(60) }.filter { it.length >= 2 }
        val results = (focus.queries + sessionQueries + queries).distinct().map { query ->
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
                .thenByDescending { it.familiar }.thenByDescending { it.key in focus.preferred }
        )
        val diverse = ordered.filterNot { it.family in used }.distinctBy { it.family }
        val relevant = diverse.filter { it.priority != Relevance.OTHER }
        val enoughSupport = relevant.size >= minimum + 2 && relevant.any { it.priority == Relevance.SUPPORT }
        val basics = diverse.filter { it.family in basicFamilies }
        val preferred = basics.filter { it.key in focus.preferred || it.familiar }
        val menu = when {
            focus.movementSplit && preferred.size >= maxOf(automaticCount(session.minutes).last - fixed.size, minimum) -> preferred
            focus.movementSplit && basics.size >= minimum -> basics
            diverse.size < minimum -> (diverse + ordered).distinctBy { it.key }.take(minimum)
            focus.balanceDaily && brief.count > 0 && enoughSupport -> relevant
            else -> diverse
        }
        return menu.take(30).associateBy { it.id }
    }

    fun balance(items: MutableList<DraftItem>, options: Map<Long, PlannerChoice>, fixed: Collection<DraftItem>,
                fixedMuscles: (Long) -> String) {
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
        }
        if (focus.muscles.size > 1) {
            val reserved = fixed.map { fixedMuscles(it.id).terms().toSet() }
            distribute(selected, options.values, reserved)
            if (focus.movementSplit && selected.none { it.mainLift }) {
                // Keep muscle coverage while replacing an accessory with a main lift.
                for (lift in options.values.filter { it.mainLift }) {
                    val index = selected.indexOfFirst { it.primary == lift.primary }
                    if (index < 0) continue
                    selected[index] = lift
                    break
                }
            }
        }
        selected.forEachIndexed { index, choice ->
            val original = items[index]
            if (choice.id != original.id) {
                items[index] = if (!original.plan.tracking.timed && !choice.tracking.timed) {
                    DraftItem(choice.id, choice.name, original.plan.copy(tracking = choice.tracking))
                } else choice.defaultItem()
            }
        }
    }

    private fun distribute(selected: MutableList<PlannerChoice>, options: Collection<PlannerChoice>,
                           reserved: List<Set<String>>) {
        val minimum = maxOf(1, (selected.size + reserved.size) / (focus.muscles.size + 1))
        repeat(selected.size) {
            val primary = reserved + selected.map { it.primary }
            val counts = focus.muscles.associateWith { muscle -> primary.count { muscle in it } }
            val available = options.filterNot { it in selected }
            val target = counts.keys.filter { muscle -> available.any { muscle in it.primary } }
                .minByOrNull { counts.getValue(it) } ?: return
            val low = counts.getValue(target)
            // Replace an overrepresented movement first, then use a support slot for an unmet goal.
            fun coverage(index: Int): Int = selected[index].primary.mapNotNull(counts::get).minOrNull() ?: 0
            val surplus = selected.indices.filter {
                selected[it].priority == Relevance.PRIMARY && coverage(it) > low + 1
            }.maxByOrNull(::coverage)
            val replace = surplus ?: selected.indices.firstOrNull {
                low < minimum && selected[it].priority < Relevance.PRIMARY
            } ?: return
            selected[replace] = available.first { target in it.primary }
        }
    }
}

internal val strengthCategories = setOf("strength", "powerlifting", "olympic weightlifting", "strongman")
