package com.pjarek.gym.integration

import java.math.BigDecimal
import java.sql.Timestamp
import java.time.LocalDate
import java.util.UUID
import org.hamcrest.Matchers.containsString
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

class PastWorkoutIntegrationTest : IntegrationTestSupport() {
    private val athlete = user("exercise-search-test")
    private val exerciseId get() = jdbc.queryForObject("SELECT id FROM exercise WHERE name='Incline Dumbbell Press'", Long::class.java)!!
    private val owner get() = jdbc.queryForObject("SELECT id FROM app_user WHERE username='exercise-search-test'", UUID::class.java)!!

    private fun routineDay(): UUID {
        val routine = jdbc.queryForObject("INSERT INTO routine(owner_id,name) VALUES (?,'Strength') RETURNING id", UUID::class.java, owner)!!
        val day = jdbc.queryForObject("INSERT INTO routine_day(routine_id,name,position) VALUES (?,'Push day',1) RETURNING id", UUID::class.java, routine)!!
        jdbc.update("INSERT INTO routine_item(day_id,exercise_id,position,planned_sets,min_reps,max_reps,rest_seconds) VALUES (?,?,1,3,5,9,60)", day, exerciseId)
        jdbc.update("INSERT INTO routine_item(day_id,exercise_id,position,planned_sets) SELECT ?,id,2,2 FROM exercise WHERE id<>? LIMIT 1", day, exerciseId)
        return day
    }

    private fun workout() = post("/workouts/past").with(athlete).with(csrf())
        .param("title", "Push day").param("durationMinutes", "45").param("completedAt", "2025-04-14T00:15")
        .param("exercises[0].exerciseId", exerciseId.toString())
        .param("exercises[0].sets[0].reps", "8").param("exercises[0].sets[0].weight", "100")

    @Test
    fun `routine day loads all sets and saves only the exercises performed with a snapshot of the plan`() {
        val day = routineDay()
        val item = jdbc.queryForObject("SELECT id FROM routine_item WHERE day_id=? AND position=1", UUID::class.java, day)!!
        mockMvc.perform(get("/history?day=2025-04-14").with(athlete)).andExpect(status().isOk)
            .andExpect(content().string(containsString(day.toString())))
        val form = mockMvc.perform(get("/workouts/past?day=2025-04-14&dayId=$day").with(athlete))
            .andExpect(status().isOk).andReturn().response.contentAsString
        assertPostFormsHaveOneCsrfToken(form)
        assertTrue(form.contains("2025-04-14T"))
        assertTrue(form.contains("Push day"))
        assertTrue(form.contains("View details for Incline Dumbbell Press"))
        assertTrue(form.contains("data-preview-id=\"$exerciseId\""))
        val template = form.substringAfter("<template data-new-exercise", "").substringBefore("</template>")
        assertTrue("data-exercise-picker" in template && "exercise-details-link" in template)
        assertTrue("exercises[0].name" in template && "exercises[0].exerciseId" in template)
        assertTrue(form.contains("exercises[0].sets[2].reps"))
        assertTrue(form.contains("exercises[1].sets[1].weight"))
        assertTrue(form.contains("value=\"9\""))

        mockMvc.perform(workout().param("dayId", day.toString()).param("exercises[0].routineItemId", item.toString())
            .param("exercises[0].sets[1].reps", "7").param("exercises[0].sets[1].weight", "95"))
            .andExpect(redirectedUrl("/history?day=2025-04-14"))
        val id = jdbc.queryForObject("SELECT id FROM workout WHERE routine_day_id=?", UUID::class.java, day)!!
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM routine_item WHERE day_id=?", Int::class.java, day))
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM workout_exercise WHERE workout_id=?", Int::class.java, id))
        jdbc.update("UPDATE routine_item SET max_reps=15 WHERE day_id=?", day)
        val summary = mockMvc.perform(get("/workouts/$id").with(athlete)).andExpect(status().isOk).andReturn().response.contentAsString
        assertTrue(summary.contains("Plan: 3 sets · 5–9 reps"))
        assertTrue(summary.contains("95.00 KG"))
        assertFalse(summary.contains("Log set"))
        mockMvc.perform(get("/history?day=2025-04-14").with(athlete))
            .andExpect(content().string(containsString("2 sets · 45m")))
    }

    @Test
    fun `backdated ad hoc workout preserves the live session and records times and weights in canonical units`() {
        jdbc.update("UPDATE app_user SET weight_unit='LB' WHERE id=?", owner)
        val live = jdbc.queryForObject("INSERT INTO workout(owner_id,title) VALUES (?,'Live') RETURNING id", UUID::class.java, owner)!!
        mockMvc.perform(get("/workouts/past?day=2025-04-14").with(athlete))
            .andExpect(content().string(containsString("step=\"0.25\"")))
        mockMvc.perform(workout()).andExpect(redirectedUrl("/history?day=2025-04-14"))
        val row = jdbc.queryForMap("""SELECT w.started_at,w.completed_at,w.active_since,w.elapsed_seconds,s.weight,s.completed_at AS set_time
            FROM workout w JOIN workout_exercise we ON we.workout_id=w.id JOIN workout_set s ON s.workout_exercise_id=we.id
            WHERE w.owner_id=? AND w.status='COMPLETED' AND w.routine_day_id IS NULL""", owner)
        assertEquals(Timestamp.valueOf("2025-04-13 23:30:00"), row["started_at"])
        assertEquals(Timestamp.valueOf("2025-04-14 00:15:00"), row["completed_at"])
        assertEquals(row["completed_at"], row["set_time"])
        assertEquals(2700, row["elapsed_seconds"])
        assertEquals(null, row["active_since"])
        assertEquals(BigDecimal("45.36"), row["weight"])
        assertEquals("IN_PROGRESS", jdbc.queryForObject("SELECT status FROM workout WHERE id=?", String::class.java, live))
        mockMvc.perform(get("/?day=2025-04-14").with(athlete)).andExpect(content().string(containsString("Push day")))
    }

    @Test
    fun `validation messages stay inside each set so the only set cannot gain a sibling`() {
        val form = mockMvc.perform(get("/workouts/past?day=2025-04-14").with(athlete))
            .andExpect(status().isOk).andReturn().response.contentAsString
        val initial = form.substringBefore("<template")
        val template = form.substringAfter("<template data-new-exercise").substringBefore("</template>")
        for (exercise in listOf(initial, template)) {
            val row = exercise.substringAfter("class=\"past-set\"", "").substringBefore(">")
            assertTrue("data-validation-group" in row)
            assertTrue("data-remove-set" in exercise)
        }
    }

    @Test
    fun `past workout validation keeps the selected exercise available for preview`() {
        val form = mockMvc.perform(workout().param("exercises[0].name", "Incline Dumbbell Press")
            .with { it.setParameter("durationMinutes", "0"); it })
            .andExpect(status().isOk).andReturn().response.contentAsString
        val picker = form.substringBefore("<template")
        assertTrue("data-preview-id=\"$exerciseId\"" in picker)
        assertTrue("View details for Incline Dumbbell Press" in picker)
        assertTrue("name=\"exercises[0].exerciseId\"" in picker)
    }

    @Test
    fun `invalid times sets and missing exercises leave no partial workout`() {
        val future = LocalDate.now().plusDays(1)
        val invalid = listOf(
            "completedAt" to "${future}T12:00", "durationMinutes" to "0", "title" to " ",
            "exercises[0].sets[0].weight" to "-1", "exercises[0].sets[0].reps" to "1001",
            "exercises[0].exerciseId" to "-1", "completedAt" to "invalid"
        )
        for ((field, value) in invalid) {
            mockMvc.perform(workout().with { it.setParameter(field, value); it })
                .andExpect(status().isOk).andExpect(content().string(containsString("role=\"alert\"")))
        }
        mockMvc.perform(workout().param("exercises[1].exerciseId", "-1"))
            .andExpect(content().string(containsString("role=\"alert\"")))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM workout WHERE owner_id=?", Int::class.java, owner))
    }

    @Test
    fun `routine days and items must belong to the selected owner and day`() {
        val day = routineDay()
        val other = user("integration-admin")
        mockMvc.perform(get("/workouts/past?dayId=$day").with(other)).andExpect(status().isForbidden)
        mockMvc.perform(workout().param("dayId", day.toString()).with(other)).andExpect(status().isForbidden)
        val foreignItem = jdbc.queryForObject("SELECT id FROM routine_item WHERE day_id=? AND position=1", UUID::class.java, routineDay())!!
        mockMvc.perform(workout().param("dayId", day.toString()).param("exercises[0].routineItemId", foreignItem.toString()))
            .andExpect(content().string(containsString("role=\"alert\"")))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM workout WHERE routine_day_id=?", Int::class.java, day))
    }
}
