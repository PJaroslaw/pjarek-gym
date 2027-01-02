package com.pjarek.gym.integration

import com.pjarek.gym.model.RecordedSet
import com.pjarek.gym.model.Tracking
import com.pjarek.gym.model.TrainingBrief
import com.pjarek.gym.repository.ExerciseRepository
import com.pjarek.gym.repository.WorkoutRepository
import com.pjarek.gym.service.ImportReview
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
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.apache.pdfbox.util.Matrix
import org.hamcrest.Matchers.containsString
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.anyMap
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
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
        verify(model, never()).warmUp()
    }

    @Test
    fun `only the signed in empty builder starts preloading`() {
        `when`(model.enabled).thenReturn(true)
        mockMvc.perform(get(url)).andExpect(status().is3xxRedirection)
        mockMvc.perform(get("/routines").with(athlete)).andExpect(status().isOk)
        verify(model, never()).warmUp()
        val version = revision()
        verify(model).warmUp()
        verify(model, never()).ask(anyString(), anyMap())
        `when`(model.ask(anyString(), anyMap())).thenReturn(
            mapper.readTree("""{"name":"Home","days":1,"minutes":20,"count":1}"""))
        submit("interpret", version, "request" to "Train core").andExpect(flash().attributeCount(0))
        assertTrue(page().response.contentAsString.contains("Review preferences"))
        verify(model).warmUp()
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
        assertTrue("aria-label=\"View details for Plank\"" in preview && "data-preview-id=\"$id\"" in preview)
        assertTrue("aria-label=\"Lock Plank\"" in preview)
        assertTrue("aria-label=\"Edit or replace Plank\"" in preview)
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM routine WHERE owner_id=?", Int::class.java, owner))
        val location = arrayOf("day" to "0", "position" to "0")
        submit("edit", revision(), *location, "exerciseId" to id.toString(), "tracking" to "TIMED", "target" to "1:30")
            .andExpect(flash().attributeCount(0))
        submit("lock", revision(), *location)
        submit("day", revision(), "day" to "0").andExpect(flash().attributeCount(0))
        val locked = page().response.contentAsString
        assertTrue("Locked" in locked && "aria-label=\"Unlock Plank\"" in locked)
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

    private fun tablePdf(): ByteArray {
        val bytes = ByteArrayOutputStream()
        PDDocument().use { document ->
            val page = PDPage()
            document.addPage(page)
            PDPageContentStream(document, page).use { stream ->
                stream.beginText()
                stream.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA), 10f)
                fun line(y: Float, vararg cells: String) {
                    cells.forEachIndexed { index, cell ->
                        stream.setTextMatrix(Matrix.getTranslateInstance(30f + index * 150f, y))
                        stream.showText(cell)
                    }
                }
                line(700f, "Day 1 - Upper")
                line(680f, "Exercise", "Options", "Sets x Rep Range", "RIR")
                line(660f, "Standing Barbell Press", "Dumbbell", "3 x 7-9", "2")
                line(640f, "Cable Flyes", "Machine", "2 x 14-16", "2")
                line(620f, "Pull-ups", "Chin-ups", "2 x 5-8", "1")
                stream.endText()
            }
            document.save(bytes)
        }
        return bytes.toByteArray()
    }

    @Test
    fun `a failed PDF import opens the file panel with one alert and a retry clears it`() {
        `when`(model.enabled).thenReturn(true)
        val version = revision()
        fun upload(bytes: ByteArray) = mockMvc.perform(multipart(url)
            .file(MockMultipartFile("source", "routine.pdf", "application/pdf", bytes))
            .session(session).with(athlete).with(csrf()).param("revision", version).param("action", "import"))

        upload("%PDF-invalid".toByteArray()).andExpect(redirectedUrl(url))
        val html = page().response.contentAsString
        assertEquals(1, Regex("role=\"alert\"").findAll(html).count())
        val panel = html.substringAfter("<details").substringBefore("</details>")
        assertTrue("open" in panel.substringBefore(">"))
        assertTrue("Could not import routine" in panel && "Could not read this file" in panel)
        assertTrue("class=\"app-error\"" in panel.substringBefore("type=\"file\""))
        upload(tablePdf()).andExpect(redirectedUrl(url))
        val review = page().response.contentAsString
        assertTrue("Check exercise matches" in review)
        assertFalse("role=\"alert\"" in review)
    }

    @Test
    fun `PDF review keeps all targets and requires confirmation before preview or save`() {
        `when`(model.enabled).thenReturn(true)
        mockMvc.perform(multipart(url).file(MockMultipartFile("source", "table.pdf", "application/pdf", tablePdf()))
            .session(session).with(athlete).with(csrf()).param("revision", revision()).param("action", "import"))
            .andExpect(flash().attributeCount(0))
        verify(model, never()).ask(anyString(), anyMap())
        val result = page()
        val review = result.modelAndView!!.model["pendingImport"] as ImportReview
        val html = result.response.contentAsString
        assertPostFormsHaveOneCsrfToken(html)
        assertTrue("Check exercise matches" in html && "Cable Flyes" in html && "Save routine" !in html)
        assertEquals(listOf("Standing Military Press", "Cable Crossover"), review.choices.map { it.suggestion })
        assertEquals(setOf("Pull-ups"), review.exact.keys)
        val version = revision()
        review.choices.forEach { choice ->
            assertTrue("aria-label=\"View details for ${choice.suggestion}\"" in html)
            assertTrue("data-preview-id=\"${choice.id}\"" in html)
        }
        mockMvc.perform(get("/exercise/${review.choices.last().id}/preview").session(session).with(athlete))
            .andExpect(status().isOk)
            .andExpect(content().string(containsString("Cable Crossover")))
        assertEquals(version, revision())
        submit("save").andExpect(flash().attributeExists("errorMessage"))
        submit("match", version, "exerciseId" to "1").andExpect(flash().attributeExists("errorMessage"))
        val press = review.choices.first().id.toString()
        submit("match", version, "exerciseId" to press, "exerciseId" to "-1")
            .andExpect(flash().attributeExists("errorMessage"))
        assertEquals(version, revision())
        val fly = jdbc.queryForObject("SELECT id FROM exercise WHERE name='Flat Bench Cable Flyes'", Long::class.java)!!
        submit("match", version, "exerciseId" to press, "exerciseId" to fly.toString()).andExpect(flash().attributeCount(0))
        val preview = page().response.contentAsString
        verify(model).warmUp()
        val rows = preview.split("class=\"routine-item-row\"").drop(1)
        assertEquals(3, rows.size)
        rows.forEach { row ->
            val header = row.substringBefore("</div>")
            assertTrue("value=\"lock\"" in header && "<details" !in header)
            assertTrue("<details class=\"routine-item-edit\"" in row.substringAfter("</div>"))
        }
        assertTrue("Flat Bench Cable Flyes" in preview && "Pullups" in preview && "Save routine" in preview)
        submit("match", version).andExpect(flash().attributeExists("errorMessage"))
        submit("save").andExpect(redirectedUrlPattern("/routines/*"))
        assertEquals(1, jdbc.queryForObject("""SELECT count(*) FROM routine_item i JOIN routine_day d ON i.day_id=d.id
            JOIN routine r ON d.routine_id=r.id JOIN app_user u ON r.owner_id=u.id
            WHERE u.username='exercise-search-test' AND i.exercise_id=? AND i.planned_sets=2
            AND i.min_reps=14 AND i.max_reps=16 AND i.rest_seconds=60""", Int::class.java, fly))
    }

    @Test
    fun `an unknown exercise can be matched once for several days without another transcription`() {
        `when`(model.enabled).thenReturn(true)
        `when`(model.supportsImages).thenReturn(true)
        val item = """{"exercise":"Unknown hold","sets":2,"rest":45,"seconds":50}"""
        `when`(model.readImage(anyString(), anyMap(), any(ByteArray::class.java) ?: byteArrayOf())).thenReturn(
            mapper.readTree("""{"name":"Core","days":[{"name":"A","items":[$item]},{"name":"B","items":[$item]}]}""")
        )
        val bytes = ByteArrayOutputStream()
        ImageIO.write(BufferedImage(12, 16, BufferedImage.TYPE_INT_RGB), "png", bytes)
        mockMvc.perform(multipart(url).file(MockMultipartFile("source", "plan.png", "image/png", bytes.toByteArray()))
            .session(session).with(athlete).with(csrf()).param("revision", revision()).param("action", "import"))
            .andExpect(flash().attributeCount(0))
        val reviewPage = page()
        val review = reviewPage.modelAndView!!.model["pendingImport"] as ImportReview
        assertNull(review.choices.single().id)
        assertFalse("data-preview-id" in reviewPage.response.contentAsString)
        val id = jdbc.queryForObject("SELECT id FROM exercise WHERE name='Plank'", Long::class.java)!!
        submit("match", revision(), "exerciseId" to id.toString()).andExpect(flash().attributeCount(0))
        val html = page().response.contentAsString
        assertEquals(2, Regex(">Plank</button>").findAll(html).count())
        verify(model).readImage(anyString(), anyMap(), any(ByteArray::class.java) ?: byteArrayOf())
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
        val failed = page()
        assertEquals(before, failed.modelAndView!!.model["revision"].toString())
        assertTrue("Could not import routine" in failed.response.contentAsString)
        assertTrue("Plank" in failed.response.contentAsString)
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
    fun `reviewed splits balance leg biased suggestions and respect locks on regeneration`() {
        stubFlexiblePlanner()
        val owner = UUID.randomUUID()
        fun muscles(id: Long) = catalog.find(id)["primary_muscles"].toString()
        for (scenario in SplitCase.entries) {
            val review = planner.interpret(scenario.request)
            val brief = when (scenario) {
                SplitCase.SharedCore -> review.copy(include = "dumbbell bench press, barbell squat")
                SplitCase.UpperLower -> review.copy(unique = true, sessions = review.sessions.mapIndexed { index, session ->
                    if (index == 3) session.copy(required = "barbell squat") else session
                })
                else -> review
            }
            val draft = planner.generate(owner, brief)
            scenario.checkDraft(draft, ::muscles)
            if (scenario == SplitCase.UpperLower) {
                assertEquals("Barbell Squat", draft.days.last().items.first().name)
                assertEquals(24, draft.days.flatMap { it.items }.distinctBy { it.id }.size)
            }
            if (scenario != SplitCase.SharedCore) continue
            val (upper, lower) = draft.days
            assertTrue(upper.items.any { it.name == "Dumbbell Bench Press" })
            assertTrue(lower.items.any { it.name == "Barbell Squat" })
            val slot = upper.items.indexOfFirst { muscles(it.id) == "abdominals" }
            val lock = upper.items[slot].copy(locked = true)
            val locked = upper.copy(items = upper.items.toMutableList().apply { this[slot] = lock })
            val revised = planner.generate(owner, brief, draft.copy(days = listOf(locked, lower)), onlyDay = 0)
            assertEquals(lower, revised.days[1])
            assertEquals(lock, revised.days[0].items[slot])
            scenario.checkDraft(revised, ::muscles)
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
