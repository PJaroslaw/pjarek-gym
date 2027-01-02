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
    fun `overview opens on sessions and keeps the selected week across metric changes`() {
        val first = movement(session("Two intervals"), "Running, Treadmill")
        val second = movement(session("Mixed"), "Pullups")
        jdbc.update("""INSERT INTO workout_set(workout_exercise_id,set_number,tracking,reps,duration_seconds)
            VALUES (?,1,'CARDIO',NULL,900),(?,2,'CARDIO',NULL,300),
                   (?,1,'BODYWEIGHT',4,NULL),(?,2,'CARDIO',NULL,600)""", first, first, second, second)
        val html = page("/progress?weeks=4")
        assertTrue("Weekly sessions" in html && "2 sessions" in html && "height:50.0%" in html)
        assertTrue("weekly-axis" in html && "metric=sessions" in html && "metric=time&amp;week=3" in html)
        assertTrue("Weekly training time" in page("/progress?weeks=4&metric=time&week=3"))
        assertTrue("Weekly cardio time" in page("/progress?weeks=4&metric=cardio&week=3"))
        assertTrue("No completed workouts this week" in page("/progress?weeks=4&week=0"))
        mockMvc.perform(get("/progress?metric=unsupported").with(athlete)).andExpect(status().is3xxRedirection)
    }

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

    @Test
    fun `pull-up catalog entries share a timeline with separate modes and private records`() {
        val pull = jdbc.queryForObject("SELECT id FROM exercise WHERE name='Pullups'", Long::class.java)
        val path = "/progress/exercises?exerciseId=$pull&weeks=4"
        assertTrue("No sets in completed" in page(path))
        val workout = session("Pull day")
        val id = movement(workout, "Pullups")
        jdbc.update("""INSERT INTO workout_set(workout_exercise_id,set_number,tracking,reps,weight,assistance_kg)
            VALUES (?,1,'ASSISTED',8,NULL,12),(?,2,'BODYWEIGHT',5,NULL,NULL),(?,3,'ADDED',3,5,NULL)""", id,id,id)
        val band = movement(session("Earlier"), "Band Assisted Pull-Up")
        jdbc.update("INSERT INTO workout_set(workout_exercise_id,set_number,tracking,reps,band) VALUES (?,1,'BAND',7,'Green')", band)
        val recent = page("/progress/exercises")
        assertTrue("Pullups" in recent && "exercise-picker-search" in recent)
        val report = page(path)
        assertTrue("Green · Best set" in report && "5 reps" in report && "12 kg assistance" in report && "+5 kg" in report)
        assertTrue("/workouts/$workout" in report && "All-time best" in report)
        assertTrue("View my progress" in page("/exercise/$pull"))
        val other = mockMvc.perform(get(path).with(user("integration-admin"))).andExpect(status().isOk).andReturn().response.contentAsString
        assertFalse("Green · Best set" in other || "Pull day" in other || "All-time best" in other)
        mockMvc.perform(get("/progress/exercises?exerciseId=-1").with(athlete)).andExpect(status().isNotFound)
    }

    @Test
    fun `muscles count successful strength and timed work within the owned range`() {
        val path = "/progress/muscles?weeks=4"
        assertTrue("No strength or timed sets" in page(path))
        val item = movement(session("Mixed"), "Pullups")
        val hold = movement(session("Holds"), "Plank")
        val earlier = movement(session("Past", LocalDate.now().minusWeeks(5)), "Dumbbell Bench Press")
        jdbc.update("""INSERT INTO workout_set(workout_exercise_id,set_number,tracking,reps,duration_seconds)
            VALUES (?,1,'BODYWEIGHT',4,NULL),(?,2,'BODYWEIGHT',0,NULL),(?,3,'CARDIO',NULL,600),
                   (?,1,'TIMED',NULL,20),(?,1,'BODYWEIGHT',10,NULL)""",item,item,item,hold,earlier)
        val report = page(path)
        assertTrue("Pullups" in report && "Plank" in report && "Lats" in report && "Abdominals" in report)
        assertTrue("/progress/exercises?weeks=4" in report && "1 set" in report)
        assertFalse("Dumbbell Bench Press" in report || "2 sets" in report || "3 sets" in report)
        assertTrue("Dumbbell Bench Press" in page("/progress/muscles?weeks=8"))
        val other = mockMvc.perform(get(path).with(user("integration-admin"))).andExpect(status().isOk).andReturn().response.contentAsString
        assertFalse("Pullups" in other || "Plank" in other)
        mockMvc.perform(get("/progress/muscles?weeks=-1").with(athlete)).andExpect(status().is3xxRedirection)
    }
}
