package com.pjarek.gym.service

import com.pjarek.gym.model.DraftItem
import com.pjarek.gym.model.SessionSpec
import com.pjarek.gym.model.TrainingBrief
import kotlin.math.roundToInt

private val knee = setOf("squat", "leg press", "lunge", "step-up")
private val hip = setOf("deadlift", "hip extension")
private val kneeAccessories = setOf("leg extension", "calf raise")
private val hipAccessories = setOf("leg curl")
private val families = mapOf(
    "push" to setOf("chest press", "shoulder press", "chest fly", "push-up", "dip", "lateral raise", "triceps extension"),
    "pull" to setOf("pull-up", "pulldown", "row", "arm curl", "shrug", "pullover", "facepull"),
    "legs" to knee + hip + kneeAccessories + hipAccessories,
    "core" to setOf("crunch", "sit-up", "plank", "rollout", "deadbug", "legpullin", "airbike")
)

internal fun movementGroup(family: String, primary: Set<String> = emptySet()): String? =
    families.entries.firstOrNull { family in it.value }?.key
        ?: movementGroups.entries.firstOrNull { (_, muscles) -> primary.any { it in muscles } }?.key

private val groupLabel = Regex("""\b(full[ -]?body|upper|lower|push|pull|legs|core|abs)\b(?![ -](?:back|ups?)\b)""")

internal fun SessionSpec.movementLabels(): Set<String> {
    if (kind != "strength") return emptySet()
    return groupLabel.findAll(focus.lowercase()).flatMap { match ->
        when (val label = match.value) {
            "upper" -> listOf("push", "pull")
            "lower" -> listOf("legs")
            "abs" -> listOf("core")
            "push", "pull", "legs", "core" -> listOf(label)
            else -> listOf("push", "pull", "legs")
        }
    }.toSet()
}

/** A group's share of a session decreases when it has more opportunities in the rotation. */
internal class TrainingSplitBalancer(brief: TrainingBrief, private val primary: (Long) -> Set<String>) {
    private val labels = brief.sessions.map { it.movementLabels() }
    private val frequency = labels.flatten().groupingBy { it }.eachCount()
    private val shares = labels.map { groups ->
        val weights = groups.associateWith { 1.0 / frequency.getValue(it) }
        val total = weights.values.sum()
        weights.mapValues { it.value / total }
    }

    fun day(index: Int, known: List<List<DraftItem>>, remaining: List<Int>): Day? =
        if (labels.getOrNull(index).isNullOrEmpty()) null else Day(index, known, remaining)

    inner class Day(private val index: Int, known: List<List<DraftItem>>, private val remaining: List<Int>) {
        private val groups = labels[index]
        private val share = shares[index]
        private val secondaryGroups = groups.filter { share.getValue(it) < share.values.max() }
        private val others = known.indices.filter { it != index && labels[it].any(groups::contains) }
            .associateWith { i -> known[i].filterNot { it.plan.tracking.timed } }
        private val prior = others.values.flatten()
        private val priorFamilies = prior.groupingBy { movementFamily(it.name) }.eachCount()
        private val previous = prior.map { it.id }.toSet()

        fun isSecondary(family: String, muscles: Set<String>) = movementGroup(family, muscles) in secondaryGroups

        private fun patterns(group: String): List<Set<String>> = when (group) {
            "push" -> listOf(setOf("chest press", "push-up"), setOf("shoulder press"), setOf("triceps extension", "dip"))
            "pull" -> listOf(setOf("pull-up", "pulldown"), setOf("row"), setOf("arm curl"))
            "legs" -> when {
                "push" in groups && "pull" !in groups -> listOf(knee, kneeAccessories)
                "pull" in groups && "push" !in groups -> listOf(hip, hipAccessories)
                else -> listOf(knee, hip, setOf("leg curl"), setOf("calf raise"))
            }
            else -> emptyList()
        }

        private fun nextPattern(group: String?, pool: List<PlannerChoice>, used: Set<String>): Collection<String>? {
            val priorities = patterns(group.orEmpty())
            val main = priorities.take(2).flatten()
            // Keep a primary movement even when every variation has already been used.
            if (used.none { it in main } && pool.none { it.family in main && it.id !in previous }) return main
            return priorities.firstOrNull { pattern ->
                used.none { it in pattern } && pool.any { it.family in pattern && it.id !in previous }
            }
        }

        private fun affinity(day: Int, family: String): Int {
            val group = movementGroup(family)
            val focus = labels[day]
            return when {
                group !in focus -> 0
                focus.size == 1 -> 3
                group != "legs" -> 1
                (family in knee || family in kneeAccessories) && "push" in focus -> 2
                (family in hip || family in hipAccessories) && "pull" in focus -> 2
                else -> 1
            }
        }

        fun weeklySlots(terms: List<String>, positions: List<Int>): List<Pair<String, Int>> {
            // Distribute requirements over the remaining best matches, including a one-day retry.
            val byDay = terms.groupBy { term ->
                val family = movementFamily(term)
                val scores = remaining.associateWith { affinity(it, family) }
                val best = scores.values.max()
                scores.filterValues { it == best }.keys
            }
            val due = byDay.flatMap { (days, names) ->
                if (index in days) names.take((names.size + days.size - 1) / days.size) else emptyList()
            }
            val (shared, main) = due.partition { movementGroup(movementFamily(it)) in secondaryGroups }
            val leaveOpener = main.isEmpty() && positions.firstOrNull() == 0 && positions.size > due.size
            return (main + shared).zip(if (leaveOpener) positions.drop(1) else positions)
        }

        // Completed days contribute actual sets. On a future day only locked work is known.
        private fun excess(group: String, size: Int): Double = others.entries.sumOf { (day, work) ->
            val fraction = shares[day][group] ?: return@sumOf 0.0
            val sets = work.filter { movementGroup(movementFamily(it.name), primary(it.id)) == group }.sumOf { it.plan.sets }
            val partial = day in remaining
            val target = fraction * (if (partial) size else work.size)
            val expected = if (labels[day] == groups) target else target.roundToInt().toDouble()
            val delta = sets - 3 * expected
            if (partial) delta.coerceAtLeast(0.0) else delta
        }

        fun balance(selected: MutableList<PlannerChoice>, options: Collection<PlannerChoice>,
                    fixed: Collection<DraftItem>, fixedMuscles: (Long) -> String) {
            val work = fixed.filterNot { it.plan.tracking.timed }
            val size = work.size + selected.size
            val used = work.map { movementFamily(it.name) }.toMutableSet()
            val reserved = work.groupBy { movementGroup(movementFamily(it.name), fixedMuscles(it.id).terms().toSet()) }
            val counts = groups.associateWith { reserved[it].orEmpty().size }.toMutableMap()
            val deficit = share.mapValues { (group, fraction) ->
                3 * size * fraction - reserved[group].orEmpty().sumOf { it.plan.sets } - excess(group, size)
            }.toMutableMap()
            val pools = options.groupBy { movementGroup(it.family, it.primary) }.mapValues { it.value.toMutableList() }
            val chosen = List(selected.size) {
                val available = groups.filter { !pools[it].isNullOrEmpty() }
                val group = available.maxWithOrNull(compareBy<String> { counts[it] == 0 }
                    .thenBy { it !in secondaryGroups || deficit.getValue(it) >= 1.5 }
                    .thenBy { deficit.getValue(it) })
                    ?: pools.entries.first { it.value.isNotEmpty() }.key
                val pool = pools.getValue(group)
                val pattern = nextPattern(group, pool, used)
                val pick = pool.minWith(compareBy<PlannerChoice> { it.family in used }
                    .thenBy { pattern != null && it.family !in pattern }
                    .thenBy { it.id in previous }
                    .thenBy { priorFamilies[it.family] ?: 0 }
                    .thenByDescending { group == "legs" && it.mainLift && pattern != null }
                    .thenBy { it !in selected })
                pool.remove(pick)
                used.add(pick.family)
                if (group != null && group in groups) {
                    counts[group] = counts.getValue(group) + 1
                    deficit[group] = deficit.getValue(group) - 3
                }
                pick
            }
            val replacements = chosen.filterNot { it in selected }.iterator()
            for (i in selected.indices) if (selected[i] !in chosen) selected[i] = replacements.next()
        }
    }
}
