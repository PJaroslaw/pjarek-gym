package com.pjarek.gym.service

import com.pjarek.gym.model.SetInput
import com.pjarek.gym.model.Tracking
import com.pjarek.gym.model.clockLabel
import com.pjarek.gym.model.durationSeconds
import com.pjarek.gym.model.paceLabel
import java.math.BigDecimal
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class TrackingTest {
    @Test
    fun `suggestions use the movement and equipment with a weighted default`() {
        fun suggest(name: String, equipment: String? = null) =
            Tracking.suggest(mapOf("name" to name, "equipment" to equipment))
        assertEquals(Tracking.BODYWEIGHT, suggest("Pullups"))
        for (name in listOf("Rope Climb", "Side To Side Chins", "Inverted Row with Straps", "Mixed Grip Chin")) {
            assertEquals(Tracking.BODYWEIGHT, suggest(name, "other"))
        }
        assertEquals(Tracking.TIMED, suggest("Battling Ropes", "other"))
        assertEquals(Tracking.WEIGHTED, suggest("Lying Close-Grip Barbell Triceps Press To Chin"))
        assertEquals(Tracking.BODYWEIGHT, suggest("Incline push-ups"))
        assertEquals(Tracking.BODYWEIGHT, suggest("Crunch", "body only"))
        assertEquals(Tracking.BAND, suggest("Band Assisted Pull-Up"))
        assertEquals(Tracking.ASSISTED, suggest("Assisted Pull-ups"))
        assertEquals(Tracking.ADDED, suggest("Weighted Dips"))
        assertEquals(Tracking.TIMED, suggest("Side Plank", "body only"))
        assertEquals(Tracking.TIMED, suggest("Dead hang"))
        assertEquals(Tracking.CARDIO, suggest("Running, Treadmill"))
        assertEquals(Tracking.CARDIO, Tracking.suggest(mapOf("category" to "cardio")))
        assertEquals(Tracking.WEIGHTED, suggest("Unknown"))
    }

    @Test
    fun `duration accepts seconds or clock times and rounds pace at the minute boundary`() {
        assertEquals(90, durationSeconds("90"))
        assertEquals(90, durationSeconds("1:30"))
        assertEquals(3723, durationSeconds("1:02:03"))
        assertEquals("1:02:03", clockLabel(3723))
        assertEquals("5:00 /km", paceLabel(BigDecimal("299.9")))
        for (invalid in listOf("", "1:60", "0:00", "1:5", "1:02:03:04", "-1", "9999999:00:00")) {
            assertThrows(IllegalArgumentException::class.java) { durationSeconds(invalid) }
        }
    }

    @Test
    fun `sets reject irrelevant or missing measurements`() {
        val invalid = listOf(
            Tracking.BODYWEIGHT to SetInput(8, BigDecimal.TEN),
            Tracking.BODYWEIGHT to SetInput(8, mode = Tracking.CARDIO),
            Tracking.ADDED to SetInput(8, BigDecimal.ZERO),
            Tracking.ASSISTED to SetInput(8, assistance = BigDecimal("0.1")),
            Tracking.ASSISTED to SetInput(8, assistance = BigDecimal.ZERO),
            Tracking.BAND to SetInput(8, band = " "),
            Tracking.TIMED to SetInput(8, duration = "1:00"),
            Tracking.TIMED to SetInput(duration = "30", distance = BigDecimal.ONE),
            Tracking.CARDIO to SetInput(distance = BigDecimal.ONE),
            Tracking.CARDIO to SetInput(duration = "1:00", distance = BigDecimal.ZERO),
            Tracking.CARDIO to SetInput(duration = "5:00", distance = BigDecimal("1.0001"))
        )
        for ((tracking, input) in invalid) {
            assertThrows(IllegalArgumentException::class.java) { input.record(tracking, "LB") }
        }
    }
}
