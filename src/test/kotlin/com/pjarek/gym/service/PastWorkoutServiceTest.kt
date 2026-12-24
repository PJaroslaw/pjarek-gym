package com.pjarek.gym.service

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class PastWorkoutServiceTest {
    private val zone = ZoneId.of("Europe/Warsaw")
    private val now = Instant.parse("2025-04-01T10:00:00Z")

    @Test
    fun `finish time uses the calendar zone and can be earlier today`() {
        val end = pastWorkoutFinish(LocalDateTime.parse("2025-04-01T00:15"), zone, now)
        assertEquals(Instant.parse("2025-03-31T22:15:00Z"), end.toInstant())
        assertEquals(now, pastWorkoutFinish(LocalDateTime.parse("2025-04-01T12:00"), zone, now).toInstant())
    }

    @Test
    fun `future and nonexistent local times are rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            pastWorkoutFinish(LocalDateTime.parse("2025-04-01T12:01"), zone, now)
        }
        assertThrows(IllegalArgumentException::class.java) {
            pastWorkoutFinish(LocalDateTime.parse("2025-03-30T02:30"), zone, now)
        }
    }
}
