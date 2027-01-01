package com.pjarek.gym.service

import com.pjarek.gym.model.DraftDay
import com.pjarek.gym.model.DraftItem
import com.pjarek.gym.model.ExercisePlan
import com.pjarek.gym.model.SessionSpec
import com.pjarek.gym.model.Tracking
import com.pjarek.gym.model.TrainingBrief
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class TrainingSplitBalancerTest {
    private val plan = ExercisePlan(Tracking.WEIGHTED, 3, 8, 12, null, 90)
    private val push = SessionSpec("Push + Legs", 90, kind = "strength")
    private val pull = push.copy(focus = "Pull + Legs")
    private val brief = TrainingBrief("Gym", "Gym", 2, 90, 0, "", "", "", false, sessions = listOf(push, pull))
    private val menu = listOf("Barbell Squat", "Leg Press", "Romanian Deadlift", "Hip Thrust", "Leg Extension",
        "Leg Curl", "Chest Press", "Shoulder Press", "Triceps Pushdown", "Side Lateral Raise", "Chest Fly")
        .mapIndexed { i, name ->
            PlannerChoice(i.toLong(), name, Tracking.WEIGHTED, false, movementFamily(name),
                setOf(if (i < 6) "quadriceps" else "chest"), Relevance.PRIMARY)
        }

    private fun suggest(size: Int, other: List<DraftItem> = emptyList(), fixed: List<DraftItem> = emptyList(),
                        options: List<PlannerChoice> = menu): List<String> {
        val selected = options.take(size).toMutableList()
        val rotation = TrainingSplitBalancer(brief) { menu[it.toInt()].primary }
        val day = rotation.day(0, listOf(fixed, other), listOf(0, 1))!!
        day.balance(selected, options, fixed) { menu[it.toInt()].primary.single() }
        assertEquals(size, selected.distinctBy { it.id }.size)
        return selected.map { it.family }
    }

    @Test
    fun `reviewed labels expand into movement groups only on strength days`() {
        assertEquals(setOf("push", "pull", "core"), push.copy(focus = "Upper Body + Core").movementLabels())
        assertEquals(setOf("legs", "pull"), push.copy(focus = "Lower Body + Pull").movementLabels())
        assertEquals(setOf("push", "pull", "legs"), push.copy(focus = "Full-body B").movementLabels())
        assertTrue(push.copy(focus = "Upper back and pull-ups").movementLabels().isEmpty())
        assertTrue(push.copy(kind = "training").movementLabels().isEmpty())
        assertTrue(push.copy(kind = "cardio", required = "treadmill").movementLabels().isEmpty())
    }

    @Test
    fun `repeated five exercise full body days spread the extra lifts over the rotation`() {
        val sessions = List(3) { push.copy(focus = "Full Body") }
        val rotation = TrainingSplitBalancer(brief.copy(days = 3, sessions = sessions)) { emptySet() }
        val options = menu + listOf("Pullups", "Cable Row", "Barbell Curl").mapIndexed { i, name ->
            PlannerChoice((20 + i).toLong(), name, Tracking.WEIGHTED, false, movementFamily(name),
                setOf("lats"), Relevance.PRIMARY)
        }
        val known = MutableList(3) { emptyList<DraftItem>() }
        for (index in sessions.indices) {
            val selected = options.take(5).toMutableList()
            rotation.day(index, known, (index..2).toList())!!.balance(selected, options, emptyList()) { "" }
            assertTrue(fullBodyGroups.all { group -> selected.any { it.family in group } })
            known[index] = selected.map { DraftItem(it.id, it.name, plan) }
        }
        assertEquals(mapOf("push" to 5, "pull" to 5, "legs" to 5),
            known.flatten().groupingBy { movementGroup(movementFamily(it.name)) }.eachCount())
    }

    @Test
    fun `upper work shared with a dedicated upper day leaves more space for legs`() {
        val rotation = TrainingSplitBalancer(brief.copy(sessions = listOf(
            push.copy(focus = "Upper Body + Lower Body"), pull.copy(focus = "Upper Body")
        ))) { emptySet() }
        val options = menu + PlannerChoice(20, "Cable Row", Tracking.WEIGHTED, false, "row", setOf("lats"), Relevance.PRIMARY)
        val selected = options.takeLast(6).toMutableList()
        val day = rotation.day(0, listOf(emptyList(), emptyList()), listOf(0, 1))!!
        day.balance(selected, options, emptyList()) { "" }
        assertEquals(3, selected.count { movementGroup(it.family) == "legs" })
        assertTrue(selected.any { movementGroup(it.family) == "pull" })
    }

    @Test
    fun `weekly lifts follow movement families even with pull first and locked slots`() {
        val rotation = TrainingSplitBalancer(brief) { emptySet() }
        val known = List(2) { emptyList<DraftItem>() }
        val pullDay = rotation.day(1, known, listOf(1, 0))!!
        val pushDay = rotation.day(0, known, listOf(0, 1))!!
        val lifts = listOf("barbell squat", "barbell deadlift", "dumbbell bench press")
        assertEquals(listOf("barbell deadlift" to 2), pullDay.weeklySlots(lifts, listOf(0, 2, 3)))
        assertEquals(listOf("dumbbell bench press" to 0, "barbell squat" to 2),
            pushDay.weeklySlots(lifts, listOf(0, 2, 3)))
        assertEquals(listOf("barbell deadlift" to 0), pullDay.weeklySlots(listOf("barbell deadlift"), listOf(0)))
    }

    @Test
    fun `leg only suggestions get upper body priority and avoid the other session's movements`() {
        val other = listOf(DraftItem(0, "Barbell Squat", plan, true), DraftItem(5, "Leg Curl", plan, true))
        val families = suggest(6, other)
        assertTrue(families.containsAll(listOf("chest press", "shoulder press", "triceps extension",
            "leg press", "leg extension")), families.toString())
        assertEquals(4, families.count { it in menu.drop(6).map { choice -> choice.family } })
        assertFalse("squat" in families)
        assertEquals(2, suggest(5, options = menu.reversed()).count { it in listOf("squat", "leg press", "leg extension") })
    }

    @Test
    fun `fixed movements and heavy sets on either day reduce the remaining leg allowance`() {
        val squat = DraftItem(0, "Barbell Squat", plan, true)
        val heavy = squat.copy(plan = plan.copy(sets = 5))
        val options = menu.drop(1)
        assertTrue("leg extension" in suggest(5, fixed = listOf(squat.copy(locked = false)), options = options))
        assertEquals(menu.drop(6).map { it.family }.toSet(), suggest(5, fixed = listOf(heavy), options = options).toSet())
        val partner = listOf(heavy, DraftItem(5, "Leg Curl", heavy.plan))
        assertEquals(1, suggest(6, partner).count { it in menu.take(6).map { choice -> choice.family } })
    }

    @Test
    fun `a limited catalog never introduces a blocked alternative or drops a slot`() {
        assertEquals(menu.take(5).map { it.family }, suggest(5, options = menu.take(5)))
        assertEquals(menu.takeLast(4).map { it.family }, suggest(4, options = menu.takeLast(4)))
    }

    @Test
    fun `fourth sets favor upper lifts while preserving explicit prescriptions`() {
        val items = menu.take(2).plus(menu.drop(6).take(4)).map { DraftItem(it.id, it.name, plan) }
        val day = DraftDay("Push", items)
        val legs = setOf(0L, 1L)
        val adjusted = day.useBudget(brief, "", 75, legs + 6L, legs)
        assertEquals(20, adjusted.items.sumOf { it.plan.sets })
        assertEquals(6, adjusted.items.filter { it.id in legs }.sumOf { it.plan.sets })
        val explicit = day.useBudget(brief, "Keep three sets", 75, legs + 6L, legs)
        assertTrue(explicit.items.all { it.plan.sets == 3 && it.plan.rest == 90 })
    }
}
