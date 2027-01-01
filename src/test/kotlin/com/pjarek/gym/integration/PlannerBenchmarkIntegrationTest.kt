package com.pjarek.gym.integration

import com.pjarek.gym.model.Tracking
import com.pjarek.gym.model.TrainingDraft
import com.pjarek.gym.service.RoutinePlanner
import com.pjarek.gym.service.flexibleGymRequest
import com.pjarek.gym.service.movementFamily
import com.pjarek.gym.service.movementGroup
import java.util.UUID
import kotlin.math.abs
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.assertAll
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

    @Test
    @Order(5)
    fun split() = benchmark(flexibleGymRequest)

    @Test
    @Order(6)
    fun combined() = benchmark(flexibleGymRequest, combined = true)

    @Test
    @Order(7)
    fun upperLower() = benchmark(SplitCase.UpperLower.request)

    @Test
    @Order(8)
    fun sharedCore() = benchmark(SplitCase.SharedCore.request)

    @Test
    @Order(9)
    fun sharedPull() = benchmark(SplitCase.SharedPull.request)

    @Test
    @Order(10)
    fun fullBody() = benchmark(SplitCase.FullBody.request)

    private fun benchmark(request: String, combined: Boolean = false) {
        val start = System.nanoTime()
        fun elapsed() = (System.nanoTime() - start) / 1_000_000
        println("PLANNER request $request")
        try {
            val splitCase = SplitCase.entries.find { it.request == request }
            val brief = if (request == flexibleGymRequest) {
                val review = planner.interpret(request)
                assertEquals(2..3, review.minVisits..review.maxVisits)
                val (cardio, push, pull) = review.sessions
                assertTrue(cardio.cardio && cardio.minutes == 60 && cardio.required == "treadmill")
                assertEquals(listOf("Cardio", "Push + Legs", "Pull + Legs"), review.sessions.map { it.focus })
                if (combined) review else {
                    val rotation = listOf(cardio, push.copy(focus = "Push"), pull.copy(focus = "Pull"), pull.copy(focus = "Legs"))
                    review.copy(days = rotation.size, sessions = rotation)
                }
            } else planner.interpret(if (splitCase == null) "Three days per week. $request" else request)
            println("PLANNER brief ${elapsed()}ms days=${brief.days} count=${brief.count} minutes=${brief.minutes} " +
                "equipment=[${brief.equipment}] include=[${brief.include}] exclude=[${brief.exclude}] unique=${brief.unique}")
            if (request.startsWith("Intermediate")) assertEquals("assisted pull-up", brief.include)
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
                    "${item.name} (${item.plan.tracking}) ${item.plan.sets} x $target (rest ${item.plan.rest}s)"
                }
                val sets = day.items.sumOf { it.plan.sets }
                println("PLANNER ${day.name} ~${day.minutes}min sets=$sets | $items")
            }
            if (combined) assertCombinedBalance(draft) { id ->
                jdbc.queryForObject("SELECT primary_muscles FROM exercise WHERE id=?", String::class.java, id)!!
            }
            if (splitCase == null) verify(request, draft, combined)
            else splitCase.checkDraft(draft) { id ->
                jdbc.queryForObject("SELECT primary_muscles FROM exercise WHERE id=?", String::class.java, id)!!
            }
            verifyQuality(request, draft)
            println("PLANNER PASS ${elapsed()}ms")
        } catch (error: Throwable) {
            println("PLANNER FAIL ${elapsed()}ms ${error.message}")
            throw error
        }
    }

    private fun verifyQuality(request: String, draft: TrainingDraft) {
        val checks = draft.days.mapIndexed { index, day ->
            val groups = day.items.groupBy { movementFamily(it.name) }
            val repeats = groups.filterValues { it.size > 1 }.keys
            val percent = day.minutes * 100 / draft.brief.session(index).minutes
            val exercises = day.items.map { item ->
                jdbc.queryForMap("SELECT primary_muscles, difficulty FROM exercise WHERE id=?", item.id)
            }
            val muscles = exercises.map { it["primary_muscles"].toString() }
            println("PLANNER quality ${day.name} time=$percent% repeated=$repeats primary=$muscles")
            val check: () -> Unit = {
                assertTrue(percent >= 60, "${day.name} uses only $percent% of the available time")
                assertTrue(repeats.isEmpty(), "${day.name} repeats $repeats")
                if (day.name.startsWith("Core")) assertTrue(muscles.count { "abdominals" in it } * 2 >= muscles.size,
                    "Misleading title for ${day.name}")
                assertTrue(day.items.none { it.name in setOf("Rope Climb", "London Bridges", "Side To Side Chins",
                    "Battling Ropes", "Chain Press", "Anti-Gravity Press", "Around The Worlds") },
                    "Unexpected specialist exercise in ${day.name}")
                for (item in day.items.filterNot { it.plan.tracking.timed }) {
                    assertTrue(item.plan.minReps!! < item.plan.maxReps!!, "Missing rep range for ${item.name}")
                    assertTrue(item.plan.maxReps in 3..20 && item.plan.rest in 30..180 && item.plan.sets in 1..5,
                        "Unexpected prescription for ${item.name}: ${item.plan}")
                }
                when {
                    request.startsWith("Intermediate") -> {
                        val practice = day.items.first()
                        assertEquals("pull-up", movementFamily(practice.name), "Start with pull-up practice")
                        assertTrue(practice.plan.tracking.bodyweight)
                        assertTrue("Pull-Ups" in day.name)
                        assertTrue(muscles.count { "lats" in it } <= 3, "Too much lat work in ${day.name}")
                        assertTrue(day.items.any { movementFamily(it.name) == "row" }, "Missing horizontal pull")
                        assertTrue(exercises.none { it["difficulty"] == "expert" })
                        assertTrue(day.items.none { it.plan.tracking == Tracking.ADDED ||
                            Regex("(?i)muscle[ -]?up|kipping|rear pull").containsMatchIn(it.name) },
                            "Unexpected advanced variation in ${day.name}")
                        assertTrue(muscles.none { it == "neck" }, "Unrelated neck exercise in ${day.name}")
                    }
                    request.startsWith("Beginner") -> {
                        assertTrue(exercises.all { it["difficulty"] == "beginner" })
                        assertTrue(day.items.all { it.plan.rest in 30..60 }, "Check beginner rest intervals")
                        assertTrue(day.items.all { it.plan.sets >= 2 }, "Too few beginner sets")
                        assertTrue("Core" in day.name)
                        if (index > 0) assertNotEquals(draft.days[index - 1].items.map { it.id }.toSet(),
                            day.items.map { it.id }.toSet(), "Identical consecutive core days")
                        assertTrue(muscles.count { "abdominals" in it } >= 2, "Too little core work in ${day.name}")
                    }
                    request.startsWith("Advanced") -> {
                        assertTrue(movementFamily(day.items.first().name) in setOf("chest press", "shoulder press"),
                            "Start chest and shoulder work with a press")
                        val chest = muscles.count { "chest" in it }
                        val shoulders = muscles.count { "shoulders" in it }
                        assertTrue(chest >= 2 && shoulders >= 2 && abs(chest - shoulders) <= 1,
                            "Uneven chest ($chest) and shoulder ($shoulders) coverage in ${day.name}")
                    }
                }
            }
            check
        }
        assertAll("Routine quality", checks)
    }

    private fun verify(request: String, draft: TrainingDraft, combined: Boolean) {
        if (request == flexibleGymRequest) {
            assertEquals(if (combined) 3 else 4, draft.days.size)
            assertEquals(3600, draft.days.first().items.single().plan.targetSeconds)
            for (day in draft.days.drop(1)) {
                assertTrue(day.minutes in 60L..90L && day.items.size in 5..6)
                assertTrue(day.items.sumOf { it.plan.sets } in 16..20)
                assertTrue(day.items.all { it.plan.minReps!! < it.plan.maxReps!! })
            }
            return
        }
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
                assertTrue(day.name.startsWith("Treadmill & Full Body"))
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

internal fun assertCombinedBalance(draft: TrainingDraft, primary: (Long) -> String) {
    assertEquals(3, draft.days.size)
    val seen = mutableSetOf<String>()
    for ((index, day) in draft.days.drop(1).withIndex()) {
        val legs = day.items.filter { item ->
            primary(item.id).split(", ").any { it in setOf("quadriceps", "hamstrings", "glutes", "calves") }
        }
        val families = day.items.map { movementFamily(it.name) }
        val lowerSets = legs.sumOf { it.plan.sets }
        val total = day.items.sumOf { it.plan.sets }
        assertEquals(2, legs.size, "${day.name} has uneven leg work: $families")
        assertTrue(lowerSets * 5 <= total * 2, "${day.name} has $lowerSets of $total sets for legs")
        assertTrue(families.all(seen::add), "Repeated movement family in ${day.name}: $families")
        if (index == 0) {
            assertTrue(families.first() in setOf("chest press", "shoulder press", "push-up"), families.toString())
            assertTrue(families.any { it in setOf("squat", "leg press", "lunge", "step-up") }, families.toString())
        } else {
            assertTrue(families.first() in setOf("pull-up", "pulldown", "row"), families.toString())
            assertTrue("row" in families && families.any { it in setOf("pull-up", "pulldown") }, families.toString())
            assertTrue(families.any { it in setOf("deadlift", "hip extension") }, families.toString())
        }
    }
}

internal enum class SplitCase(split: String, private val labels: List<String>) {
    UpperLower("Four days per week. Upper/lower body", listOf("Upper Body", "Lower Body", "Upper Body", "Lower Body")),
    SharedCore("Two days per week. Upper body + core / Lower body + core", listOf("Upper Body + Core", "Lower Body + Core")),
    SharedPull("Two days per week. Push + Pull / Legs + Pull", listOf("Push + Pull", "Legs + Pull")),
    FullBody("Three days per week. Full body strength", List(3) { "Full Body" });

    val request = "$split. Six exercises per day. 60 minutes."

    fun checkDraft(draft: TrainingDraft, primary: (Long) -> String) {
        assertEquals(labels, draft.brief.sessions.map { it.focus })
        assertEquals(labels.size, draft.days.size)
        val previous = mutableSetOf<Long>()
        for ((index, day) in draft.days.withIndex()) {
            val counts = day.items.groupingBy {
                movementGroup(movementFamily(it.name), primary(it.id).split(", ").toSet())
            }.eachCount()
            val details = "${day.name} $counts: ${day.items.map { it.name }}"
            assertEquals(6, day.items.size, details)
            assertTrue(day.minutes <= 60, details)
            assertTrue(day.items.count { it.id in previous } <= 2, details)
            previous.addAll(day.items.map { it.id })
            when (this) {
                UpperLower -> if (index % 2 == 0) {
                    assertEquals(mapOf("push" to 3, "pull" to 3), counts, details)
                } else assertEquals(mapOf("legs" to 6), counts, details)
                SharedCore -> {
                    assertTrue(counts.getOrDefault("core", 0) in 1..2, details)
                    if (index == 0) assertEquals(setOf("push", "pull", "core"), counts.keys, details)
                    else assertEquals(setOf("legs", "core"), counts.keys, details)
                }
                SharedPull -> {
                    val main = if (index == 0) "push" else "legs"
                    assertEquals(mapOf(main to 4, "pull" to 2), counts, details)
                }
                FullBody -> assertEquals(mapOf("push" to 2, "pull" to 2, "legs" to 2), counts, details)
            }
        }
    }
}
