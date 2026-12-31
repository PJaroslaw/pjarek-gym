package com.pjarek.gym.integration

import com.pjarek.gym.model.RecordedSet
import com.pjarek.gym.model.Tracking
import com.pjarek.gym.repository.ExerciseRepository
import com.pjarek.gym.repository.WorkoutRepository
import com.pjarek.gym.service.PlanningModel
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
    fun `review edit lock regenerate and save one owned routine only once`() {
        val id = jdbc.queryForObject("SELECT id FROM exercise WHERE name='Plank'", Long::class.java)!!
        val owner = jdbc.queryForObject("SELECT id FROM app_user WHERE username='exercise-search-test'", UUID::class.java)!!
        `when`(model.enabled).thenReturn(true)
        val outline = mapper.readTree("""{"days":[{"name":"Core","terms":["plank"]}]}""")
        `when`(model.ask(anyString(), anyMap())).thenReturn(
            mapper.readTree("""{"name":"Home","days":1,"minutes":20,"count":1,"unique":false}"""),
            outline, mapper.readTree("""{"items":[{"id":$id,"sets":2,"rest":15,"seconds":30}]}"""), outline
        )
        mockMvc.perform(get("/routines").with(athlete)).andExpect(content().string(containsString("Create with AI")))
        assertPostFormsHaveOneCsrfToken(page().response.contentAsString)
        submit("interpret", revision(), "request" to "Train core")
        assertTrue(page().response.contentAsString.contains("Review preferences"))
        submit("generate", revision(), "request" to "Train core", "name" to "Home", "days" to "1", "minutes" to "20", "count" to "1")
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
}
