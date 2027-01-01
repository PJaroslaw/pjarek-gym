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
    val mainLift = compound && family in mainLifts

    fun item(input: PlanInput) = DraftItem(id, name, input.plan(tracking))

    fun defaultItem(seconds: Int? = null) = item(PlanInput().apply {
        target = (seconds ?: if (this@PlannerChoice.tracking == Tracking.CARDIO) 300 else 30).toString()
        rest = if (this@PlannerChoice.tracking == Tracking.TIMED) 30 else 60
    })
}

private val mainLifts = setOf("chest press", "shoulder press", "row", "pull-up", "pulldown", "squat", "leg press", "deadlift")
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
    private val session: SessionSpec = SessionSpec("", brief.minutes),
    val splitDay: TrainingSplitBalancer.Day? = null
) {
    private val cache = mutableMapOf<String, List<Map<String, Any?>>>()
    private val pattern = DayPattern.reviewed(brief)
    private val alreadyChosen = mutableSetOf<String>()
    private val lastDay = mutableSetOf<String>()
    private val focus = TrainingFocus(brief, change, session)

    fun remember(items: List<DraftItem>, previous: List<DraftItem> = emptyList()) {
        lastDay.addAll(previous.map { movement(it.name) })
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
        val exact = movement(query)
        val choice = candidates(query, false, required = true).filter {
            it.key !in blocked && matchesTerm(term, it.name, it.tracking) &&
                (seconds == null || (it.tracking == Tracking.CARDIO && (session.cardio || it.name.contains("running", true))))
        }.minByOrNull { if (it.key == exact) 0 else 1 }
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
        val rank = compareByDescending<PlannerChoice> { it.priority == Relevance.PRACTICE }
            .thenByDescending { splitDay != null && it.key !in alreadyChosen && (it.key in conventional || it.familiar) }
            .thenByDescending { it.key in focus.preferred || it.familiar }
            .thenByDescending { it.priority }
            .thenBy { it.key in lastDay }.thenBy { it.key in alreadyChosen }.thenByDescending { it.familiar }
        val results = (focus.queries + sessionQueries + queries).distinct().map { query ->
            eligible(query).sortedWith(rank).take(12)
        }
        val ranked = (0..11).flatMap { rank -> results.mapNotNull { it.getOrNull(rank) } }
        val used = fixed.map { movementFamily(it.name) }.toSet()
        val pool = ranked.toMutableList()
        if (ranked.map { it.family }.toSet().minus(used).size < minimum) {
            listOf("squat", "pushup", "glutes", "abdominals", "row").forEach { pool.addAll(eligible(it)) }
        }
        val ordered = pool.distinctBy { it.key }.sortedWith(rank)
        val diverse = ordered.filterNot { it.family in used }.distinctBy { it.family }
        val relevant = diverse.filter { it.priority != Relevance.OTHER }
        val enoughSupport = relevant.size >= minimum + 2 && relevant.any { it.priority == Relevance.SUPPORT }
        val basics = diverse.filter { it.family in basicFamilies }
        val preferred = basics.filter { it.key in focus.preferred || it.familiar }
        val standard = (if (focus.balanceDaily) relevant else diverse).filter { it.key in focus.preferred || it.familiar }
        val support = standard.filterNot { "abdominals" in it.primary }
        val classic = relevant.filter { it in standard || it.family in basicFamilies }
        val menu = when {
            splitDay != null && diverse.size >= minimum -> {
                val staples = diverse.filter { it.family in basicFamilies || it.key in focus.preferred }
                val covered = staples.map { movementGroup(it.family, it.primary) }.toSet()
                if (staples.size >= minimum && covered.containsAll(session.movementLabels())) staples else diverse
            }
            focus.pullUps && support.size >= minimum && ("pull-up" in used ||
                support.any { it.priority == Relevance.PRACTICE }) -> support
            focus.movementSplit && preferred.size >= maxOf(automaticCount(session.minutes).last - fixed.size, minimum) -> preferred
            focus.movementSplit && basics.size >= minimum -> basics
            !focus.movementSplit && standard.size >= minimum &&
                (!focus.pullUps || "pull-up" in used || standard.any { it.priority == Relevance.PRACTICE }) -> standard
            focus.balanceDaily && !focus.pullUps && classic.size >= minimum -> classic
            diverse.size < minimum -> (diverse + ordered).distinctBy { it.key }.take(minimum)
            focus.balanceDaily && brief.count > 0 && enoughSupport -> relevant
            else -> diverse
        }
        val fresh = menu.filterNot { it.key in lastDay }
        val choices = if (focus.muscles == setOf("abdominals") && fresh.size >= maxOf(minimum, 4)) fresh else menu
        return choices.take(30).associateBy { it.id }
    }

    fun balance(items: MutableList<DraftItem>, options: Map<Long, PlannerChoice>, fixed: Collection<DraftItem>,
                fixedMuscles: (Long) -> String) {
        val fullBody = pattern.strength != null && focus.muscles.isEmpty()
        if (splitDay == null && !focus.balanceDaily && !fullBody) return
        val selected = items.map { options.getValue(it.id) }.toMutableList()
        val required = if (focus.pullUps) maxOf(1, items.size / 2) else (items.size + 1) / 2
        val hasPullUp = fixed.any { movementFamily(it.name) == "pull-up" }
        for (candidate in options.values) {
            val needsPull = focus.pullUps && !hasPullUp && selected.none { it.priority == Relevance.PRACTICE }
            if (!needsPull && selected.count { it.priority >= Relevance.PRIMARY } >= required) break
            if (candidate.priority < Relevance.PRIMARY || candidate in selected) continue
            val slot = selected.indices.minBy { selected[it].priority }
            if (selected[slot].priority >= candidate.priority) break
            selected[slot] = candidate
        }
        if (splitDay != null) {
            splitDay.balance(selected, options.values, fixed, fixedMuscles)
        } else if (fullBody && selected.size >= 3) {
            balanceFullBody(selected, options.values)
        } else if (focus.pullUps) {
            val reserved = fixed.map { fixedMuscles(it.id).terms().toSet() }
            balancePulls(selected, options.values, reserved)
        } else if (focus.muscles.size > 1) {
            val reserved = fixed.map { fixedMuscles(it.id).terms().toSet() }
            distribute(selected, options.values, reserved)
            val main = options.values.filter { it.mainLift && it.priority == Relevance.PRIMARY }
            val presses = main.filter { it.family == "chest press" || it.family == "shoulder press" }
            val leaders = if (focus.pressing && presses.isNotEmpty()) presses else main
            if (leaders.none { it in selected }) {
                // Swap within one muscle group so the main lift preserves coverage.
                for (lift in leaders) {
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

    private fun balanceFullBody(selected: MutableList<PlannerChoice>, options: Collection<PlannerChoice>) {
        val retained = fullBodyGroups.mapNotNull { group -> selected.firstOrNull { it.family in group } }.toSet()
        val spare = selected.indices.filterNot { selected[it] in retained }.toMutableList()
        for (group in fullBodyGroups) {
            if (retained.any { it.family in group }) continue
            val lift = options.firstOrNull { it.family in group } ?: continue
            selected[spare.removeLast()] = lift
        }
    }

    private fun balancePulls(selected: MutableList<PlannerChoice>, options: Collection<PlannerChoice>,
                             reserved: List<Set<String>>) {
        val total = selected.size + reserved.size
        if (total < 3) return
        val maxLats = (total + 1) / 2
        if (total >= 4 && selected.none { it.family == "row" } && reserved.none { "middle back" in it }) {
            val row = options.firstOrNull { it.family == "row" }
            val replace = selected.indexOfLast { it.priority == Relevance.PRIMARY }.takeIf { it >= 0 }
                ?: selected.indexOfLast { it.priority != Relevance.PRACTICE }
            if (row != null && replace >= 0) selected[replace] = row
        }
        // Keep the pull-up practice slot and count required exercises toward the daily limit.
        while (reserved.count { "lats" in it } + selected.count { "lats" in it.primary } > maxLats) {
            val slot = selected.indexOfLast { "lats" in it.primary && it.family != "row" && it.priority != Relevance.PRACTICE }
            if (slot < 0) break
            val trained = (reserved + selected.map { it.primary }).flatten().toSet()
            val support = options.filter { it.priority == Relevance.SUPPORT && it !in selected }
                .maxByOrNull { candidate -> candidate.primary.count { it !in trained } } ?: break
            selected[slot] = support
        }
    }

    private fun distribute(selected: MutableList<PlannerChoice>, options: Collection<PlannerChoice>,
                           reserved: List<Set<String>>) {
        val minimum = maxOf(1, (selected.size + reserved.size) / (focus.muscles.size + 1))
        repeat(selected.size) {
            val primary = reserved + selected.map { it.primary }
            val counts = focus.muscles.associateWith { muscle -> primary.count { muscle in it } }
            val available = options.filterNot { it in selected }
            val support = available.firstOrNull { it.priority == Relevance.SUPPORT }
            val target = counts.keys.filter { muscle -> support != null || available.any { muscle in it.primary } }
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
            selected[replace] = available.firstOrNull { target in it.primary }
                ?: support?.takeIf { surplus != null }
                ?: return
        }
    }
}

internal val strengthCategories = setOf("strength", "powerlifting", "olympic weightlifting", "strongman")
