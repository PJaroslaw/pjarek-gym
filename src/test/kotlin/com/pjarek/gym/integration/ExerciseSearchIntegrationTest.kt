package com.pjarek.gym.integration

import java.util.UUID
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.hasItem
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

class ExerciseSearchIntegrationTest : IntegrationTestSupport() {
    @Test
    fun `search finds an exercise outside the first 300 alphabetic entries`() {
        mockMvc.perform(get("/api/exercises/search")
            .param("q", "Incline Dumbbell Press")
            .with(user("exercise-search-test")))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$[*].name", hasItem("Incline Dumbbell Press")))
    }

    @Test
    fun `search requires at least two characters`() {
        mockMvc.perform(get("/api/exercises/search")
            .param("q", "I")
            .with(user("exercise-search-test")))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$").isEmpty)
    }

    @Test
    fun `exercise preview shares library instructions without actions`() {
        val id = jdbc.queryForObject("SELECT id FROM exercise WHERE name='Cable Crossover'", Long::class.java)!!
        val athlete = user("exercise-search-test")
        mockMvc.perform(get("/exercise/$id/preview").with(athlete))
            .andExpect(status().isOk)
            .andExpect(content().string(containsString("Cable Crossover")))
            .andExpect(content().string(containsString("/exercise-images/")))
            .andExpect(content().string(containsString("chest")))
            .andExpect(content().string(containsString("How to do it")))
            .andExpect(content().string(not(containsString("<form"))))
        mockMvc.perform(get("/exercise/$id").with(athlete))
            .andExpect(status().isOk)
            .andExpect(content().string(containsString("Save preference")))
            .andExpect(content().string(containsString("Start quick workout")))
    }

    @Test
    fun `library results details and previews label the same muscle groups`() {
        val id = jdbc.queryForObject("SELECT id FROM exercise WHERE name='Dumbbell Bench Press'", Long::class.java)!!
        val requests = listOf(
            get("/exercises").param("q", "Dumbbell Bench Press").header("HX-Request", "true"),
            get("/exercise/$id"), get("/exercise/$id/preview")
        )
        for (request in requests) {
            val html = mockMvc.perform(request.with(user("exercise-search-test")))
                .andExpect(status().isOk).andReturn().response.contentAsString
                .substringAfter(">Dumbbell Bench Press</").substringBefore("</a>")
            val groups = html.substringAfter("Primary muscles").split("Secondary muscles")
            assertEquals(2, groups.size)
            val chips = Regex("""class="muscle-chip">([^<]+)</span>""")
            assertEquals(listOf("chest"), chips.findAll(groups.first()).map { it.groupValues[1] }.toList())
            assertEquals(listOf("shoulders", "triceps"), chips.findAll(groups.last()).map { it.groupValues[1] }.toList())
        }
    }

    @Test
    fun `empty muscle groups do not leave headings or blank chips`() {
        val id = jdbc.queryForObject("SELECT id FROM exercise WHERE name='Plank'", Long::class.java)!!
        mockMvc.perform(get("/exercise/$id/preview").with(user("exercise-search-test")))
            .andExpect(status().isOk)
            .andExpect(content().string(containsString("Primary muscles")))
            .andExpect(content().string(containsString("abdominals")))
            .andExpect(content().string(not(containsString("Secondary muscles"))))
    }

    @Test
    fun `exercise preview requires authentication and handles missing exercises`() {
        mockMvc.perform(get("/exercise/1/preview")).andExpect(status().is3xxRedirection)
        mockMvc.perform(get("/exercise/9223372036854775807/preview").with(user("exercise-search-test")))
            .andExpect(status().isNotFound)
    }

    @Test
    fun `missing exercise detail returns not found`() {
        mockMvc.perform(get("/exercise/9223372036854775807")
            .with(user("exercise-search-test")))
            .andExpect(status().isNotFound)
            .andExpect(content().string(containsString("role=\"alert\"")))
            .andExpect(content().string(containsString("Page not found")))
    }

    @Test
    fun `exercise picker matches words in any order and tolerates misspellings`() {
        mockMvc.perform(get("/api/exercises/search")
            .param("q", "bench press dumbbel")
            .with(user("exercise-search-test")))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$[*].name", hasItem("Dumbbell Bench Press")))
    }

    @Test
    fun `exercise library fuzzy search matches misspelled muscles and equipment`() {
        val fixtureName = "Fuzzy Metadata Fixture"
        val sourceId = "fuzzy-search-${UUID.randomUUID()}"
        jdbc.update(
            "INSERT INTO exercise(source_id,name,equipment,primary_muscles) VALUES (?,?,?,?)",
            sourceId,
            fixtureName,
            "dumbbell",
            "hamstrings"
        )

        try {
            mockMvc.perform(get("/exercises")
                .param("q", "hamstrng dumbel")
                .with(user("exercise-search-test")))
                .andExpect(status().isOk)
                .andExpect(content().string(containsString(fixtureName)))
        } finally {
            jdbc.update("DELETE FROM exercise WHERE source_id=?", sourceId)
        }
    }

    @Test
    fun `both exercise search routes reject queries longer than 100 characters`() {
        val longQuery = "x".repeat(101)

        mockMvc.perform(get("/api/exercises/search")
            .param("q", longQuery)
            .with(user("exercise-search-test")))
            .andExpect(status().isBadRequest)

        mockMvc.perform(get("/exercises")
            .param("q", longQuery)
            .with(user("exercise-search-test")))
            .andExpect(status().is3xxRedirection)
            .andExpect(redirectedUrl("/"))
    }
}
