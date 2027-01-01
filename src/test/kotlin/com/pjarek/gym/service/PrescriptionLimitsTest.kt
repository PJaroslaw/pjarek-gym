package com.pjarek.gym.service

import com.pjarek.gym.model.ExercisePlan
import com.pjarek.gym.model.Tracking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper

class PrescriptionLimitsTest {
    private val mapper = JsonMapper.builder().build()
    private val defaults = PrescriptionLimits("General fitness", "")
    private val excessive = mapper.readTree("""{"sets":2,"target":30,"rest":4}""")

    @Test
    fun `unrequested high reps and short recovery use standard working targets`() {
        val type = Tracking.WEIGHTED
        assertEquals(ExercisePlan(type, 2, 8, 12, null, 60), defaults.read(excessive, type).plan(type))
        val single = mapper.readTree("""{"sets":1,"target":45,"rest":4}""")
        assertEquals(12, defaults.read(single, Tracking.BODYWEIGHT).maxReps)
        val malformed = mapper.readTree("""{"sets":2,"target":10}""")
        assertThrows(IllegalArgumentException::class.java) { defaults.read(malformed, type) }
    }

    @Test
    fun `volume and rest exceptions are independent and do not apply to timed targets`() {
        val explicit = PrescriptionLimits("30 reps per set", "")
        val plan = explicit.read(excessive, Tracking.BAND).plan(Tracking.BAND)
        assertEquals(30, plan.maxReps)
        assertEquals(60, plan.rest)
        val ordinary = PrescriptionLimits("3 sets of 10 reps, rest 60 seconds", "")
        assertEquals(12, ordinary.read(excessive, Tracking.WEIGHTED).maxReps)
        assertEquals(60, ordinary.read(excessive, Tracking.WEIGHTED).rest)
        assertEquals(4, PrescriptionLimits("4 seconds of rest", "").read(excessive, Tracking.WEIGHTED).rest)
        val shortRest = PrescriptionLimits("General fitness", "Use short rests")
        assertEquals(4, shortRest.read(excessive, Tracking.WEIGHTED).rest)
        val timed = defaults.read(excessive, Tracking.TIMED).plan(Tracking.TIMED)
        assertEquals(30, timed.targetSeconds)
        assertNull(timed.maxReps)
        val highVolume = mapper.readTree("""{"sets":6,"target":2,"rest":180}""")
        assertEquals(3, defaults.read(highVolume, Tracking.ADDED).sets)
        val doubles = PrescriptionLimits("Strength 6x2", "").read(highVolume, Tracking.ADDED)
        assertEquals(6, doubles.sets)
        assertEquals(2, doubles.maxReps)
    }
}
