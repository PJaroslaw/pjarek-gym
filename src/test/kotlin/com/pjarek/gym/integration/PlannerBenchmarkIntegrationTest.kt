package com.pjarek.gym.integration

import com.pjarek.gym.model.Tracking
import com.pjarek.gym.model.TrainingDraft
import com.pjarek.gym.service.RoutinePlanner
import java.util.UUID
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.junit.jupiter.api.MethodOrderer
import org.junit.jupiter.api.Order
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestMethodOrder
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.context.TestPropertySource

@EnabledIfEnvironmentVariable(named = "RUN_PLANNER_BENCHMARK", matches = "true")
@TestPropertySource(properties = ["logging.level.com.pjarek.gym.service.PlanningModel=DEBUG"])
@TestMethodOrder(MethodOrderer.OrderAnnotation::class)
class PlannerBenchmarkIntegrationTest : IntegrationTestSupport() {
    @Autowired lateinit var planner: RoutinePlanner

    @Test
    @Order(1)
    fun pullups() = benchmark(
        "Intermediate pull-up progression. Include assisted pull-ups. No deadlifts or bench presses. Five exercises each day. 45 minutes."
    )

    @Test
    @Order(2)
    fun beginner() = benchmark(
        "Beginner core fitness. No equipment or furniture or jumping. Four exercises per day. 25 minutes."
    )

    @Test
    @Order(3)
    fun advanced() = benchmark(
        "Advanced chest and shoulders at a full gym. Six exercises per day. No repeats across days or bodyweight. 60 minutes."
    )

    @Test
    @Order(4)
    fun mixed() = benchmark(
        "Run on a treadmill for 15 minutes first every day, then three strength exercises and finish with a timed core hold. No barbells or deadlifts."
    )

    private fun benchmark(request: String) {
        val start = System.nanoTime()
        fun elapsed() = (System.nanoTime() - start) / 1_000_000
        println("PLANNER request $request")
        try {
            val brief = planner.interpret("Three days per week. $request")
            println("PLANNER brief ${elapsed()}ms days=${brief.days} count=${brief.count} minutes=${brief.minutes} " +
                "equipment=[${brief.equipment}] include=[${brief.include}] exclude=[${brief.exclude}] unique=${brief.unique}")
            val draft = planner.generate(UUID.randomUUID(), brief)
            draft.days.forEach { day ->
                val items = day.items.joinToString(" | ") { item ->
                    val target = with(item.plan) {
                        when {
                            targetSeconds != null -> "${targetSeconds}s"
                            minReps == maxReps -> "$minReps reps"
                            else -> "$minReps–$maxReps reps"
                        }
                    }
                    "${item.name} (${item.plan.tracking}) ${item.plan.sets} x $target"
                }
                println("PLANNER ${day.name} ~${day.minutes}min $items")
            }
            verify(request, draft)
            println("PLANNER PASS ${elapsed()}ms")
        } catch (error: Throwable) {
            println("PLANNER FAIL ${elapsed()}ms ${error.message}")
            throw error
        }
    }

    private fun verify(request: String, draft: TrainingDraft) {
        assertEquals(3, draft.days.size)
        val items = draft.days.flatMap { it.items }
        assertTrue(items.none { it.plan.targetSeconds == 1 || (it.plan.sets == 1 && it.plan.maxReps == 1) },
            "Found a one-second or single-rep placeholder")
        when {
            request.startsWith("Intermediate") -> {
                assertTrue(draft.days.all { it.items.size == 5 && it.minutes <= 45 })
                assertTrue(items.any { it.plan.tracking in listOf(Tracking.ASSISTED, Tracking.BAND) && it.name.contains("pull", true) })
                assertTrue(items.none { Regex("deadlift|bench press", RegexOption.IGNORE_CASE).containsMatchIn(it.name) })
            }
            request.startsWith("Beginner") -> {
                assertTrue(draft.days.all { it.items.size == 4 && it.minutes <= 25 })
                assertEquals("body only", draft.brief.equipment)
                assertTrue(items.none { it.plan.tracking == Tracking.WEIGHTED || it.name.contains("jump", true) })
            }
            request.startsWith("Advanced") -> {
                assertTrue(draft.days.all { it.items.size == 6 && it.minutes <= 60 })
                assertEquals(18, items.distinctBy { it.id }.size)
                assertTrue(items.none { it.plan.tracking.bodyweight })
            }
            else -> draft.days.forEach { day ->
                assertEquals(5, day.items.size)
                assertTrue(day.items.first().name.contains("treadmill", true))
                assertEquals(900, day.items.first().plan.targetSeconds)
                assertEquals(Tracking.TIMED, day.items.last().plan.tracking)
                assertTrue(day.items.subList(1, 4).none { it.plan.tracking.timed })
                assertTrue(day.items.none { Regex("barbell|deadlift", RegexOption.IGNORE_CASE).containsMatchIn(it.name) })
            }
        }
    }
}
