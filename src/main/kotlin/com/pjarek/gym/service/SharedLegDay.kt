package com.pjarek.gym.service

import com.pjarek.gym.model.DraftItem
import com.pjarek.gym.model.SessionSpec
import com.pjarek.gym.model.TrainingBrief

private val kneeDominant = setOf("squat", "leg press", "lunge", "step-up")
private val hipDominant = setOf("deadlift", "hip extension")
private val lowerFamilies = kneeDominant + hipDominant + setOf("leg curl", "leg extension", "calf raise")

internal fun legWork(family: String, primary: Set<String>) =
    family in lowerFamilies || primary.any { it in movementGroups.getValue("legs") }

internal fun SessionSpec.movementLabels() = focus.lowercase().split(Regex("""\W+""")).filter { it in movementGroups }

internal fun TrainingBrief.sharedLegDays(): List<Int> {
    val days = sessions.indices.filterNot { sessions[it].cardio }
    if (days.size != 2 || days.any { sessions[it].kind != "strength" }) return emptyList()
    val labels = days.map { sessions[it].movementLabels().toSet() }
    return if (setOf("push", "legs") in labels && setOf("pull", "legs") in labels) days else emptyList()
}

/** Budget legs once across the pair. The other session can be complete or have only locked work so far. */
internal class SharedLegDay(
    push: Boolean,
    other: List<DraftItem>,
    otherPrimary: (Long) -> Set<String>
) {
    private val otherFamilies = other.map { movementFamily(it.name) }.toSet()
    private val otherWork = other.filterNot { it.plan.tracking.timed }
    private val otherLegSets = otherWork.filter { legWork(movementFamily(it.name), otherPrimary(it.id)) }.sumOf { it.plan.sets }
    private val upperPatterns = if (push) listOf(
        setOf("chest press", "push-up"), setOf("shoulder press"), setOf("triceps extension", "dip")
    ) else listOf(setOf("pull-up", "pulldown"), setOf("row"), setOf("arm curl"))
    private val legPatterns = if (push) listOf(kneeDominant, setOf("leg extension", "calf raise"))
        else listOf(hipDominant, setOf("leg curl"))

    fun balance(selected: MutableList<PlannerChoice>, options: Collection<PlannerChoice>,
                fixed: Collection<DraftItem>, primary: (Long) -> String) {
        val work = fixed.filterNot { it.plan.tracking.timed }
        val legs = work.filter { legWork(movementFamily(it.name), primary(it.id).terms().toSet()) }
        val total = selected.size + work.size
        // Three automatic sets per slot. Heavy locks or an overloaded partner consume extra slots.
        val target = (total + 1) / 3
        val otherTarget = if (otherWork.all { it.locked }) target else (otherWork.size + 1) / 3
        val excess = (otherLegSets - 3 * otherTarget).coerceAtLeast(0)
        val remaining = 3 * target - legs.sumOf { it.plan.sets } - excess
        val minimum = if (legs.isEmpty() && total >= 2) 1 else 0
        val desired = minOf(target - legs.size, (remaining + 1) / 3).coerceAtLeast(minimum)
        val (lower, upper) = options.partition { legWork(it.family, it.primary) }
        val count = desired.coerceIn(maxOf(0, selected.size - upper.size), minOf(selected.size, lower.size))
        val used = work.map { movementFamily(it.name) }.toMutableSet()
        fun pick(pool: List<PlannerChoice>, slots: Int, patterns: List<Set<String>>): List<PlannerChoice> {
            val available = pool.toMutableList()
            return List(slots) {
                val pattern = patterns.firstOrNull { group ->
                    used.none { it in group } && available.any { it.family in group && it.family !in otherFamilies }
                }
                val choice = available.minWith(compareBy<PlannerChoice> { it.family in used }
                    .thenBy { it.family in otherFamilies }
                    .thenBy { pattern != null && it.family !in pattern }
                    .thenBy { it !in selected })
                available.remove(choice)
                used.add(choice.family)
                choice
            }
        }
        val chosen = pick(upper, selected.size - count, upperPatterns) + pick(lower, count, legPatterns)
        val replacements = chosen.filterNot { it in selected }.iterator()
        for (index in selected.indices) {
            if (selected[index] !in chosen) selected[index] = replacements.next()
        }
    }
}
