package com.pjarek.gym.service

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper

internal const val flexibleGymRequest = "I am going to a commercial gym 2-3 days a week where 1 day is cardio " +
    "(treadmill 1hour) and the rest is movement focused training (push, pull) i want a concrete routine that I can follow " +
    "and track my progression, the workout session should be 1-1.5h long and one day in the routine should be cardio " +
    "focused while the rest should be pull, push, legs"

class TrainingScheduleTest {
    private val guess = JsonMapper.builder().build().readTree("""
        {"name":"Gym","days":1,"minutes":45,"count":4,"focuses":["Arms"],"include":"treadmill"}
    """)

    @Test
    fun `recognizes explicit shared focuses without treating exercises as splits`() {
        fun rotation(text: String) = guess.toTrainingBrief("Two days per week. $text").sessions.map { it.focus }
        assertEquals(listOf("Lower Body + Core", "Upper Body + Core"), rotation("Lower/upper with core on both days"))
        assertEquals(listOf("Push + Pull", "Legs + Pull"), rotation("Push and pull on day one, legs & pull on day two"))
        assertEquals(listOf("Push + Legs", "Pull + Legs"), rotation("Push, pull and legs"))
        assertEquals(List(2) { "Full Body + Core" }, rotation("Full-body + core"))
        for (text in listOf("No full body days", "Upper back and lower back", "Push-ups and pull-ups")) {
            assertTrue(guess.toTrainingBrief(text).sessions.all { it.kind == "training" }, text)
        }
    }

    @Test
    fun `explicit split and duration ranges take precedence over the model`() {
        val brief = guess.toTrainingBrief(flexibleGymRequest)
        assertEquals(2..3, brief.minVisits..brief.maxVisits)
        assertEquals(3, brief.days)
        assertEquals(0, brief.count)
        assertEquals(0, guess.toTrainingBrief("Push pull legs, three days a week. 60–90 minutes.").count)
        assertEquals(7, guess.toTrainingBrief("Push pull legs. Seven exercises per session.").count)
        assertEquals(90, brief.minutes)
        assertEquals("", brief.include)
        assertEquals("", brief.equipment)
        val (cardio, push, pull) = brief.sessions
        assertTrue(cardio.cardio)
        assertEquals("treadmill", cardio.required)
        assertEquals(60, cardio.minutes)
        assertEquals("Push + Legs", push.focus)
        assertEquals("Pull + Legs", pull.focus)
        assertTrue(listOf(push, pull).all { it.kind == "strength" && it.minimum == 60 && it.minutes == 90 })
    }

    @Test
    fun `rest durations are not validated as sessions or used to replace the workout window`() {
        val request = "Three days a week, 45-minute sessions with 1–2 minutes rest between sets"
        val brief = guess.toTrainingBrief(request)
        assertEquals(3, brief.days)
        assertTrue(brief.sessions.all { it.minutes == 45 && it.minimum == 0 })
        for (rest in listOf("Rest for 1-2 min", "Breaks of 5–8 minutes", "1 to 2 minutes of rest",
            "1–2 minutes between sets", "Rest intervals: 1–3 min", "5-minute breaks")) {
            val session = guess.toTrainingBrief("$rest. Sessions 60–90 minutes. $rest.").session(0)
            assertEquals(60..90, session.minimum..session.minutes, rest)
        }
        assertEquals(75, guess.toTrainingBrief("Rest 5 minutes between sets. Train for 75 minutes.").minutes)
        assertThrows(IllegalArgumentException::class.java) { guess.toTrainingBrief("Sessions 1–2 minutes.") }
    }

    @Test
    fun `handle compact decimal units and ranges in either order`() {
        for (range in listOf("1h to 90min", "60–90 minutes", "1 - 1.5 hours")) {
            val brief = guess.toTrainingBrief("Three days per week. Sessions $range. One cardio day with 45 minutes treadmill.")
            assertEquals(45, brief.session(0).minutes)
            assertEquals(60, brief.session(1).minimum)
            assertEquals(90, brief.session(1).minutes)
        }
        assertEquals(90, guess.toTrainingBrief("Train 1.5h").minutes)
        val compact = guess.toTrainingBrief("2–4 sessions of 1 hour 30 minutes")
        assertEquals(90, compact.minutes)
        assertEquals(2..4, compact.minVisits..compact.maxVisits)
        assertThrows(IllegalArgumentException::class.java) { guess.toTrainingBrief("Sessions 90-45 min") }
        assertThrows(IllegalArgumentException::class.java) { guess.toTrainingBrief("4-2 days per week") }
    }
}
