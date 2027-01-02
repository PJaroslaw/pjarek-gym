package com.pjarek.gym.service

import com.pjarek.gym.model.MuscleWork
import com.pjarek.gym.model.ProgressRange
import com.pjarek.gym.model.ProgressSession
import com.pjarek.gym.model.Tracking
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class ProgressTest {
    private val range = ProgressRange(4, LocalDate.of(2027, 1, 3))
    private val run = ProgressSession(UUID.randomUUID(), "Run", range.start, 1800, 1700, BigDecimal.ZERO, true)

    @Test
    fun `weeks cross year boundaries and distinguish no weight from no session`() {
        assertEquals(LocalDate.of(2026, 12, 7), range.start)
        val result = weeklyProgress(range, listOf(run), "KG", "volume", null)
        assertEquals(0, result.selected)
        assertEquals("0 kg", result.current.value)
        assertEquals("No workouts", result.weeks.last().value)
        assertEquals(0.0, result.current.height)
        assertThrows(IllegalArgumentException::class.java) { weeklyProgress(range, emptyList(), "KG", "time", 4) }
        assertThrows(IllegalArgumentException::class.java) { ProgressRange(4000) }
    }

    @Test
    fun `mixed sessions count once and their cardio is included in activity totals`() {
        val sessions = listOf(run, run.copy(cardioOnly = false, cardio = 100))
        val result = weeklyProgress(range, sessions, "KG", "time", null)
        assertEquals("1h 0m", result.duration)
        assertEquals(50.0, result.current.cardioShare)
        assertEquals("30m", result.cardio)
    }

    @Test
    fun `shared primary muscles count once per set and dates stay distinct from workouts`() {
        val row = MuscleWork(UUID.randomUUID(), range.start, 1, "Press", "chest, shoulders, Chest", 3, Tracking.WEIGHTED)
        val report = muscleProgress(range, listOf(row, row.copy(sets = 1, tracking = Tracking.ADDED),
            row.copy(workout = UUID.randomUUID(), primary = "chest", exerciseId = 2, name = "Fly"),
            row.copy(workout = UUID.randomUUID(), day = range.today, primary = "chest", sets = 2)))
        assertEquals(listOf("Chest", "Shoulders"), report.map { it.name })
        assertEquals(listOf(9, 4), report.map { it.sets })
        val chest = report.first()
        assertEquals(3, chest.sessions)
        assertEquals(2, chest.days)
        assertEquals("3 Jan", chest.lastTrained)
        assertEquals(listOf(7, 0, 0, 2), chest.weeks.map { it.sets })
        assertEquals(listOf(6, 3), chest.exercises.map { it.sets })
        assertEquals("Unclassified", muscleProgress(range, listOf(row.copy(primary = ""))).single().name)
    }
}
