package com.pjarek.gym.service

import com.pjarek.gym.model.DraftDay
import com.pjarek.gym.model.DraftItem
import com.pjarek.gym.model.ExercisePlan
import com.pjarek.gym.model.SessionSpec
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
        assertEquals(movementFamily("Hammer Grip Incline DB Bench Press"),
            movementFamily("Incline Dumbbell Bench With Palms Facing In"))
        assertEquals(movementFamily("Arnold Dumbbell Press"), movementFamily("Alternating Cable Shoulder Press"))
        assertNotEquals(movementFamily("Shoulder Press"), movementFamily("Chest Press"))
        assertNotEquals(movementFamily("Incline Bench Pull"), movementFamily("Incline Bench Press"))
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
        choices.balance(selected, options, emptyList()) { error("No fixed items") }
        assertEquals(listOf(3L, 4L), selected.map { it.id })
        val locked = choices.options(listOf("bridge"), emptySet(), listOf(assisted), 2)
        assertEquals(setOf(4L, 5L), locked.keys)
    }

    @Test
    fun `a locked pull-up counts toward lat work and the title follows the final exercises`() {
        val choices = PlannerChoices(search, brief, emptyMap(), emptySet(), "")
        val rows = listOf("Lat Pulldown", "Pullover", "High Pulley Row", "Cable Incline Pushdown",
            "Dumbbell Curl", "Seated Cable Rows")
        val menu = rows.mapIndexed { i, name ->
            val muscle = when (i) {
                4 -> "biceps"
                5 -> "middle back"
                else -> "lats"
            }
            PlannerChoice(i + 1L, name, Tracking.WEIGHTED, false, movementFamily(name), setOf(muscle),
                if (i < 4) Relevance.PRIMARY else Relevance.SUPPORT)
        }.associateBy { it.id }
        val selected = menu.values.take(4).map { DraftItem(it.id, it.name, plan) }.toMutableList()
        choices.balance(selected, menu, listOf(assisted)) { "lats" }
        assertEquals(2, selected.count { "lats" in menu.getValue(it.id).primary })
        assertTrue(selected.any { it.name == "Dumbbell Curl" })
        assertTrue(selected.any { it.name == "Seated Cable Rows" })
        val day = DraftDay("Core Stability", listOf(assisted) + selected)
        val focus = SessionSpec("Core Stability", 45, suggestedFocus = true)
        val result = day.withTrainingTitle(focus) { menu[it]?.primary ?: setOf("lats") }
        assertTrue(result.name.startsWith("Pull-Ups") && "Core" !in result.name)
        assertEquals(day, day.withTrainingTitle(focus.copy(suggestedFocus = false)) { error("Preserve user title") })
        assertEquals(movementFamily("Side To Side Chins"), movementFamily("Pull-Up"))
        assertEquals(movementFamily("External Rotation with Band"), movementFamily("External Rotation with Cable"))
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
        val shortRest = day.useBudget(brief, "Keep rests under 45 seconds")
        assertEquals(day.items.map { it.plan.rest }, shortRest.items.map { it.plan.rest })
        val limited = day.useBudget(brief.copy(request = "Only 2 sets"), "")
        assertTrue(limited.items.all { it.plan.sets == 2 })
        val tight = day.useBudget(brief.copy(minutes = day.minutes.toInt()), "")
        assertTrue(tight.minutes <= day.minutes)
        assertTrue(listOf(shortRest, limited, tight).all { result ->
            result.items.take(2) == day.items.take(2) && result.items.drop(2).all { it.plan.minReps!! < it.plan.maxReps!! }
        })
        assertTrue(day.useBudget(brief.copy(request = "Beginner"), "").items.all { it.plan.sets <= 3 })
    }

    @Test
    fun `catalog level and skill demands constrain automatic suggestions even when refining a draft`() {
        val novice = TrainingFocus(brief.copy(request = "Beginner legs"), "Add more variety")
        assertFalse(novice.allowsSuggestion("Lift", "lift", "intermediate"))
        val intermediate = TrainingFocus(brief, "")
        assertTrue(intermediate.allowsSuggestion("Lift", "lift", "intermediate"))
        assertFalse(intermediate.allowsSuggestion("Lift", "lift", "expert"))
        val expert = TrainingFocus(brief, "Advanced athlete")
        assertTrue(expert.allowsSuggestion("Lift", "lift", "expert"))
        val progression = TrainingFocus(brief.copy(include = "assisted pull-ups"), "Advanced athlete")
        for (name in listOf("Kipping Muscle Up", "Muscle Up", "Wide-Grip Rear Pull-Up", "Weighted One Arm Chin-Up")) {
            assertFalse(progression.allowsSuggestion(name, movementFamily(name), "intermediate"), name)
        }
        assertTrue(expert.allowsSuggestion("Muscle Up", "muscle-up", "intermediate"))
        assertTrue(progression.allowsSuggestion("Band Assisted Pull-Up", "pull-up", "beginner"))
    }

    @Test
    fun `rebalance multiple requested muscles while counting locked exercises and respecting the available menu`() {
        val goal = brief.copy(request = "Glutes and hamstrings", count = 6)
        val choices = PlannerChoices(search, goal, emptyMap(), emptySet(), "")
        val menu = (1L..7L).associateWith { id ->
            val muscle = if (id <= 5) "glutes" else "hamstrings"
            PlannerChoice(id, "Lift $id", Tracking.WEIGHTED, false, "lift$id", setOf(muscle), Relevance.PRIMARY)
        }
        val fixed = listOf(DraftItem(8, "Locked hamstring curl", plan, true))
        val items = menu.values.take(5).map { DraftItem(it.id, it.name, plan) }.toMutableList()
        choices.balance(items, menu, fixed) { "hamstrings" }
        assertEquals(2, items.count { it.id in 6L..7L })
        assertEquals(5, items.distinctBy { it.id }.size)
        assertTrue(items.all { it.plan == plan })
        val split = PlannerChoices(search, goal.copy(request = "Split. Day 1 glutes. Day 2 hamstrings."), emptyMap(), emptySet(), "")
        val first = menu.values.take(5).map { DraftItem(it.id, it.name, plan) }.toMutableList()
        split.balance(first, menu, emptyList()) { error("No fixed items") }
        assertTrue(first.all { it.id <= 5 })
    }
}
