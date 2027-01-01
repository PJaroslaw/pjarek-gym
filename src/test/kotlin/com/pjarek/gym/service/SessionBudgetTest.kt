package com.pjarek.gym.service

import com.pjarek.gym.model.DraftDay
import com.pjarek.gym.model.DraftItem
import com.pjarek.gym.model.ExercisePlan
import com.pjarek.gym.model.Tracking
import com.pjarek.gym.model.TrainingBrief
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class SessionBudgetTest {
    private val brief = TrainingBrief(flexibleGymRequest, "Gym", 3, 90, 0, "", "", "", false)
    private val plan = ExercisePlan(Tracking.WEIGHTED, 4, 10, 10, null, 120)

    @Test
    fun `thirty set push day includes ten minutes of warmup and seven equipment changes`() {
        val push = listOf(8, 12, 10, 12, 10, 12, 10, 12).mapIndexed { i, reps ->
            DraftItem(i.toLong(), "Lift $i", plan.copy(sets = if (i < 6) 4 else 3, minReps = reps, maxReps = reps))
        }
        val day = DraftDay("Push", push)
        assertEquals(90L, day.minutes)
        assertEquals(322 * 4L + (44 + 10 + 14) * 60, day.seconds)
        assertEquals(5..6, automaticCount(brief.minutes))
        val adjusted = day.useBudget(brief, "", 60, setOf(0L, 1L, 2L))
        assertTrue(adjusted.items.sumOf { it.plan.sets } <= 20)
        assertEquals(8, adjusted.items.size)
    }

    @Test
    fun `strength prescriptions use ranges and respect the session cap`() {
        for (size in 5..6) {
            val day = DraftDay("Pull", (1L..size.toLong()).map { DraftItem(it, "Lift $it", plan) })
            val compounds = setOf(1L, 2L, 3L)
            val result = day.useBudget(brief, "", 60, compounds)
            assertTrue(result.seconds in 3600L..5400L)
            assertTrue(result.items.sumOf { it.plan.sets } in 16..20)
            result.items.forEach {
                assertTrue(it.plan.minReps!! < it.plan.maxReps!!)
                assertTrue(it.plan.rest in if (it.id in compounds) 120..180 else 60..90)
            }
            assertTrue(day.useBudget(brief.copy(minutes = 45), "", compounds = compounds).minutes <= 45)
            assertEquals(day, day.useBudget(brief, "Keep 4x10", 60, compounds))
        }
    }

    @Test
    fun `count both sides for unilateral lifts without doubling rest or timed work`() {
        val row = DraftItem(1, "One-Arm Dumbbell Row", plan)
        assertEquals(4L * 10 * 8 + 3 * 120, row.seconds)
        val hold = DraftItem(2, "Single Leg Hold", ExercisePlan(Tracking.TIMED, 2, null, null, 45, 30))
        assertEquals(120L, hold.seconds)
        val run = DraftItem(3, "Jogging, Treadmill", ExercisePlan(Tracking.CARDIO, 1, null, null, 3600, 0))
        assertEquals(60L, DraftDay("Cardio", listOf(run)).minutes)
        assertEquals(0, DraftDay("Mixed", listOf(run, row)).warmupMinutes)
    }

    @Test
    fun `beginner floor sessions keep practice time while limiting rest and setup`() {
        val hold = DraftItem(1, "Plank", ExercisePlan(Tracking.TIMED, 2, null, null, 60, 180))
        val movements = listOf("Dead Bug", "Crunches", "Single Leg Glute Bridge").mapIndexed { i, name ->
            DraftItem(i + 2L, name, plan.copy(tracking = Tracking.BODYWEIGHT, rest = 120))
        }
        val draft = DraftDay("Core", listOf(hold) + movements)
        val beginner = brief.copy(request = "Beginner core. No equipment.", minutes = 25)
        val result = draft.useBudget(beginner, "", compounds = setOf(2L, 3L))
        assertEquals(3, result.warmupMinutes)
        assertEquals(30, result.transitionSeconds)
        assertTrue(result.minutes in 15L..25L)
        assertTrue(result.items.all { it.plan.rest in 30..60 && it.plan.sets >= 2 })
        assertEquals(60, result.items.first().plan.targetSeconds)
        assertEquals(180, draft.useBudget(beginner, "Rest 180 seconds").items.first().plan.rest)
        assertEquals(180, draft.copy(items = listOf(hold.copy(locked = true))).useBudget(beginner, "").items.single().plan.rest)
    }

    @Test
    fun `locked sets cannot be silently trimmed to make room`() {
        val locks = (1L..4L).map { DraftItem(it, "Lift $it", plan.copy(sets = 5), true) }
        val day = DraftDay("Strength", locks + DraftItem(5, "Squat", plan))
        assertThrows(IllegalArgumentException::class.java) { day.useBudget(brief, "") }
        assertEquals(locks, day.items.take(4))
    }

    @Test
    fun `group repeated accessories and avoid skill specific suggestions`() {
        assertEquals(movementFamily("Barbell Shrug Behind The Back"), movementFamily("Cable Shrugs"))
        assertEquals(movementFamily("Step-up with Knee Raise"), movementFamily("Barbell Step Ups"))
        val focus = TrainingFocus(brief, "")
        for (name in listOf("Balance Board", "Alternating Hang Clean", "Cuban Press", "Clock Push-Up")) {
            assertFalse(focus.allowsSuggestion(name, movementFamily(name), "beginner"))
        }
    }
}
