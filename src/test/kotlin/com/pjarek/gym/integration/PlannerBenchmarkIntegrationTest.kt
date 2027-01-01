package com.pjarek.gym.integration

import com.pjarek.gym.model.Tracking
import com.pjarek.gym.service.RoutinePlanner
import java.util.UUID
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired

@EnabledIfEnvironmentVariable(named = "RUN_PLANNER_BENCHMARK", matches = "true")
class PlannerBenchmarkIntegrationTest : IntegrationTestSupport() {
    @Autowired lateinit var planner: RoutinePlanner

    @ParameterizedTest
    @ValueSource(strings = [
        "Intermediate pull-up progression. Include assisted pull-ups. No deadlifts or bench presses. Five exercises each day. 45 minutes.",
        "Beginner core fitness. No equipment or furniture or jumping. Four exercises per day. 25 minutes.",
        "Advanced chest and shoulders at a full gym. Six exercises per day. No repeats across days or bodyweight. 60 minutes.",
        "Run on a treadmill for 15 minutes first every day, then three strength exercises and finish with a timed core hold. No barbells or deadlifts."
    ])
    fun benchmark(request: String) {
        val start = System.nanoTime()
        val brief = planner.interpret("Three days per week. $request")
        val draft = planner.generate(UUID.randomUUID(), brief)
        println("${(System.nanoTime() - start) / 1_000_000} ms: $draft")
        assertEquals(3, draft.days.size)
        val items = draft.days.flatMap { it.items }
        when {
            request.startsWith("Intermediate") -> {
                assertTrue(draft.days.all { it.items.size == 5 && it.minutes <= 45 })
                assertTrue(items.any { it.plan.tracking in listOf(Tracking.ASSISTED, Tracking.BAND) && it.name.contains("pull", true) })
                assertTrue(items.none { Regex("deadlift|bench press", RegexOption.IGNORE_CASE).containsMatchIn(it.name) })
            }
            request.startsWith("Beginner") -> {
                assertTrue(draft.days.all { it.items.size == 4 && it.minutes <= 25 })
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
