package com.pjarek.gym.integration

import com.pjarek.gym.service.PlanningModel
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
}
