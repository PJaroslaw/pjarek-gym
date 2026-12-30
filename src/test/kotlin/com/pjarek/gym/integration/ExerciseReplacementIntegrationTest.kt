package com.pjarek.gym.integration

import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

class ExerciseReplacementIntegrationTest : IntegrationTestSupport() {
    private val athlete = user("exercise-search-test")

    private fun exercise(name: String) =
        jdbc.queryForObject("SELECT id FROM exercise WHERE name=?", Long::class.java, name)!!

    private fun submit(url: String, vararg fields: Pair<String, Any>): String {
        val request = post(url).with(athlete).with(csrf())
        fields.forEach { (key, value) -> request.param(key, value.toString()) }
        return mockMvc.perform(request).andExpect(status().is3xxRedirection).andReturn().response.redirectedUrl!!
    }

    private fun page(url: String) = mockMvc.perform(get(url).with(athlete))
        .andExpect(status().isOk).andReturn().response.contentAsString

    private fun item(id: UUID) = jdbc.queryForMap("SELECT * FROM workout_exercise WHERE id=?", id)

    private fun replace(workout: String, id: UUID, from: Long, to: Long) =
        submit("$workout/exercises/$id/replace", "currentExerciseId" to from, "exerciseId" to to)

    @Test
    fun `routine replacement preserves position and compatible targets with the new instructions and preference`() {
        val press = exercise("Dumbbell Bench Press")
        val pullups = exercise("Pullups")
        submit("/exercise/$pullups/tracking", "tracking" to "ASSISTED")
        val routine = submit("/routines", "name" to "Strength")
        submit("$routine/days", "name" to "Upper")
        val day = jdbc.queryForObject("SELECT id FROM routine_day WHERE routine_id=?", UUID::class.java,
            UUID.fromString(routine.substringAfterLast('/')))!!
        submit("$routine/items", "dayId" to day, "exerciseId" to exercise("Plank"), "target" to "45")
        submit("$routine/items", "dayId" to day, "exerciseId" to press, "sets" to 4,
            "minReps" to 5, "maxReps" to 8, "rest" to 65)
        val workout = submit("$routine/days/$day/start")
        val workoutId = UUID.fromString(workout.substringAfterLast('/'))
        val id = jdbc.queryForObject("SELECT id FROM workout_exercise WHERE workout_id=? AND position=2",
            UUID::class.java, workoutId)!!
        val url = "$workout?exercise=$id"
        val before = page(url)
        assertTrue(before.contains("Replace exercise"))
        assertTrue(before.contains("id=\"replacement-search\""))
        assertPostFormsHaveOneCsrfToken(before)
        assertEquals(url, replace(workout, id, press, pullups))
        val saved = item(id)
        assertEquals(pullups, saved["exercise_id"])
        assertEquals("ASSISTED", saved["tracking"])
        assertEquals(jdbc.queryForObject("SELECT instructions FROM exercise WHERE id=?", String::class.java, pullups),
            saved["instructions_snapshot"])
        assertEquals(listOf(2, 4, 5, 8, 65), listOf("position", "planned_sets", "min_reps", "max_reps", "rest_seconds").map(saved::get))
        assertEquals(press, jdbc.queryForObject("SELECT exercise_id FROM routine_item WHERE day_id=? AND position=2", Long::class.java, day))
        val after = page(url)
        assertTrue(after.contains("EXERCISE 2 OF 2"))
        assertTrue(after.contains("data-measurements=\"ASSISTED\""))
        assertFalse(after.contains("Dumbbell Bench Press"))

        assertEquals(url, replace(workout, id, pullups, exercise("Plank")))
        val hold = item(id)
        assertEquals("TIMED", hold["tracking"])
        assertEquals(0, hold["planned_sets"])
        assertNull(hold["min_reps"])
        assertNull(hold["max_reps"])
        assertNull(hold["target_seconds"])
        assertTrue(page(url).contains("Start countdown"))
    }

    @Test
    fun `ad hoc replacement rejects stale forms and protects logged sets`() {
        val press = exercise("Dumbbell Bench Press")
        val incline = exercise("Incline Dumbbell Press")
        val url = submit("/workouts/ad-hoc", "exerciseId" to press)
        val workout = url.substringBefore('?')
        val id = UUID.fromString(url.substringAfter("exercise="))
        assertEquals(url, replace(workout, id, press, incline))
        replace(workout, id, press, exercise("Pullups"))
        submit("$workout/tracking", "itemId" to id, "currentExerciseId" to press, "tracking" to "TIMED")
        fun log(current: Long) = submit("$workout/sets", "itemId" to id, "currentExerciseId" to current,
            "reps" to 6, "weight" to 20)
        log(press)
        assertEquals(incline, item(id)["exercise_id"])
        assertEquals("WEIGHTED", item(id)["tracking"])
        assertTrue(page(url).contains("Replace exercise"))
        log(incline)
        assertFalse(page(url).contains("Replace exercise"))
        replace(workout, id, incline, press)
        assertEquals(incline, item(id)["exercise_id"])
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM workout_set WHERE workout_exercise_id=?", Int::class.java, id))
        submit("$workout/finish")
        assertTrue(page(url).contains("Incline Dumbbell Press"))
        assertFalse(page(url).contains("Dumbbell Bench Press"))
    }

    @Test
    fun `forms missing the exercise identity cannot log sets or change tracking after replacement`() {
        val press = exercise("Dumbbell Bench Press")
        val incline = exercise("Incline Dumbbell Press")
        val url = submit("/workouts/ad-hoc", "exerciseId" to press)
        val workout = url.substringBefore('?')
        val id = UUID.fromString(url.substringAfter("exercise="))
        assertEquals(url, replace(workout, id, press, incline))

        submit("$workout/sets", "itemId" to id, "reps" to 8, "weight" to 20)
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM workout_set WHERE workout_exercise_id=?", Int::class.java, id))
        submit("$workout/tracking", "itemId" to id, "tracking" to "BODYWEIGHT")
        assertEquals("WEIGHTED", item(id)["tracking"])

        val form = page(url)
        for (action in listOf("sets", "tracking")) {
            val fields = form.substringAfter("action=\"$workout/$action\"", "").substringBefore("</form>")
            assertTrue(fields.contains("name=\"currentExerciseId\" value=\"$incline\""))
        }
    }

    @Test
    fun `only an owner with an active workout and a different valid movement can replace an item`() {
        val original = exercise("Pullups")
        val replacement = exercise("Plank")
        val url = submit("/workouts/ad-hoc", "exerciseId" to original)
        val workout = url.substringBefore('?')
        val id = UUID.fromString(url.substringAfter("exercise="))
        val before = item(id)
        val otherWorkout = submit("/workouts/ad-hoc")
        mockMvc.perform(post("$workout/exercises/$id/replace").with(user("integration-admin")).with(csrf())
            .param("currentExerciseId", original.toString()).param("exerciseId", replacement.toString()))
            .andExpect(status().isForbidden)
        replace(otherWorkout, id, original, replacement)
        replace(workout, id, original, -1)
        mockMvc.perform(post("$workout/exercises/$id/replace").with(athlete).with(csrf())
            .param("currentExerciseId", original.toString()).param("exerciseId", original.toString()))
            .andExpect(redirectedUrl("/"))
        assertEquals(before, item(id))
        for (action in listOf("pause", "finish")) {
            submit("$workout/$action")
            assertFalse(page(url).contains("Replace exercise"))
            replace(workout, id, original, replacement)
            assertEquals(before, item(id))
        }
    }
}
