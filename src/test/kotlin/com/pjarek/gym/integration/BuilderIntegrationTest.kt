package com.pjarek.gym.integration

import com.pjarek.gym.model.RecordedSet
import com.pjarek.gym.model.Tracking
import com.pjarek.gym.model.TrainingBrief
import com.pjarek.gym.repository.ExerciseRepository
import com.pjarek.gym.repository.WorkoutRepository
import com.pjarek.gym.service.PlanningModel
import com.pjarek.gym.service.RoutinePlanner
import com.pjarek.gym.service.flexibleGymRequest
import com.pjarek.gym.service.movementFamily
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.time.Instant
import javax.imageio.ImageIO
import org.mockito.ArgumentMatchers.any
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart
import java.util.UUID
import org.hamcrest.Matchers.containsString
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.anyMap
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.mock.web.MockHttpSession
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.*
import tools.jackson.databind.json.JsonMapper

class BuilderIntegrationTest : IntegrationTestSupport() {
    @MockitoBean lateinit var model: PlanningModel
    @Autowired lateinit var planner: RoutinePlanner
    @Autowired lateinit var catalog: ExerciseRepository
    @Autowired lateinit var workouts: WorkoutRepository
    @Autowired lateinit var mapper: JsonMapper
    private val session = MockHttpSession()
    private val athlete = user("exercise-search-test")
    private val url = "/routines/builder"

    private fun page() = mockMvc.perform(get(url).session(session).with(athlete))
        .andExpect(status().isOk).andReturn()

    private fun revision() = page().modelAndView!!.model["revision"].toString()

    private fun submit(action: String, version: String = revision(), vararg fields: Pair<String, String>) =
        mockMvc.perform(post(url).session(session).with(athlete).with(csrf())
            .param("action", action).param("revision", version).apply {
                fields.forEach { (key, value) -> param(key, value) }
            }).andExpect(status().is3xxRedirection)

    @Test
    fun `disabled builder rejects direct requests`() {
        mockMvc.perform(get(url).with(athlete)).andExpect(status().isNotFound)
    }

    @Test
    fun `refinements keep separate limits and preserve recent context across regeneration`() {
        val id = jdbc.queryForObject("SELECT id FROM exercise WHERE name='Plank'", Long::class.java)!!
        `when`(model.enabled).thenReturn(true)
        val prompts = mutableListOf<String>()
        val outline = mapper.readTree("""{"days":[{"name":"Core","terms":["plank"]}]}""")
        val plan = mapper.readTree("""{"items":[{"id":$id,"sets":2,"rest":30,"target":30}]}""")
        `when`(model.ask(anyString(), anyMap())).thenAnswer {
            prompts.add(it.getArgument<String>(0))
            if (prompts.size % 2 == 1) outline else plan
        }
        val goal = "Train core".padEnd(1500, 'a')
        fun generate(change: String, request: String = goal) =
            submit("generate", revision(), "request" to request, "name" to "Home", "days" to "1",
                "minutes0" to "20", "kind0" to "training", "minVisits" to "1", "maxVisits" to "1",
                "count" to "1", "change" to change)
        val changes = listOf("First", "Second", "Third").map { it.padEnd(500, 'b') }
        for (change in changes) {
            generate(change).andExpect(flash().attributeCount(0))
            assertTrue(page().response.contentAsString.contains("$goal</textarea>"))
            assertTrue(prompts.last().contains("Latest change: $change"))
        }
        val before = revision()
        generate("x".repeat(501)).andExpect(flash().attributeExists("errorMessage"))
        assertEquals(before, revision())
        submit("day", revision(), "day" to "0").andExpect(flash().attributeCount(0))
        assertFalse(prompts.last().contains(changes[0]))
        assertTrue(prompts.last().contains(changes[1]) && prompts.last().contains(changes[2]))
        generate("", "New goal").andExpect(flash().attributeCount(0))
        assertTrue(changes.none { it in prompts.last() })
    }

    @Test
    fun `review edit lock regenerate and save one owned routine only once`() {
        val id = jdbc.queryForObject("SELECT id FROM exercise WHERE name='Plank'", Long::class.java)!!
        val owner = jdbc.queryForObject("SELECT id FROM app_user WHERE username='exercise-search-test'", UUID::class.java)!!
        `when`(model.enabled).thenReturn(true)
        val outline = mapper.readTree("""{"days":[{"name":"Core","terms":["plank"]}]}""")
        `when`(model.ask(anyString(), anyMap())).thenReturn(
            mapper.readTree("""{"name":"Home","days":1,"minutes":20,"count":1,"unique":false}"""),
            outline, mapper.readTree("""{"items":[{"id":$id,"sets":2,"rest":15,"target":30}]}"""), outline
        )
        mockMvc.perform(get("/routines").with(athlete)).andExpect(content().string(containsString("Create with AI")))
        assertPostFormsHaveOneCsrfToken(page().response.contentAsString)
        submit("interpret", revision(), "request" to "Train core")
        assertTrue(page().response.contentAsString.contains("Review preferences"))
        submit("generate", revision(), "request" to "Train core", "name" to "Home", "days" to "1", "minutes0" to "20", "kind0" to "training",
            "minVisits" to "1", "maxVisits" to "1", "count" to "1")
            .andExpect(flash().attributeCount(0))
        val preview = page().response.contentAsString
        assertPostFormsHaveOneCsrfToken(preview)
        assertTrue(preview.contains("Plank") && preview.contains("data-exercise-picker"))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM routine WHERE owner_id=?", Int::class.java, owner))
        val location = arrayOf("day" to "0", "position" to "0")
        submit("edit", revision(), *location, "exerciseId" to id.toString(), "tracking" to "TIMED", "target" to "1:30")
            .andExpect(flash().attributeCount(0))
        submit("lock", revision(), *location)
        submit("day", revision(), "day" to "0").andExpect(flash().attributeCount(0))
        assertTrue(page().response.contentAsString.contains("Locked"))
        val version = revision()
        submit("save", version).andExpect(redirectedUrlPattern("/routines/*"))
        submit("save", version).andExpect(flash().attributeExists("errorMessage"))
        assertEquals(90, jdbc.queryForObject("""SELECT i.target_seconds FROM routine_item i JOIN routine_day d ON i.day_id=d.id
            JOIN routine r ON r.id=d.routine_id WHERE r.owner_id=?""", Int::class.java, owner))
    }

    @Test
    fun `history candidates require completed sets and belong only to their owner`() {
        val owner = jdbc.queryForObject("SELECT id FROM app_user WHERE username='exercise-search-test'", UUID::class.java)!!
        val id = jdbc.queryForObject("SELECT id FROM exercise WHERE name='Plank'", Long::class.java)!!
        val workout = workouts.createCompleted(owner, null, "Core", Instant.now(), 100)
        val item = workouts.addExercise(workout, id, Tracking.TIMED)!!
        assertTrue(catalog.recentMovements(owner).isEmpty())
        workouts.insertPastSets(item, listOf(RecordedSet(Tracking.TIMED, seconds = 30)), Instant.now())
        assertEquals(setOf(id), catalog.recentMovements(owner))
        assertTrue(catalog.recentMovements(UUID.randomUUID()).isEmpty())
        jdbc.update("UPDATE workout SET completed_at=completed_at-interval '100 days', started_at=started_at-interval '100 days' WHERE id=?", workout)
        assertTrue(catalog.recentMovements(owner).isEmpty())
    }

    @Test
    fun `screenshot import resolves library exercises and a failed replacement keeps the preview`() {
        `when`(model.enabled).thenReturn(true)
        `when`(model.supportsImages).thenReturn(true)
        `when`(model.readImage(anyString(), anyMap(), any(ByteArray::class.java) ?: byteArrayOf())).thenReturn(
            mapper.readTree("""{"name":"Imported","days":[{"name":"Hold","items":[
                {"exercise":"Plank","sets":3,"rest":45,"seconds":50}
            ]}]}""")
        )
        val bytes = ByteArrayOutputStream()
        ImageIO.write(BufferedImage(40, 40, BufferedImage.TYPE_INT_RGB), "png", bytes)
        fun upload(data: ByteArray) = mockMvc.perform(multipart(url)
            .file(MockMultipartFile("source", "plan.png", "image/png", data))
            .session(session).with(athlete).with(csrf()).param("revision", revision()).param("action", "import"))
        upload(bytes.toByteArray()).andExpect(flash().attributeCount(0))
        val before = revision()
        assertTrue(page().response.contentAsString.contains("0:50"))
        upload("invalid".toByteArray()).andExpect(flash().attributeExists("errorMessage"))
        assertEquals(before, revision())
        assertTrue(page().response.contentAsString.contains("Plank"))
    }

    @Test
    fun `incomplete suggestions still leave space for required and timed exercises`() {
        val owner = UUID.randomUUID()
        `when`(model.ask(anyString(), anyMap())).thenAnswer { invocation ->
            val properties = mapper.readTree(mapper.writeValueAsString(invocation.arguments[1])).path("properties")
            when {
                properties.has("count") -> mapper.readTree("""{"name":"Plan","days":1,"minutes":15,"count":3,
                    "equipment":"","exclude":"jumping, deadlift, bodyweight","include":"core, angle"}""")
                properties.has("days") -> mapper.readTree("""{"days":[{"name":"A","terms":["plank","squat","press","row"]}]}""")
                else -> {
                    val items = properties.path("items")
                    val ids = items.path("items").path("properties").path("id").path("enum").toList()
                    val response = ids.take(items.path("minItems").asInt()).map {
                        mapOf("id" to it.asLong(), "sets" to 1, "target" to 1, "rest" to 30)
                    }
                    mapper.readTree(mapper.writeValueAsString(mapOf("items" to response)))
                }
            }
        }
        val assisted = planner.generate(owner, planner.interpret("Include assisted pull-ups. Three exercises per day."))
        val first = assisted.days.single().items.first()
        assertTrue(first.name.contains("pull", true))
        assertTrue(first.plan.tracking in setOf(Tracking.BAND, Tracking.ASSISTED))
        val home = planner.generate(owner, planner.interpret("No equipment or jumping. Four exercises per day. 25 minutes."))
        assertEquals(4, home.days.single().items.size)
        home.days.single().items.forEach {
            assertEquals("body only", catalog.find(it.id)["equipment"])
            assertTrue(it.plan.targetSeconds != 1 && it.plan.maxReps != 1)
        }
        val mixed = planner.interpret("Every day start with a 10 minute treadmill run, then two strength exercises and finish with a timed core hold.")
        val items = planner.generate(owner, mixed).days.single().items
        assertEquals(4, items.size)
        assertEquals(600, items.first().plan.targetSeconds)
        assertTrue(items.subList(1, 3).none { it.plan.tracking.timed })
        assertEquals(Tracking.TIMED, items.last().plan.tracking)
    }

    private fun stubFlexiblePlanner() {
        `when`(model.enabled).thenReturn(true)
        `when`(model.ask(anyString(), anyMap())).thenAnswer { invocation ->
            val properties = mapper.readTree(mapper.writeValueAsString(invocation.arguments[1])).path("properties")
            when {
                properties.has("count") -> mapper.readTree("""{"name":"Gym","days":3,"minutes":45,"count":0}""")
                properties.has("days") -> {
                    val size = properties.path("days").path("minItems").asInt()
                    val days = List(size) { mapOf("name" to "Mixed", "terms" to listOf("treadmill", "crunch")) }
                    mapper.readTree(mapper.writeValueAsString(mapOf("days" to days)))
                }
                else -> {
                    val items = properties.path("items")
                    val ids = items.path("items").path("properties").path("id").path("enum").toList()
                    val legMuscles = setOf("quadriceps", "hamstrings", "glutes", "calves")
                    val biased = ids.sortedByDescending { catalog.find(it.asLong())["primary_muscles"] in legMuscles }
                    val response = biased.take(items.path("minItems").asInt()).map {
                        mapOf("id" to it.asLong(), "sets" to 3, "target" to 10, "rest" to 60)
                    }
                    mapper.readTree(mapper.writeValueAsString(mapOf("items" to response)))
                }
            }
        }
    }

    @Test
    fun `explicit lifts survive review and regeneration when the model omits every requirement`() {
        stubFlexiblePlanner()
        val request = "$flexibleGymRequest. I want dumbbell Bench press, deadlift, barbell squat."
        submit("interpret", revision(), "request" to request).andExpect(flash().attributeCount(0))
        val review = page()
        val brief = review.modelAndView!!.model["brief"] as TrainingBrief
        assertEquals("dumbbell bench press, barbell deadlift, barbell squat", brief.include)
        assertTrue(brief.include in review.response.contentAsString)
        val owner = UUID.randomUUID()
        val draft = planner.generate(owner, brief)
        assertEquals(3600, draft.days.first().items.single().plan.targetSeconds)
        val push = draft.days[1].items.map { it.name }
        assertTrue("Dumbbell Bench Press" in push && "Barbell Squat" in push, push.toString())
        val pull = draft.days[2].items.map { it.name }
        assertTrue("Barbell Deadlift" in pull, pull.toString())
        assertTrue(movementFamily(pull.first()) in setOf("pull-up", "pulldown", "row"), pull.toString())
        val revised = planner.generate(owner, brief, draft, onlyDay = 2)
        assertTrue(revised.days[2].items.any { it.name == "Barbell Deadlift" })
        val edited = planner.generate(owner, brief.copy(include = "barbell squat", exclude = "deadlift"))
        assertTrue(edited.days.flatMap { it.items }.none { "deadlift" in it.name.lowercase() })
    }

    @Test
    fun `flexible visits preserve a weekly treadmill day and the reviewed strength rotation`() {
        stubFlexiblePlanner()
        submit("interpret", revision(), "request" to flexibleGymRequest).andExpect(flash().attributeCount(0))
        val html = page().response.contentAsString
        assertTrue("Push + Legs" in html && "Pull + Legs" in html && "treadmill" in html)
        assertTrue("data-sessions" in html && "data-rotate" in html)
        val owner = UUID.randomUUID()
        val brief = planner.interpret(flexibleGymRequest)
        val draft = planner.generate(owner, brief)
        assertCombinedBalance(draft) { catalog.find(it)["primary_muscles"].toString() }
        val six = planner.generate(owner, brief.copy(count = 6))
        assertCombinedBalance(six) { catalog.find(it)["primary_muscles"].toString() }
        val revised = planner.generate(owner, six.brief, six, onlyDay = 1)
        assertEquals(six.days[2], revised.days[2])
        assertCombinedBalance(revised) { catalog.find(it)["primary_muscles"].toString() }
        val treadmill = draft.days.first().items.single()
        assertTrue(treadmill.name.contains("treadmill", true))
        assertEquals(3600, treadmill.plan.targetSeconds)
        draft.days.drop(1).forEach { day ->
            assertTrue(day.minutes in 60L..90L)
            assertTrue(day.items.size in 5..6)
            assertTrue(day.items.sumOf { it.plan.sets } in 16..20)
            assertEquals(day.items.size, day.items.distinctBy { movementFamily(it.name) }.size)
            assertTrue(day.items.none { it.plan.tracking.timed })
            val compound = day.items.map { catalog.find(it.id)["mechanic"] == "compound" }
            assertTrue(compound.first())
            assertEquals(compound.sortedDescending(), compound)
            day.items.forEachIndexed { index, item ->
                assertTrue(item.plan.minReps!! < item.plan.maxReps!!)
                val heavy = compound[index] && item.plan.tracking != Tracking.BODYWEIGHT
                assertTrue(item.plan.rest in if (heavy) 120..180 else 60..90)
            }
            val muscles = day.items.map { catalog.find(it.id)["primary_muscles"] }
            assertTrue(muscles.any { it in setOf("quadriceps", "hamstrings", "glutes", "calves") })
            assertTrue(muscles.any { it in setOf("chest", "shoulders", "lats", "middle back") })
        }
        val fields = mutableListOf("name" to "Rotation", "request" to flexibleGymRequest,
            "count" to "0", "minVisits" to "2", "maxVisits" to "3", "days" to "4",
            "kind0" to "cardio", "focus0" to "Cardio", "required0" to "treadmill", "minutes0" to "60")
        for ((i, label) in listOf("Push", "Pull", "Legs").withIndex()) {
            val n = i + 1
            fields += listOf("kind$n" to "strength", "focus$n" to label, "minutes$n" to "90", "minimum$n" to "60")
        }
        fields += "required1" to "dumbbell bench press"
        submit("generate", revision(), *fields.toTypedArray()).andExpect(flash().attributeCount(0))
        val preview = page().response.contentAsString
        assertTrue("Dumbbell Bench Press" in preview && "Legs" in preview)
        assertTrue("working sets" in preview && "10 min warm-up" in preview && "2 min between exercises" in preview)
        submit("day", revision(), "day" to "0").andExpect(flash().attributeCount(0))
        submit("save").andExpect(redirectedUrlPattern("/routines/*"))
        assertEquals(3600, jdbc.queryForObject("""SELECT i.target_seconds FROM routine_item i
            JOIN routine_day d ON i.day_id=d.id JOIN routine r ON r.id=d.routine_id
            JOIN app_user u ON r.owner_id=u.id WHERE u.username='exercise-search-test' AND d.name='Cardio'""", Int::class.java))
    }
}
