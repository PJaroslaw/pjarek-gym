package com.pjarek.gym.service

import com.pjarek.gym.model.DraftDay
import com.pjarek.gym.model.DraftItem
import com.pjarek.gym.model.ExercisePlan
import com.pjarek.gym.model.Tracking
import com.pjarek.gym.model.TrainingBrief
import com.pjarek.gym.model.TrainingDraft
import com.pjarek.gym.repository.ExerciseRepository
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.anyMap
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import tools.jackson.databind.json.JsonMapper

class PlanningTest {
    @Test
    fun `a full length goal and refinement can be reused without growing the request`() {
        val model = mock(PlanningModel::class.java)
        val planner = RoutinePlanner(model, ExerciseSearchService(repo), repo, rules)
        val owner = UUID.randomUUID()
        val goal = brief.copy(request = "Core".padEnd(1500, 'x'))
        val change = "More holds".padEnd(500, 'y')
        val previous = TrainingDraft(goal, listOf(DraftDay("Core", listOf(plank.copy(locked = true)))))
        val outline = JsonMapper.builder().build().readTree("""{"days":[{"name":"Core","terms":["plank"]}]}""")
        `when`(model.ask(anyString(), anyMap())).thenReturn(outline)
        `when`(repo.active(4)).thenReturn(true)
        `when`(repo.find(4)).thenReturn(row)
        val updated = planner.generate(owner, goal, previous, change = change)
        assertEquals(goal, updated.brief)
        assertEquals(listOf(change), planner.generate(owner, goal, updated, onlyDay = 0).refinements)
        assertThrows(IllegalArgumentException::class.java) { planner.generate(owner, goal, updated, change = change + "!") }
    }

    private val repo = mock(ExerciseRepository::class.java)
    private val rules = DraftRules(repo)
    private val brief = TrainingBrief("Get stronger", "Core", 1, 10, 1, "body only", "jumping", "", false)
    private val plank = DraftItem(4, "Plank", ExercisePlan(Tracking.TIMED, 2, null, null, 60, 30))
    private val row = mapOf("id" to 4L, "name" to "Plank", "equipment" to "body only")

    private val modelGuess = JsonMapper.builder().build().readTree("""
        {"name":"Core","days":4,"minutes":15,"count":3,"equipment":"",
         "exclude":"jumping, deadlift, bodyweight","include":"angle, core","unique":true}
    """)

    @Test
    fun `explicit numbers and equipment override invented restrictions`() {
        val result = modelGuess.toTrainingBrief("Two days. No equipment or furniture or jumping. Four exercises per day. 25 minutes.")
        assertEquals(2, result.days)
        assertEquals(4, result.count)
        assertEquals(25, result.minutes)
        assertEquals("body only", result.equipment)
        assertEquals("jumping", result.exclude)
        assertTrue(result.include.isBlank())
        assertFalse(result.unique)
        assertTrue(result.allows(row, Tracking.TIMED))
        assertFalse(result.allows(row + ("name" to "Hanging Leg Raise"), Tracking.BODYWEIGHT))
        assertFalse(result.allows(row + ("equipment" to "machine"), Tracking.CARDIO))
    }

    @Test
    fun `goals do not become required movements and explicit no repeats survives extraction`() {
        val result = modelGuess.toTrainingBrief("Chest and shoulders at a full gym. No repeats across days or bodyweight.")
        assertTrue(result.unique)
        assertEquals("bodyweight", result.exclude)
        assertEquals("", result.include)
        assertFalse(result.allows(row, Tracking.TIMED))
        val required = modelGuess.toTrainingBrief("Include assisted pull-ups. No deadlifts or bench presses.")
        assertEquals("assisted pull-up", required.include)
        assertFalse(required.allows(row + ("name" to "Dumbbell Bench Press"), Tracking.WEIGHTED))
        assertFalse(required.allows(row + ("name" to "Romanian Deadlift"), Tracking.WEIGHTED))
    }

    @Test
    fun `Qwen pull-up progression remains a goal alongside required assisted pull-ups`() {
        val guess = JsonMapper.builder().build().readTree("""
            {"name":"Pull","days":3,"minutes":45,"count":5,"include":"pull-up progression, assisted pull-up",
             "exclude":"deadlifts, bench presses"}
        """)
        val request = "Three days per week. Intermediate pull-up progression. Include assisted pull-ups. " +
            "No deadlifts or bench presses. Five exercises each day. 45 minutes."
        val result = guess.toTrainingBrief(request)
        assertEquals("assisted pull-up", result.include)
        assertEquals("deadlifts, bench presses", result.exclude)
        assertTrue(TrainingFocus(result, "").pullUps)
        assertTrue(TrainingFocus(result, "").assistedPractice)
    }

    @Test
    fun `only explicitly requested movements survive alongside goals and exclusions`() {
        val guess = JsonMapper.builder().build().readTree("""
            {"name":"Gym","days":2,"minutes":45,"count":0,
             "include":"squat, bench press progression, cable row, push-up, deadlift"}
        """)
        val request = "Improve my squat. Include cable rows, push-ups and bench press progression. No deadlifts."
        assertEquals("cable row, push-up", guess.toTrainingBrief(request).include)
        assertEquals("squat, cable row", guess.toTrainingBrief("Include squats and cable rows.").include)
        assertEquals("push-up", guess.toTrainingBrief("Push-ups every session. Improve my squat.").include)
        assertEquals("squat, cable row, push-up", guess.toTrainingBrief("Squats, cable rows and push-ups are required.").include)
        assertEquals("push-up", guess.toTrainingBrief("Improve my squat and include push-ups.").include)
    }

    @Test
    fun `catalog names complete partial model suggestions without inventing requirements or gear restrictions`() {
        val search = mock(ExerciseSearchService::class.java)
        val names = listOf("Barbell Squat", "Dumbbell Bench Press", "Romanian Deadlift", "Barbell Deadlift")
        `when`(search.search(anyString())).thenReturn(names.map { mapOf("name" to it) })
        val guess = JsonMapper.builder().build().readTree("""
            {"name":"Gym","days":3,"minutes":45,"count":0,"include":"bench press, deadlift, squat","equipment":"dumbbell"}
        """)
        fun interpret(request: String) = guess.toTrainingBrief(request, request.listedExercises(search))

        val brief = interpret("No jumping, include dumbbell bench press, Romanian deadlift and barbell squats.")
        assertEquals("dumbbell bench press, romanian deadlift, barbell squat", brief.include)
        assertEquals("", brief.equipment)
        assertEquals("jumping", brief.exclude)
        assertEquals("barbell squat", interpret("I’d like barbell squat and an unknown lift.").include)
        assertEquals("", interpret("I want to improve my bench press and deadlift.").include)
        assertEquals("", interpret("I want barbell squats or deadlifts.").include)
        assertEquals("", interpret("I don't want to include deadlifts.").include)
        assertEquals("", interpret("Do not include barbell squats.").include)
        assertEquals("", interpret("Never include deadlifts.").include)
        assertEquals("deadlift", interpret("I don't want deadlifts.").exclude)
    }

    @Test
    fun `duration of an opening run is separate from the session budget`() {
        val request = "Start every workout with a 12-minute treadmill run, then two strength exercises and finish with a timed core hold."
        val result = modelGuess.toTrainingBrief(request)
        assertEquals(4, result.count)
        val pattern = DayPattern.reviewed(result)
        assertEquals(720, pattern.runSeconds)
        assertEquals(45, result.minutes)
        assertEquals(35, modelGuess.toTrainingBrief("$request 35 minutes per session.").minutes)
        assertTrue(pattern.coreFinish)
        assertThrows(IllegalArgumentException::class.java) { rules.day(result.copy(count = 1), DraftDay("Wrong", listOf(plank))) }
        val edited = result.copy(include = "", count = 1)
        rules.day(edited, DraftDay("Updated", listOf(plank)))
    }

    @Test
    fun `checks aliases exclusions assistance and time including transitions`() {
        assertEquals(movement("Flat Dumbbell Press"), movement("Dumbbell Bench Press"))
        assertEquals(movement("Lateral Raise (Dumbbell)"), movement("Dumbbell Lateral Raise"))
        assertTrue(matchesTerm("assisted pull-ups", "Band Assisted Pull-Up", Tracking.BAND))
        assertFalse(brief.allows(row + ("name" to "Squat Jump"), Tracking.BODYWEIGHT))
        assertFalse(brief.allows(row + ("equipment" to "machine"), Tracking.TIMED))
        val run = DraftItem(8, "Running, Treadmill", ExercisePlan(Tracking.CARDIO, 1, null, null, 900, 0))
        val day = DraftDay("Mixed", listOf(run, plank))
        assertEquals(18L, day.minutes)
        assertThrows(IllegalArgumentException::class.java) { rules.day(brief.copy(count = 2), day) }
        val draft = TrainingDraft(brief.copy(days = 2, unique = true), List(2) { DraftDay("A", listOf(plank)) })
        assertThrows(IllegalArgumentException::class.java) { rules.validate(draft) }
        assertThrows(IllegalArgumentException::class.java) { rules.validate(draft.copy(brief = brief.copy(days = 2))) }
    }

    @Test
    fun `body only checks equipment hidden by bodyweight catalog labels in selection and validation`() {
        fun exercise(name: String) = row + ("name" to name)
        assertTrue(brief.allows(exercise("Pushups"), Tracking.BODYWEIGHT))
        for (name in listOf("Close-Grip Push-Up off of a Dumbbell", "Incline Push-Up", "Decline Crunch")) {
            val variant = exercise(name)
            val tracking = Tracking.suggest(variant)
            assertEquals(Tracking.BODYWEIGHT, tracking)
            assertFalse(brief.allows(variant, tracking), name)
            `when`(repo.active(4)).thenReturn(true)
            `when`(repo.find(4)).thenReturn(variant)
            val item = DraftItem(4, name, ExercisePlan(tracking, 2, 8, 10, null, 60))
            val draft = TrainingDraft(brief, listOf(DraftDay("Strength", listOf(item))))
            assertThrows(IllegalArgumentException::class.java) { rules.validate(draft) }
            rules.validate(draft.copy(brief = brief.copy(equipment = "")))
        }
    }

    @Test
    fun `Ollama gets bounded schema and original request even when repairing an invented ID`() {
        val mapper = JsonMapper.builder().build()
        val responses = ArrayDeque(listOf(
            """{"days":[{"name":"Core","terms":["plank"]}]}""",
            """{"items":[{"id":99}]}""",
            """{"items":[{"id":4,"sets":2,"target":60,"rest":30}]}""",
            "malformed"
        ))
        val requests = mutableListOf<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/chat") { exchange ->
            requests.add(exchange.requestBody.bufferedReader().readText())
            val body = mapper.writeValueAsBytes(mapOf("message" to mapOf("content" to responses.removeFirst())))
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val model = PlanningModel(mapper, "http://127.0.0.1:${server.address.port}", "test", keepAliveMinutes = 17)
            val planner = RoutinePlanner(model, ExerciseSearchService(repo), repo, rules)
            `when`(repo.searchLibrary("plank", listOf("plank"))).thenReturn(listOf(row))
            `when`(repo.active(4)).thenReturn(true)
            `when`(repo.find(4)).thenReturn(row)
            val draft = planner.generate(UUID.randomUUID(), brief)
            assertEquals(plank, draft.days.single().items.single())
            assertEquals(3, requests.size)
            assertTrue(requests.all { mapper.readTree(it).string("keep_alive") == "17m" })
            assertTrue(requests.all { "Get stronger" in it && "format" in it })
            assertTrue("listed exercise IDs" in requests.last())
            assertThrows(PlanningFailure::class.java) { planner.interpret("More pullups") }
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `slow provider times out separately from HTTP errors and does not expose provider content`() {
        val mapper = JsonMapper.builder().build()
        val release = CountDownLatch(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/slow/api/chat") { exchange ->
            exchange.requestBody.readAllBytes()
            release.await(5, TimeUnit.SECONDS)
            exchange.close()
        }
        server.createContext("/missing/api/chat") { exchange ->
            exchange.requestBody.readAllBytes()
            val bytes = "private provider information".toByteArray()
            exchange.sendResponseHeaders(404, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val url = "http://127.0.0.1:${server.address.port}"
            assertThrows(IllegalArgumentException::class.java) { PlanningModel(mapper, url, "test", keepAliveMinutes = -1) }
            val missing = PlanningModel(mapper, "$url/missing", "test")
            val http = assertThrows(PlanningFailure::class.java) { missing.ask("test", fields()) }
            assertTrue(http.message!!.contains("HTTP 404"))
            assertFalse(http.message!!.contains("private"))
            val slow = PlanningModel(mapper, "$url/slow", "test", timeoutSeconds = 1)
            val timeout = assertThrows(PlanningFailure::class.java) { slow.ask("test", fields()) }
            assertTrue(timeout.message!!.contains("timed out after 1 second"), timeout.message)
            assertThrows(IllegalArgumentException::class.java) { PlanningModel(mapper, url, "test", timeoutSeconds = 0) }
        } finally {
            release.countDown()
            server.stop(0)
        }
    }
}
