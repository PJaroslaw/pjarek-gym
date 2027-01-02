package com.pjarek.gym.service

import com.pjarek.gym.model.ExerciseEffort
import com.pjarek.gym.model.ProgressRange
import com.pjarek.gym.model.RecordedSet
import com.pjarek.gym.model.Tracking
import java.time.LocalDate
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ExerciseProgressTest {
    private val today = LocalDate.of(2027, 1, 1)
    private fun effort(n: Long, set: RecordedSet) =
        ExerciseEffort(UUID(0,n), today.minusDays(n), "Workout", 1, "Exercise", set)

    private fun report(vararg rows: ExerciseEffort) =
        exerciseProgress("Exercise", rows.toList(), ProgressRange(4,today), "KG")

    @Test
    fun `assistance compares the same reps and trends up as assistance falls`() {
        fun assisted(days: Long, reps: Int, kg: Int) =
            effort(days, RecordedSet(Tracking.ASSISTED, reps, assistanceKg = kg.toBigDecimal()))
        val report = report(assisted(80,8,5), assisted(5,8,20), assisted(0,8,10), assisted(0,4,7),
            effort(0,RecordedSet(Tracking.ADDED,3,5.toBigDecimal())), effort(0,RecordedSet(Tracking.BODYWEIGHT,6)))
        assertEquals(2, report.history.size)
        assertEquals(4, report.history.first().sets.size)
        val help = report.trends.first()
        assertEquals("5 kg", help.record)
        assertEquals(listOf("20 kg","10 kg"), help.points.map { it.label })
        assertTrue(help.points.first().y > help.points.last().y)
        assertEquals(listOf("5 kg","7 kg","+5 kg","6 reps","6 reps"), report.trends.map { it.record })
    }

    @Test
    fun `cardio missing distance only contributes time and timed work stays separate`() {
        val result = report(effort(1,RecordedSet(Tracking.CARDIO, seconds=600)),
            effort(0,RecordedSet(Tracking.CARDIO, seconds=1500, distance=5.toBigDecimal())),
            effort(0,RecordedSet(Tracking.TIMED, seconds=45)), effort(0,RecordedSet(Tracking.TIMED, seconds=30)))
        assertEquals(listOf("5:00 /km","5 km","25:00","0:45","1:15"), result.trends.map { it.record })
        assertEquals(listOf(1,1,2,1,1), result.trends.map { it.points.size })
    }

    @Test
    fun `weight records ignore failed attempts and estimate from one to ten reps only`() {
        val result = report(effort(0,RecordedSet(Tracking.WEIGHTED,0,180.toBigDecimal())),
            effort(0,RecordedSet(Tracking.WEIGHTED,1,110.toBigDecimal())),
            effort(0,RecordedSet(Tracking.WEIGHTED,6,100.toBigDecimal())),
            effort(0,RecordedSet(Tracking.WEIGHTED,12,95.toBigDecimal())))
        assertEquals(listOf("110 kg","12 reps","1850 kg","120 kg"), result.trends.map { it.record })
        assertEquals(4,result.history.single().sets.size)
    }

    @Test
    fun `each band label is its own comparison`() {
        val report = report(effort(0,RecordedSet(Tracking.BAND,8,band="Blue")), effort(0,RecordedSet(Tracking.BAND,6,band="Red")))
        assertEquals(listOf("8 reps","6 reps"), report.trends.map { it.record })
    }
}
