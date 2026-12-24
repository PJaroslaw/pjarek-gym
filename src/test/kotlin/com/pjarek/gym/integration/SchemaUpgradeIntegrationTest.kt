package com.pjarek.gym.integration

import java.math.BigDecimal
import java.time.Instant
import java.util.UUID
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.containers.PostgreSQLContainer

class SchemaUpgradeIntegrationTest {
    @Test
    fun `upgrades deployed schema records into rep ranges elapsed workout times and kilogram weights`() {
        val dataSource = DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password)
        migrate(dataSource, "0.1.0.002")
        val jdbc = JdbcTemplate(dataSource)
        val legacyOwnerId = jdbc.queryForObject(
            "INSERT INTO app_user(username,password_hash,role) VALUES ('migration-test','unused','USER') RETURNING id",
            Long::class.java
        )!!
        val exerciseId = jdbc.queryForObject(
            "INSERT INTO exercise(name) VALUES ('Migration exercise') RETURNING id",
            Long::class.java
        )!!
        val routineId = jdbc.queryForObject(
            "INSERT INTO routine(owner_id,name) VALUES (?, 'Migration routine') RETURNING id",
            UUID::class.java,
            legacyOwnerId
        )!!
        val legacyDayId = jdbc.queryForObject(
            "INSERT INTO routine_day(routine_id,name,position) VALUES (?, 'Day', 1) RETURNING id",
            Long::class.java,
            routineId
        )!!
        jdbc.update("INSERT INTO routine_item(day_id,exercise_id,position,rep_target) VALUES (?,?,1,'6 - 8')", legacyDayId, exerciseId)
        jdbc.update("INSERT INTO routine_item(day_id,exercise_id,position,rep_target) VALUES (?,?,2,'14')", legacyDayId, exerciseId)
        jdbc.update("INSERT INTO routine_item(day_id,exercise_id,position,rep_target) VALUES (?,?,3,'invalid')", legacyDayId, exerciseId)

        val completedId = insertWorkout(jdbc, legacyOwnerId, "COMPLETED", Instant.now().minusSeconds(1000))
        val legacyWorkoutExerciseId = jdbc.queryForObject(
            "INSERT INTO workout_exercise(workout_id,exercise_id,position,rep_target) VALUES (?,?,1,'10-15') RETURNING id",
            Long::class.java,
            completedId,
            exerciseId
        )!!
        jdbc.update("INSERT INTO workout_set(workout_exercise_id,set_number,reps,weight,weight_unit) VALUES (?,1,8,100,'LB')", legacyWorkoutExerciseId)
        addEvent(jdbc, completedId, "PAUSED", 200)
        addEvent(jdbc, completedId, "RESUMED", 300)
        addEvent(jdbc, completedId, "PAUSED", 500)
        addEvent(jdbc, completedId, "RESUMED", 600)
        jdbc.update("UPDATE workout SET completed_at=started_at+interval '900 seconds' WHERE id=?", completedId)

        val pausedId = insertWorkout(jdbc, legacyOwnerId, "PAUSED", Instant.now().minusSeconds(1000))
        addEvent(jdbc, pausedId, "PAUSED", 300)
        addEvent(jdbc, pausedId, "RESUMED", 400)
        addEvent(jdbc, pausedId, "PAUSED", 900)

        val activeId = insertWorkout(jdbc, legacyOwnerId, "IN_PROGRESS", Instant.now().minusSeconds(600))
        addEvent(jdbc, activeId, "PAUSED", 100)
        addEvent(jdbc, activeId, "RESUMED", 500)

        migrate(dataSource, "0.2.0.001")
        jdbc.update("UPDATE exercise SET name='Plank' WHERE id=?", exerciseId)
        jdbc.update("""INSERT INTO workout_set(workout_exercise_id,set_number,reps,weight)
            SELECT id,2,60,0 FROM workout_exercise WHERE workout_id=?""", completedId)
        migrate(dataSource, null)

        val ownerId = jdbc.queryForObject("SELECT id FROM app_user WHERE username='migration-test'", UUID::class.java)!!
        val dayId = jdbc.queryForObject("SELECT id FROM routine_day WHERE routine_id=?", UUID::class.java, routineId)!!
        val workoutExerciseId = jdbc.queryForObject("SELECT id FROM workout_exercise WHERE workout_id=?", UUID::class.java, completedId)!!
        assertTrue(ownerId.toString() != legacyOwnerId.toString())
        assertTrue(dayId.toString() != legacyDayId.toString())
        assertTrue(workoutExerciseId.toString() != legacyWorkoutExerciseId.toString())
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM routine WHERE id=? AND owner_id=?", Int::class.java, routineId, ownerId))
        assertEquals(3, jdbc.queryForObject("SELECT count(*) FROM routine_item WHERE day_id=?", Int::class.java, dayId))
        assertEquals(3, jdbc.queryForObject("SELECT count(*) FROM workout WHERE owner_id=?", Int::class.java, ownerId))
        assertEquals(9, jdbc.queryForObject("SELECT count(*) FROM workout_event", Int::class.java))
        assertEquals(UUID::class.java, jdbc.queryForObject("SELECT id FROM routine_item WHERE day_id=? LIMIT 1", UUID::class.java, dayId)!!::class.java)
        assertEquals(UUID::class.java, jdbc.queryForObject("SELECT id FROM workout_set WHERE workout_exercise_id=? AND set_number=1", UUID::class.java, workoutExerciseId)!!::class.java)
        assertEquals(
            12,
            jdbc.queryForObject(
                """SELECT count(*) FROM information_schema.columns WHERE table_schema=current_schema()
                    AND data_type='uuid' AND (table_name,column_name) IN (
                      ('app_user','id'),('routine','owner_id'),('routine_day','id'),('routine_item','id'),('routine_item','day_id'),
                      ('workout','owner_id'),('workout','routine_day_id'),('workout_exercise','id'),('workout_set','id'),
                      ('workout_set','workout_exercise_id'),('workout_event','id'),('routine','id'))""",
                Int::class.java
            )
        )

        assertEquals(
            listOf("6:8", "14:14", "8:12"),
            jdbc.queryForList("SELECT min_reps || ':' || max_reps FROM routine_item WHERE day_id=? ORDER BY position", String::class.java, dayId)
        )
        assertEquals("10:15", jdbc.queryForObject(
            "SELECT min_reps || ':' || max_reps FROM workout_exercise WHERE workout_id=?",
            String::class.java,
            completedId
        ))
        assertEquals(700, jdbc.queryForObject("SELECT elapsed_seconds FROM workout WHERE id=?", Int::class.java, completedId))
        assertEquals(800, jdbc.queryForObject("SELECT elapsed_seconds FROM workout WHERE id=?", Int::class.java, pausedId))
        assertEquals(100, jdbc.queryForObject("SELECT elapsed_seconds FROM workout WHERE id=?", Int::class.java, activeId))
        assertEquals("WEIGHTED", jdbc.queryForObject("SELECT tracking FROM workout_exercise WHERE id=?", String::class.java, workoutExerciseId))
        assertEquals(3, jdbc.queryForObject("SELECT count(*) FROM routine_item WHERE day_id=? AND tracking='WEIGHTED' AND target_seconds IS NULL", Int::class.java, dayId))
        assertEquals(1, jdbc.queryForObject("""SELECT count(*) FROM workout_set WHERE workout_exercise_id=?
            AND set_number=2 AND tracking='WEIGHTED' AND reps=60 AND weight=0 AND duration_seconds IS NULL""", Int::class.java, workoutExerciseId))
        assertEquals(BigDecimal("45.36"), jdbc.queryForObject("SELECT weight FROM workout_set WHERE workout_exercise_id=? AND set_number=1", BigDecimal::class.java, workoutExerciseId))
        val activeSince = jdbc.queryForObject("SELECT active_since FROM workout WHERE id=?", java.sql.Timestamp::class.java, activeId)!!.toInstant()
        assertTrue(activeSince.isAfter(Instant.now().minusSeconds(120)))
        assertTrue(activeSince.isBefore(Instant.now().minusSeconds(80)))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM information_schema.columns WHERE table_name IN ('routine_item','workout_exercise') AND column_name='rep_target'", Int::class.java))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM information_schema.columns WHERE table_name='workout_set' AND column_name='weight_unit'", Int::class.java))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM workout WHERE status IN ('PAUSED','COMPLETED') AND active_since IS NOT NULL", Int::class.java))
        assertEquals(true, jdbc.queryForObject("SELECT active FROM exercise WHERE id=?", Boolean::class.java, exerciseId))
    }

    private fun insertWorkout(jdbc: JdbcTemplate, ownerId: Long, status: String, startedAt: Instant): UUID {
        val workoutId = jdbc.queryForObject(
            "INSERT INTO workout(owner_id,title,status,started_at) VALUES (?, ?, ?, ?) RETURNING id",
            UUID::class.java,
            ownerId,
            status,
            status,
            java.sql.Timestamp.from(startedAt)
        )!!
        if (status == "COMPLETED") {
            jdbc.update("UPDATE workout SET completed_at=started_at+interval '900 seconds' WHERE id=?", workoutId)
        }
        return workoutId
    }

    private fun addEvent(jdbc: JdbcTemplate, workoutId: UUID, kind: String, secondsAfterStart: Long) {
        jdbc.update(
            "INSERT INTO workout_event(workout_id,kind,occurred_at) SELECT ?, ?, started_at + interval '1 second' * ? FROM workout WHERE id=?",
            workoutId,
            kind,
            secondsAfterStart,
            workoutId
        )
    }

    private fun migrate(dataSource: DriverManagerDataSource, target: String?) {
        val configuration = Flyway.configure()
            .dataSource(dataSource)
            .locations("classpath:db/migration")
        if (target != null) configuration.target(MigrationVersion.fromVersion(target))
        configuration.load().migrate()
    }

    companion object {
        private val postgres = PostgreSQLContainer<Nothing>("postgres:18-alpine").apply {
            start()
            Runtime.getRuntime().addShutdownHook(Thread { stop() })
        }
    }
}
