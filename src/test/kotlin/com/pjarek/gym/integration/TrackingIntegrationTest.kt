package com.pjarek.gym.integration

import java.math.BigDecimal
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

class TrackingIntegrationTest : IntegrationTestSupport() {
    private val athlete = user("exercise-search-test")
    private val other = user("integration-admin")
    private val owner get() = jdbc.queryForObject("SELECT id FROM app_user WHERE username='exercise-search-test'", UUID::class.java)!!
    private fun exercise(name: String) = jdbc.queryForObject("SELECT id FROM exercise WHERE name=?", Long::class.java, name)!!.toString()

    private fun submit(url: String, vararg fields: Pair<String, String>): String {
        val request = post(url).with(athlete).with(csrf())
        fields.forEach { (name, value) -> request.param(name, value) }
        return mockMvc.perform(request).andExpect(status().is3xxRedirection).andReturn().response.redirectedUrl!!
    }

    private fun page(url: String) = mockMvc.perform(get(url).with(athlete))
        .andExpect(status().isOk).andReturn().response.contentAsString

    @Test
    fun `pullup sets switch modes and only added weight counts toward volume`() {
        val pullup = exercise("Pullups")
        val url = submit("/workouts/ad-hoc", "exerciseId" to pullup)
        val workout = url.substringBefore('?')
        val item = url.substringAfter("exercise=")
        fun log(mode: String, vararg values: Pair<String, String>) {
            submit("$workout/sets", "itemId" to item, "currentExerciseId" to pullup, "mode" to mode, "reps" to "8", *values)
        }
        log("ADDED", "weight" to "10")
        log("BODYWEIGHT")
        log("ASSISTED", "assistance" to "20")
        log("ASSISTED", "assistance" to "15")
        log("BAND", "band" to "Green")
        log("TIMED", "duration" to "30")
        submit("$workout/tracking", "itemId" to item, "currentExerciseId" to pullup, "tracking" to "TIMED")
        val itemId = UUID.fromString(item)
        assertEquals("BODYWEIGHT", jdbc.queryForObject("SELECT tracking FROM workout_exercise WHERE id=?", String::class.java, itemId))
        assertEquals(5, jdbc.queryForObject("SELECT count(*) FROM workout_set WHERE workout_exercise_id=?", Int::class.java, itemId))
        val last = jdbc.queryForObject("SELECT id FROM workout_set WHERE workout_exercise_id=? AND set_number=5", UUID::class.java, itemId)
        submit("$workout/sets/$last/edit", "mode" to "BAND", "band" to "Blue", "reps" to "6")
        assertTrue(page(url).contains("Band · Blue"))
        submit("$workout/finish")
        val summary = page(workout)
        assertTrue(summary.contains("80 kg volume"))
        assertTrue(summary.contains("15.00 KG assistance"))
        assertTrue(summary.contains("+10.00 KG"))
        assertTrue(summary.contains("Band · Blue"))
        assertFalse(summary.contains("Apply to this session"))
        val records = page("/history")
        assertTrue(records.contains("Least assistance · 8 reps"))
        assertTrue(records.contains("15.00 KG"))
        assertFalse(records.contains("20.00 KG"))
        assertTrue(records.contains("Most added weight"))
        assertTrue(records.contains("Bodyweight"))
        assertTrue(records.contains("Band · Blue"))
    }

    @Test
    fun `personal settings stay private and routine and session overrides are independent`() {
        val pullup = exercise("Pullups")
        assertTrue(page("/exercise/$pullup").contains("Library default · Bodyweight"))
        submit("/exercise/$pullup/tracking", "tracking" to "ASSISTED")
        assertTrue(page("/api/exercises/search?q=Pullups").contains("\"suggestion\":\"ASSISTED\""))
        val others = mockMvc.perform(get("/api/exercises/search?q=Pullups").with(other)).andReturn().response.contentAsString
        assertFalse(others.contains("\"suggestion\":\"ASSISTED\""))
        val quick = submit("/workouts/ad-hoc", "exerciseId" to pullup)
        assertTrue(page(quick).contains("data-measurements=\"ASSISTED\""))
        val routine = submit("/routines", "name" to "Strength")
        submit("$routine/days", "name" to "Monday")
        val day = jdbc.queryForObject("SELECT id FROM routine_day WHERE routine_id=?", UUID::class.java, UUID.fromString(routine.substringAfterLast('/')))!!
        submit("$routine/items", "dayId" to day.toString(), "exerciseId" to pullup, "tracking" to "ADDED")
        assertTrue(page(routine).contains("Use suggested tracking"))
        val workout = submit("$routine/days/$day/start")
        val item = jdbc.queryForObject("SELECT id FROM workout_exercise WHERE workout_id=?", UUID::class.java, UUID.fromString(workout.substringAfterLast('/')))!!
        assertTrue(page(workout).contains("data-measurements=\"ADDED\""))
        mockMvc.perform(post("$workout/tracking").param("itemId", item.toString())
            .param("currentExerciseId", pullup).param("tracking", "BAND")
            .with(other).with(csrf())).andExpect(status().isForbidden)
        submit("$workout/tracking", "itemId" to item.toString(), "currentExerciseId" to pullup, "tracking" to "BODYWEIGHT")
        assertTrue(page(workout).contains("data-measurements=\"BODYWEIGHT\""))
        assertEquals("ADDED", jdbc.queryForObject("SELECT tracking FROM routine_item WHERE day_id=?", String::class.java, day))
        assertEquals("ASSISTED", jdbc.queryForObject("SELECT tracking FROM exercise_preference WHERE owner_id=?", String::class.java, owner))
        submit("/exercise/$pullup/tracking", "tracking" to "")
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM exercise_preference WHERE owner_id=?", Int::class.java, owner))
    }

    @Test
    fun `timed and cardio plans copy duration into active and past sessions`() {
        val routine = submit("/routines", "name" to "Conditioning")
        submit("$routine/days", "name" to "Endurance")
        val day = jdbc.queryForObject("SELECT id FROM routine_day WHERE routine_id=?", UUID::class.java, UUID.fromString(routine.substringAfterLast('/')))!!
        submit("$routine/items", "dayId" to day.toString(), "exerciseId" to exercise("Plank"), "target" to "0:45", "sets" to "2")
        submit("$routine/items", "dayId" to day.toString(), "exerciseId" to exercise("Running, Treadmill"), "target" to "25:00")
        val form = page("/workouts/past?dayId=$day")
        assertTrue(form.contains("value=\"0:45\""))
        assertTrue(form.contains("value=\"25:00\""))
        assertFalse(form.contains("exercises[1].sets[1]"))
        val workout = submit("$routine/days/$day/start")
        val workoutId = UUID.fromString(workout.substringAfterLast('/'))
        val ids = jdbc.queryForList("SELECT id FROM workout_exercise WHERE workout_id=? ORDER BY position", UUID::class.java, workoutId)
        assertTrue(page(workout).contains("Start countdown"))
        submit("$workout/sets", "itemId" to ids[0].toString(), "currentExerciseId" to exercise("Plank"), "duration" to "50")
        val run = submit("$workout/sets", "itemId" to ids[1].toString(), "currentExerciseId" to exercise("Running, Treadmill"),
            "duration" to "25:00", "distance" to "4.5")
        assertFalse(run.contains("restSeconds"))
        assertTrue(page(run).contains("5:33 /km"))
        submit("$workout/finish")
        assertTrue(page(workout).contains("0:50"))
        assertTrue(page("/history").contains("Farthest 4.5 km · Fastest 5:33 /km"))
        assertTrue(page("/history").contains("Longest hold"))
        mockMvc.perform(get("/admin/users/$owner/inspect/workouts/$workoutId").with(user("integration-admin").roles("ADMIN")))
            .andExpect(content().string(containsString("5:33 /km")))
    }

    @Test
    fun `cardio settings survive logging and editing without treating a speed estimate as measured`() {
        val run = exercise("Running, Treadmill")
        val url = submit("/workouts/ad-hoc", "exerciseId" to run)
        val workout = url.substringBefore('?')
        val item = url.substringAfter("exercise=")
        val data = """{"profile":"treadmill","values":{"speed":8,"grade":4,"avgHr":135}}"""
        submit("$workout/sets", "itemId" to item, "currentExerciseId" to run, "duration" to "30:00", "cardio" to data)
        val active = page(url)
        assertTrue(active.contains("Est. 4 km"))
        assertTrue(active.contains("135 bpm avg"))
        val set = jdbc.queryForObject("SELECT id FROM workout_set WHERE workout_exercise_id=?", UUID::class.java, UUID.fromString(item))
        submit("$workout/sets/$set/edit", "duration" to "30:00", "distance" to "3.9", "cardio" to data)
        submit("$workout/finish")
        val summary = page(workout)
        assertTrue(summary.contains("3.9 km"))
        assertTrue(summary.contains("Est. 156 m gain"))
        assertFalse(summary.contains("Est. 3.9 km"))
    }

    @Test
    fun `past sessions save different measurements together and roll back on invalid data`() {
        jdbc.update("UPDATE app_user SET weight_unit='LB' WHERE id=?", owner)
        fun request(distance: String) = post("/workouts/past").with(athlete).with(csrf())
            .param("title", "Mixed").param("durationMinutes", "35").param("completedAt", "2025-01-01T15:00")
            .param("exercises[0].exerciseId", exercise("Pullups")).param("exercises[0].tracking", "BODYWEIGHT")
            .param("exercises[0].sets[0].mode", "ASSISTED").param("exercises[0].sets[0].assistance", "100")
            .param("exercises[0].sets[0].reps", "5").param("exercises[0].sets[1].mode", "BODYWEIGHT")
            .param("exercises[0].sets[1].reps", "3")
            .param("exercises[1].exerciseId", exercise("Plank")).param("exercises[1].sets[0].duration", "1:00")
            .param("exercises[2].exerciseId", exercise("Running, Treadmill"))
            .param("exercises[2].sets[0].cardio", """{"profile":"treadmill","values":{"calories":315}}""")
            .param("exercises[2].sets[0].duration", "30:00").param("exercises[2].sets[0].distance", distance)
        mockMvc.perform(request("-1")).andExpect(content().string(containsString("role=\"alert\"")))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM workout WHERE owner_id=?", Int::class.java, owner))
        mockMvc.perform(request("5")).andExpect(redirectedUrl("/history?day=2025-01-01"))
        val id = jdbc.queryForObject("SELECT id FROM workout WHERE owner_id=?", UUID::class.java, owner)!!
        val saved = page("/workouts/$id")
        assertTrue(page("/history?day=2025-01-01").contains("3 sets · 1 activity · 35m"))
        assertTrue(saved.contains("100.00 LB assistance"))
        assertTrue(saved.contains("5 km · 6:00 /km"))
        assertTrue(saved.contains("315 kcal"))
        assertFalse(saved.contains("kg volume"))
        assertEquals(BigDecimal("45.36"), jdbc.queryForObject("""SELECT max(assistance_kg) FROM workout_set s JOIN
            workout_exercise we ON we.id=s.workout_exercise_id WHERE we.workout_id=?""", BigDecimal::class.java, id))
    }
}
