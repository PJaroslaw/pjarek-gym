package com.pjarek.gym.service

import com.pjarek.gym.model.DraftDay
import com.pjarek.gym.model.DraftItem
import com.pjarek.gym.model.ExercisePlan
import com.pjarek.gym.model.Tracking
import com.pjarek.gym.model.TrainingBrief
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

class TrainingFocusTest {
    private val brief = TrainingBrief("Intermediate pull-up progression", "Pull", 3, 45, 5, "", "", "", false)
    private val plan = ExercisePlan(Tracking.WEIGHTED, 2, 10, 10, null, 30)
    private val assisted = DraftItem(10, "Band Assisted Pull-Up", plan.copy(tracking = Tracking.BAND), true)
    private val search = mock(ExerciseSearchService::class.java)

    @Test
    fun `similar exercises are grouped without changing exact exercise identity`() {
        val bridges = listOf("Barbell Glute Bridge", "Single Leg Glute Bridge", "Butt Lift (Bridge)")
        assertEquals(1, bridges.distinctBy(::movementFamily).size)
        assertEquals(3, bridges.distinctBy(::movement).size)
        assertNotEquals(movementFamily("Side Bridge"), movementFamily(bridges.first()))
        assertEquals(movementFamily("Inverted Row"), movementFamily("Bent Over Two-Dumbbell Row With Palms In"))
        assertNotEquals(movementFamily("Inverted Row"), movementFamily("Narrow Stance Squats"))
        assertNotEquals(movementFamily("Wrist Curl"), movementFamily("Dumbbell Bicep Curl"))
        assertEquals(movementFamily("Pullups"), movementFamily("Band Assisted Pull-Up"))
    }

    @Test
    fun `pull-up goal survives weak suggestions while locks exclusions and previous choices constrain alternatives`() {
        fun row(id: Long, name: String, muscle: String) = mapOf("id" to id, "name" to name,
            "primary_muscles" to muscle, "category" to "strength", "equipment" to "machine")
        `when`(search.searchLibrary("pull up")).thenReturn(listOf(
            row(1, "Weighted Pull Ups", "lats"), row(2, "Chin-Up", "lats"), row(3, "Pullups", "lats")))
        `when`(search.searchLibrary("row")).thenReturn(listOf(row(4, "Cable Row", "middle back")))
        `when`(search.searchLibrary("bridge")).thenReturn(listOf(
            row(5, "Single Leg Glute Bridge", "glutes"), row(6, "Barbell Glute Bridge", "glutes"),
            row(7, "Butt Lift (Bridge)", "glutes")))
        val choices = PlannerChoices(search, brief.copy(exclude = "weighted pull ups"), emptyMap(), emptySet(), "")
        val options = choices.options(listOf("bridge"), setOf(movement("Chin-Up")), emptyList(), 2)
        assertEquals(setOf(3L, 4L, 5L), options.keys)
        val selected = mutableListOf(DraftItem(5, "Single Leg Glute Bridge", plan), DraftItem(4, "Cable Row", plan))
        choices.balance(selected, options, emptyList())
        assertEquals(listOf(3L, 4L), selected.map { it.id })
        val locked = choices.options(listOf("bridge"), emptySet(), listOf(assisted), 2)
        assertEquals(setOf(4L, 5L), locked.keys)
    }

    @Test
    fun `an exclusion or a weekly inclusion alone is not a daily skill goal`() {
        for (request in listOf("Core strength. No pull-ups.", "Include assisted pull-ups.", "Improve pull-ups twice per week.")) {
            assertFalse(TrainingFocus(brief.copy(request = request), "").pullUps)
        }
        assertFalse(TrainingFocus(brief, "Focus on legs instead").pullUps)
        val assistedBrief = brief.copy(include = "assisted pull-ups")
        assertTrue(TrainingFocus(assistedBrief, "Add some variety").assistedPractice)
        assertFalse(TrainingFocus(assistedBrief, "Add weighted pull-ups too").assistedPractice)
    }

    @Test
    fun `time budget respects limits locked plans timed work and explicit instructions`() {
        val hold = DraftItem(11, "Plank", ExercisePlan(Tracking.TIMED, 2, null, null, 60, 30))
        val day = DraftDay("Pull", listOf(assisted, hold) + (1L..3L).map { DraftItem(it, "Exercise $it", plan) })
        val adjusted = day.useBudget(brief, "")
        assertEquals(day.items.take(2), adjusted.items.take(2))
        assertTrue(adjusted.minutes > day.minutes && adjusted.minutes <= brief.minutes)
        assertTrue(adjusted.items.all { it.plan.sets <= 4 && it.plan.rest <= 120 })
        assertEquals(day, day.useBudget(brief, "Keep rests under 45 seconds"))
        assertEquals(day, day.useBudget(brief.copy(request = "Only 2 sets"), ""))
        assertEquals(day, day.useBudget(brief.copy(minutes = day.minutes.toInt()), ""))
        assertTrue(day.useBudget(brief.copy(request = "Beginner"), "").items.all { it.plan.sets <= 3 })
    }
}
