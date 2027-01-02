package com.pjarek.gym.repository

import com.pjarek.gym.model.RecordedSet
import com.pjarek.gym.model.Tracking
import java.math.BigDecimal
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import org.springframework.jdbc.core.ColumnMapRowMapper
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository

@Repository
class WorkoutRepository(private val jdbc: NamedParameterJdbcTemplate) {
    private val rows = ColumnMapRowMapper()

    fun owned(id: UUID, owner: UUID): Boolean = jdbc.queryForObject(
        "SELECT count(*) FROM workout WHERE id=:id AND owner_id=:owner", mapOf("id" to id, "owner" to owner), Int::class.java
    ) == 1

    fun statusForUpdate(id: UUID): String? = jdbc.query(
        "SELECT status FROM workout WHERE id=:id FOR UPDATE", mapOf("id" to id), { rs, _ -> rs.getString("status") }
    ).firstOrNull()

    fun createAdHoc(owner: UUID): UUID = jdbc.queryForObject(
        "INSERT INTO workout(owner_id,title) VALUES (:owner,'Ad hoc workout') RETURNING id", mapOf("owner" to owner), UUID::class.java
    )!!

    fun createCompleted(owner: UUID, dayId: UUID?, title: String, end: Instant, seconds: Int): UUID = jdbc.queryForObject(
        """INSERT INTO workout(owner_id,routine_day_id,title,status,started_at,completed_at,elapsed_seconds,active_since)
            VALUES (:owner,:dayId,:title,'COMPLETED',:start,:end,:seconds,NULL) RETURNING id""",
        mapOf("owner" to owner, "dayId" to dayId, "title" to title, "start" to Timestamp.from(end.minusSeconds(seconds.toLong())),
            "end" to Timestamp.from(end), "seconds" to seconds), UUID::class.java
    )!!

    fun addPlannedExercise(workout: UUID, item: UUID, exercise: Long, position: Int): UUID? = jdbc.query(
        """INSERT INTO workout_exercise(workout_id,exercise_id,position,instructions_snapshot,planned_sets,min_reps,max_reps,rest_seconds,tracking,target_seconds)
            SELECT w.id,e.id,:position,e.instructions,ri.planned_sets,ri.min_reps,ri.max_reps,ri.rest_seconds,ri.tracking,ri.target_seconds
            FROM workout w JOIN routine_item ri ON ri.day_id=w.routine_day_id JOIN exercise e ON e.id=ri.exercise_id
            WHERE w.id=:workout AND ri.id=:item AND e.id=:exercise RETURNING id""",
        mapOf("workout" to workout, "item" to item, "exercise" to exercise, "position" to position),
        { rs, _ -> rs.getObject("id", UUID::class.java) }
    ).firstOrNull()

    private fun setParams(set: RecordedSet) = mapOf(
        "mode" to set.tracking.name, "reps" to set.reps, "weight" to set.kilograms,
        "assist" to set.assistanceKg, "band" to set.band, "seconds" to set.seconds, "distance" to set.distance,
        "cardio" to set.cardio?.json, "estimated" to set.estimatedDistance
    )

    private val insertSql = """INSERT INTO workout_set(workout_exercise_id,set_number,tracking,reps,weight,
        assistance_kg,band,duration_seconds,distance_km,cardio,estimated_distance,completed_at)
        VALUES (:item,:number,:mode,:reps,:weight,:assist,:band,:seconds,:distance,CAST(:cardio AS jsonb),:estimated,coalesce(:completedAt,now()))"""

    fun insertPastSets(itemId: UUID, sets: List<RecordedSet>, end: Instant) {
        val completedAt = Timestamp.from(end)
        jdbc.batchUpdate(insertSql, sets.mapIndexed { index, set ->
            setParams(set) + mapOf("item" to itemId, "number" to index + 1, "completedAt" to completedAt)
        }.toTypedArray())
    }

    fun createFromRoutine(owner: UUID, dayId: UUID, title: String): UUID {
        val workout = jdbc.queryForObject(
            "INSERT INTO workout(owner_id,routine_day_id,title) VALUES (:owner,:dayId,:title) RETURNING id",
            mapOf("owner" to owner, "dayId" to dayId, "title" to title), UUID::class.java
        )!!
        jdbc.update(
            """INSERT INTO workout_exercise(workout_id,exercise_id,position,instructions_snapshot,planned_sets,min_reps,max_reps,rest_seconds,tracking,target_seconds)
                SELECT :workout,ri.exercise_id,ri.position,e.instructions,ri.planned_sets,ri.min_reps,ri.max_reps,ri.rest_seconds,ri.tracking,ri.target_seconds
                FROM routine_item ri JOIN exercise e ON e.id=ri.exercise_id WHERE ri.day_id=:dayId ORDER BY ri.position""",
            mapOf("workout" to workout, "dayId" to dayId)
        )
        return workout
    }

    fun find(id: UUID): Map<String, Any?> = jdbc.query(
        """SELECT *,CASE WHEN status='IN_PROGRESS' THEN elapsed_seconds + floor(extract(epoch FROM (now()-active_since)))::INTEGER
            ELSE elapsed_seconds END AS displayed_elapsed_seconds FROM workout WHERE id=:id""",
        mapOf("id" to id), rows
    ).first()

    fun items(id: UUID): List<Map<String, Any?>> = jdbc.query(
        "SELECT we.*,e.name,e.primary_muscles,e.equipment,e.source_id,(SELECT count(*) FROM workout_set s WHERE s.workout_exercise_id=we.id) completed_sets FROM workout_exercise we JOIN exercise e ON e.id=we.exercise_id WHERE we.workout_id=:id ORDER BY we.position",
        mapOf("id" to id), rows
    )

    fun sessionVolume(id: UUID): BigDecimal = jdbc.queryForObject(
        "SELECT coalesce(sum(s.reps*s.weight),0) FROM workout_set s JOIN workout_exercise we ON we.id=s.workout_exercise_id WHERE we.workout_id=:id",
        mapOf("id" to id), BigDecimal::class.java
    )!!

    fun sessionSets(id: UUID): List<Map<String, Any?>> = jdbc.query(
        "SELECT s.*,we.id AS workout_exercise_id FROM workout_set s JOIN workout_exercise we ON we.id=s.workout_exercise_id WHERE we.workout_id=:id ORDER BY we.position,s.set_number",
        mapOf("id" to id), rows
    )

    fun storedSets(itemId: UUID): List<Map<String, Any?>> = jdbc.query(
        "SELECT s.*,we.id AS item_id FROM workout_set s JOIN workout_exercise we ON we.id=s.workout_exercise_id WHERE we.id=:itemId ORDER BY s.set_number",
        mapOf("itemId" to itemId), rows
    )

    fun previousSets(owner: UUID, exerciseId: Long): List<Map<String, Any?>> = jdbc.query(
        """SELECT s.set_number,s.tracking,s.reps,s.weight,s.assistance_kg,s.band,s.duration_seconds,s.distance_km,s.cardio,s.estimated_distance,w.title,w.completed_at
            FROM workout_set s JOIN workout_exercise we ON we.id=s.workout_exercise_id
            JOIN workout w ON w.id=we.workout_id
            WHERE w.owner_id=:owner AND w.status='COMPLETED' AND we.exercise_id=:exerciseId
              AND w.id=(SELECT w2.id FROM workout w2 JOIN workout_exercise we2 ON we2.workout_id=w2.id
                JOIN workout_set s2 ON s2.workout_exercise_id=we2.id
                WHERE w2.owner_id=:owner AND w2.status='COMPLETED' AND we2.exercise_id=:exerciseId
                ORDER BY w2.completed_at DESC,w2.started_at DESC LIMIT 1)
            ORDER BY s.set_number""",
        mapOf("owner" to owner, "exerciseId" to exerciseId), rows
    )

    fun addExercise(id: UUID, exerciseId: Long, tracking: Tracking): UUID? {
        val position = jdbc.queryForObject(
            "SELECT coalesce(max(position),0)+1 FROM workout_exercise WHERE workout_id=:id", mapOf("id" to id), Int::class.java
        )!!
        return jdbc.query(
            """INSERT INTO workout_exercise(workout_id,exercise_id,position,instructions_snapshot,tracking,min_reps,max_reps)
                SELECT :id,id,:position,instructions,:tracking,NULL,NULL FROM exercise WHERE id=:exerciseId AND active=TRUE RETURNING id""",
            mapOf("id" to id, "position" to position, "exerciseId" to exerciseId, "tracking" to tracking.name), { rs, _ -> rs.getObject("id", UUID::class.java) }
        ).firstOrNull()
    }

    fun replaceExercise(id: UUID, itemId: UUID, exerciseId: Long, tracking: Tracking, keepPlan: Boolean): Int =
        jdbc.update(
            """UPDATE workout_exercise we
                SET exercise_id=e.id, instructions_snapshot=e.instructions, tracking=:tracking,
                    planned_sets=CASE WHEN :keepPlan THEN we.planned_sets ELSE 0 END,
                    min_reps=CASE WHEN :keepPlan THEN we.min_reps END,
                    max_reps=CASE WHEN :keepPlan THEN we.max_reps END,
                    target_seconds=CASE WHEN :keepPlan THEN we.target_seconds END,
                    rest_seconds=CASE WHEN :keepPlan THEN we.rest_seconds ELSE 90 END
                FROM exercise e
                WHERE we.workout_id=:id AND we.id=:item AND e.id=:exercise AND e.active
                  AND NOT EXISTS (SELECT 1 FROM workout_set WHERE workout_exercise_id=we.id)""",
            mapOf("id" to id, "item" to itemId, "exercise" to exerciseId, "tracking" to tracking.name, "keepPlan" to keepPlan)
        )

    fun itemTracking(id: UUID, itemId: UUID, currentExerciseId: Long): Tracking = jdbc.query(
        """SELECT tracking FROM workout_exercise WHERE id=:item AND workout_id=:id
            AND exercise_id=:current FOR UPDATE""",
        mapOf("item" to itemId, "id" to id, "current" to currentExerciseId), { rs, _ -> Tracking.valueOf(rs.getString("tracking")) }
    ).firstOrNull() ?: throw IllegalArgumentException("Exercise not found in this workout.")

    fun changeTracking(id: UUID, itemId: UUID, tracking: Tracking): Int = jdbc.update(
        """UPDATE workout_exercise SET tracking=:tracking WHERE id=:item AND workout_id=:id
            AND NOT EXISTS (SELECT 1 FROM workout_set WHERE workout_exercise_id=:item)""",
        mapOf("item" to itemId, "id" to id, "tracking" to tracking.name)
    )

    fun restSeconds(id: UUID, itemId: UUID): Int = jdbc.queryForObject(
        "SELECT rest_seconds FROM workout_exercise WHERE id=:itemId AND workout_id=:id",
        mapOf("itemId" to itemId, "id" to id), Int::class.java
    )!!

    fun insertSet(itemId: UUID, set: RecordedSet) {
        val setNumber = jdbc.queryForObject(
            "SELECT coalesce(max(set_number),0)+1 FROM workout_set WHERE workout_exercise_id=:itemId",
            mapOf("itemId" to itemId), Int::class.java
        )!!
        jdbc.update(insertSql, setParams(set) + mapOf("item" to itemId, "number" to setNumber, "completedAt" to null))
    }

    fun setItem(id: UUID, setId: UUID): Pair<UUID, Tracking> = jdbc.query(
        """SELECT we.id, we.tracking FROM workout_set s JOIN workout_exercise we ON we.id=s.workout_exercise_id
            WHERE s.id=:setId AND we.workout_id=:id FOR UPDATE OF we""",
        mapOf("setId" to setId, "id" to id),
        { rs, _ -> rs.getObject("id", UUID::class.java) to Tracking.valueOf(rs.getString("tracking")) }
    ).firstOrNull() ?: throw IllegalArgumentException("Set not found in this workout.")

    fun editSet(setId: UUID, set: RecordedSet) {
        jdbc.update("""UPDATE workout_set SET tracking=:mode,reps=:reps,weight=:weight,
            assistance_kg=:assist,band=:band,duration_seconds=:seconds,distance_km=:distance,
            cardio=CAST(:cardio AS jsonb),estimated_distance=:estimated WHERE id=:setId""",
            setParams(set) + ("setId" to setId))
    }

    fun deleteSet(setId: UUID, itemId: UUID) {
        jdbc.update("DELETE FROM workout_set WHERE id=:setId", mapOf("setId" to setId))
        jdbc.update(
            "WITH ordered AS (SELECT id,row_number() OVER (ORDER BY set_number,completed_at,id) AS new_number FROM workout_set WHERE workout_exercise_id=:itemId) UPDATE workout_set s SET set_number=o.new_number FROM ordered o WHERE s.id=o.id",
            mapOf("itemId" to itemId)
        )
    }

    fun finish(id: UUID): Int = jdbc.update(
        """UPDATE workout SET elapsed_seconds=elapsed_seconds+CASE WHEN status='IN_PROGRESS'
            THEN floor(extract(epoch FROM (now()-active_since)))::INTEGER ELSE 0 END,
            active_since=NULL,status='COMPLETED',completed_at=now()
            WHERE id=:id AND status IN ('IN_PROGRESS','PAUSED')""", mapOf("id" to id)
    )

    fun pause(id: UUID): Int = jdbc.update(
        """UPDATE workout SET elapsed_seconds=elapsed_seconds+floor(extract(epoch FROM (now()-active_since)))::INTEGER,
            active_since=NULL,status='PAUSED' WHERE id=:id AND status='IN_PROGRESS'""", mapOf("id" to id)
    )

    fun resume(id: UUID): Int = jdbc.update(
        "UPDATE workout SET status='IN_PROGRESS',active_since=now() WHERE id=:id AND status='PAUSED'", mapOf("id" to id)
    )

    fun event(id: UUID, kind: String) {
        jdbc.update("INSERT INTO workout_event(workout_id,kind) VALUES (:id,:kind)", mapOf("id" to id, "kind" to kind))
    }

    fun delete(id: UUID) {
        jdbc.update("DELETE FROM workout WHERE id=:id", mapOf("id" to id))
    }
}
