package com.pjarek.gym.integration

import java.sql.Timestamp
import java.time.LocalDate
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

class ProgressIntegrationTest : IntegrationTestSupport() {
    private val athlete = user("exercise-search-test")
    private val owner get() = jdbc.queryForObject("SELECT id FROM app_user WHERE username='exercise-search-test'", UUID::class.java)!!
    private fun page(path: String) = mockMvc.perform(get(path).with(athlete))
        .andExpect(status().isOk).andReturn().response.contentAsString

    private fun session(title: String, day: LocalDate = LocalDate.now()): UUID =
        jdbc.queryForObject("""INSERT INTO workout(owner_id,title,status,completed_at,active_since,elapsed_seconds)
            VALUES (?,?,'COMPLETED',?,NULL,2700) RETURNING id""", UUID::class.java, owner, title, Timestamp.valueOf(day.atStartOfDay()))!!

    private fun movement(workout: UUID, name: String): UUID =
        jdbc.queryForObject("""INSERT INTO workout_exercise(workout_id,exercise_id,position)
            SELECT ?,id,1 FROM exercise WHERE name=? RETURNING id""", UUID::class.java, workout, name)!!

    @Test
    fun `progress includes only owned completed sessions with no duplication from sets`() {
        assertTrue("No completed workouts" in page("/progress"))
        val id = session("My mixed session")
        val item = movement(id, "Pullups")
        jdbc.update("""INSERT INTO workout_set(workout_exercise_id,set_number,tracking,reps,weight,duration_seconds)
            VALUES (?,1,'ADDED',10,10,NULL),(?,2,'BODYWEIGHT',5,NULL,NULL),(?,3,'CARDIO',NULL,NULL,600)""", item, item, item)
        session("Earlier session", LocalDate.now().minusWeeks(9))
        jdbc.update("INSERT INTO workout(owner_id,title) VALUES (?,'Unfinished')", owner)
        jdbc.update("UPDATE app_user SET weight_unit='LB' WHERE id=?", owner)
        val report = page("/progress?metric=volume&weeks=4")
        assertTrue("220.5 lb" in report && "45m" in report && "10m" in report && "My mixed session" in report)
        assertFalse("Earlier session" in report || "Unfinished" in report)
        val home = page("/")
        assertTrue("1h 30m" in home && "href=\"/progress\"" in home)
        assertFalse("TOTAL VOLUME" in home || "volume-chart" in home)
        val other = mockMvc.perform(get("/progress").with(user("integration-admin"))).andReturn().response.contentAsString
        assertFalse("My mixed session" in other)
        mockMvc.perform(get("/progress?weeks=99").with(athlete)).andExpect(status().is3xxRedirection)
    }
}
