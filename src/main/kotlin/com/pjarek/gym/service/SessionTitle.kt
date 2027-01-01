package com.pjarek.gym.service

import com.pjarek.gym.model.DraftDay
import com.pjarek.gym.model.SessionSpec
import com.pjarek.gym.model.Tracking

internal val fullBodyGroups = listOf(
    setOf("chest press", "push-up", "shoulder press"),
    setOf("row", "pull-up", "pulldown"),
    setOf("squat", "leg press", "lunge", "hip extension", "deadlift")
)

private val muscleLabels = mapOf(
    "abdominals" to "Core", "chest" to "Chest", "shoulders" to "Shoulders",
    "lats" to "Back", "middle back" to "Back", "lower back" to "Back", "traps" to "Upper Back",
    "biceps" to "Biceps", "triceps" to "Triceps", "forearms" to "Grip", "quadriceps" to "Quads",
    "glutes" to "Glutes", "hamstrings" to "Hamstrings", "calves" to "Calves"
)

internal fun DraftDay.withTrainingTitle(spec: SessionSpec, muscles: (Long) -> Set<String>): DraftDay {
    if (spec.cardio || (!spec.suggestedFocus && spec.focus.isNotBlank())) return this
    val training = items.filterNot { it.plan.tracking == Tracking.CARDIO }
    val counts = training.flatMap { item -> muscles(item.id).mapNotNull(muscleLabels::get).distinct() }
        .groupingBy { it }.eachCount()
    val ranked = counts.entries.sortedByDescending { it.value }.map { it.key }
    val families = training.map { movementFamily(it.name) }.toSet()
    val pulling = "pull-up" in families
    val labels = buildList {
        if (items.any { it.plan.tracking == Tracking.CARDIO }) {
            add(if (items.any { it.name.contains("treadmill", true) }) "Treadmill" else "Cardio")
        }
        if (fullBodyGroups.all { group -> group.any { it in families } }) add("Full Body")
        if (pulling) {
            add("Pull-Ups")
            if ("row" in families) add("Rows")
        }
        for (label in ranked) {
            if (pulling && label == "Back") continue
            if (label == "Core" && counts.getValue(label) * 2 < training.size) continue
            add(label)
        }
    }
    val title = labels.take(2).joinToString(" & ").ifBlank { items.first().name }
    val lead = if (pulling) training.firstOrNull { movementFamily(it.name) == "row" }?.name
        else training.firstOrNull()?.name
    val detail = if (lead != null && training.size > 1 && lead != title) " · $lead" else ""
    return copy(name = if (title.length + detail.length <= 80) title + detail else title.take(80))
}
