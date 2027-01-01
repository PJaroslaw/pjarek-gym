package com.pjarek.gym.repository

import com.pjarek.gym.model.ExercisePlan
import java.util.UUID
import org.springframework.jdbc.core.ColumnMapRowMapper
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository

@Repository
class RoutineRepository(private val jdbc: NamedParameterJdbcTemplate) {
    private val rows = ColumnMapRowMapper()

    fun owned(id: UUID, owner: UUID): Boolean = jdbc.queryForObject(
        "SELECT count(*) FROM routine WHERE id=:id AND owner_id=:owner", mapOf("id" to id, "owner" to owner), Int::class.java
    ) == 1

    fun dayBelongs(dayId: UUID, routineId: UUID): Boolean = jdbc.queryForObject(
        "SELECT count(*) FROM routine_day WHERE id=:dayId AND routine_id=:routineId",
        mapOf("dayId" to dayId, "routineId" to routineId), Int::class.java
    ) == 1

    fun ownedDayName(dayId: UUID, owner: UUID): String? = jdbc.query(
        """SELECT d.name FROM routine_day d JOIN routine r ON r.id=d.routine_id
            WHERE d.id=:dayId AND r.owner_id=:owner""",
        mapOf("dayId" to dayId, "owner" to owner), { rs, _ -> rs.getString("name") }
    ).firstOrNull()

    fun dayItems(dayId: UUID): List<Map<String, Any?>> = jdbc.query(
        """SELECT ri.id,ri.exercise_id,e.name exercise_name,ri.planned_sets,ri.max_reps,ri.tracking,ri.target_seconds
            FROM routine_item ri JOIN exercise e ON e.id=ri.exercise_id
            WHERE ri.day_id=:dayId ORDER BY ri.position""",
        mapOf("dayId" to dayId), rows
    )

    fun list(owner: UUID): List<Map<String, Any?>> = jdbc.query(
        "SELECT id,name FROM routine WHERE owner_id=:owner ORDER BY name", mapOf("owner" to owner), rows
    )

    fun create(owner: UUID, name: String): UUID = jdbc.queryForObject(
        "INSERT INTO routine(owner_id,name) VALUES (:owner,:name) RETURNING id",
        mapOf("owner" to owner, "name" to name), UUID::class.java
    )!!

    fun find(id: UUID): Map<String, Any?> = jdbc.query("SELECT * FROM routine WHERE id=:id", mapOf("id" to id), rows).first()

    fun days(id: UUID): List<Map<String, Any?>> = jdbc.query(
        "SELECT * FROM routine_day WHERE routine_id=:id ORDER BY position", mapOf("id" to id), rows
    )

    fun items(id: UUID): List<Map<String, Any?>> = jdbc.query(
        "SELECT ri.*,e.name exercise_name,e.name,e.category,e.equipment FROM routine_item ri JOIN routine_day d ON d.id=ri.day_id JOIN exercise e ON e.id=ri.exercise_id WHERE d.routine_id=:id ORDER BY d.position,ri.position",
        mapOf("id" to id), rows
    )

    fun addDay(id: UUID, name: String): UUID {
        val position = jdbc.queryForObject(
            "SELECT coalesce(max(position),0)+1 FROM routine_day WHERE routine_id=:id", mapOf("id" to id), Int::class.java
        )!!
        return jdbc.queryForObject("INSERT INTO routine_day(routine_id,name,position) VALUES (:id,:name,:position) RETURNING id",
            mapOf("id" to id, "name" to name, "position" to position), UUID::class.java)!!
    }

    fun renameDay(id: UUID, dayId: UUID, name: String) {
        jdbc.update("UPDATE routine_day SET name=:name WHERE id=:dayId AND routine_id=:id",
            mapOf("name" to name, "dayId" to dayId, "id" to id))
    }

    fun deleteDay(id: UUID, dayId: UUID) {
        val position = jdbc.queryForObject("SELECT position FROM routine_day WHERE id=:dayId AND routine_id=:id",
            mapOf("dayId" to dayId, "id" to id), Int::class.java)!!
        jdbc.update("DELETE FROM routine_day WHERE id=:dayId AND routine_id=:id", mapOf("dayId" to dayId, "id" to id))
        jdbc.update("UPDATE routine_day SET position=position-1 WHERE routine_id=:id AND position>:position",
            mapOf("id" to id, "position" to position))
    }

    fun rename(id: UUID, name: String) {
        jdbc.update("UPDATE routine SET name=:name WHERE id=:id", mapOf("name" to name, "id" to id))
    }

    fun delete(id: UUID) {
        jdbc.update("DELETE FROM routine WHERE id=:id", mapOf("id" to id))
    }

    fun deleteItem(id: UUID, itemId: UUID) {
        jdbc.update("DELETE FROM routine_item WHERE id=:itemId AND day_id IN (SELECT id FROM routine_day WHERE routine_id=:id)",
            mapOf("itemId" to itemId, "id" to id))
    }

    private fun planParams(exerciseId: Long, plan: ExercisePlan) = mapOf(
        "exerciseId" to exerciseId, "sets" to plan.sets, "min" to plan.minReps, "max" to plan.maxReps,
        "rest" to plan.rest, "tracking" to plan.tracking.name, "target" to plan.targetSeconds
    )

    fun editItem(id: UUID, itemId: UUID, exerciseId: Long, plan: ExercisePlan): Int = jdbc.update(
        """UPDATE routine_item SET exercise_id=:exerciseId,planned_sets=:sets,min_reps=:min,max_reps=:max,
            rest_seconds=:rest,tracking=:tracking,target_seconds=:target
            WHERE id=:itemId AND day_id IN (SELECT id FROM routine_day WHERE routine_id=:id)""",
        planParams(exerciseId, plan) + mapOf("id" to id, "itemId" to itemId)
    )

    fun addItem(dayId: UUID, exerciseId: Long, plan: ExercisePlan) {
        jdbc.update(
            """INSERT INTO routine_item(day_id,exercise_id,position,planned_sets,min_reps,max_reps,rest_seconds,tracking,target_seconds)
                SELECT :dayId,:exerciseId,coalesce(max(position),0)+1,:sets,:min,:max,:rest,:tracking,:target
                FROM routine_item WHERE day_id=:dayId""",
            planParams(exerciseId, plan) + ("dayId" to dayId)
        )
    }

    fun dayName(dayId: UUID): String = jdbc.queryForObject(
        "SELECT name FROM routine_day WHERE id=:dayId", mapOf("dayId" to dayId), String::class.java
    )!!
}
