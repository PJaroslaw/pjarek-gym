package com.pjarek.gym.service

import com.pjarek.gym.model.ProgressRange
import com.pjarek.gym.model.ProgressSession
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
}
