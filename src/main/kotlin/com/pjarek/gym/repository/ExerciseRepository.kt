package com.pjarek.gym.repository

import com.pjarek.gym.model.CatalogExercise
import com.pjarek.gym.model.Tracking
import java.util.UUID
import org.springframework.jdbc.core.ColumnMapRowMapper
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository

@Repository
class ExerciseRepository(private val jdbc: NamedParameterJdbcTemplate) {
    private val rows = ColumnMapRowMapper()

    fun count(): Int = jdbc.queryForObject("SELECT count(*) FROM exercise", emptyMap<String, Any>(), Int::class.java)!!

    fun deactivateImported() {
        jdbc.update("UPDATE exercise SET active=FALSE WHERE source_id IS NOT NULL", emptyMap<String, Any>())
    }

    fun upsertImported(exercise: CatalogExercise) {
        jdbc.update(
            """INSERT INTO exercise(source_id,name,category,equipment,difficulty,force_type,mechanic,primary_muscles,secondary_muscles,instructions,image_paths,active)
                VALUES (:sourceId,:name,:category,:equipment,:difficulty,:forceType,:mechanic,:primaryMuscles,:secondaryMuscles,:instructions,:imagePaths,TRUE)
                ON CONFLICT(source_id) DO UPDATE SET name=excluded.name,category=excluded.category,equipment=excluded.equipment,
                difficulty=excluded.difficulty,force_type=excluded.force_type,mechanic=excluded.mechanic,primary_muscles=excluded.primary_muscles,
                secondary_muscles=excluded.secondary_muscles,instructions=excluded.instructions,image_paths=excluded.image_paths,active=TRUE""",
            mapOf(
                "sourceId" to exercise.sourceId, "name" to exercise.name, "category" to exercise.category,
                "equipment" to exercise.equipment, "difficulty" to exercise.difficulty, "forceType" to exercise.forceType,
                "mechanic" to exercise.mechanic, "primaryMuscles" to exercise.primaryMuscles,
                "secondaryMuscles" to exercise.secondaryMuscles, "instructions" to exercise.instructions,
                "imagePaths" to exercise.imagePaths
            )
        )
    }

    fun find(id: Long): Map<String, Any?> = jdbc.queryForMap(
        "SELECT * FROM exercise WHERE id=:id", mapOf("id" to id)
    )

    fun imagePaths(sourceId: String): String? = jdbc.query(
        "SELECT image_paths FROM exercise WHERE source_id=:sourceId",
        mapOf("sourceId" to sourceId), { rs, _ -> rs.getString("image_paths") }
    ).firstOrNull()

    fun active(id: Long): Boolean = jdbc.queryForObject(
        "SELECT count(*) FROM exercise WHERE id=:id AND active=TRUE", mapOf("id" to id), Int::class.java
    ) == 1

    fun recentMovements(owner: UUID): Set<Long> = jdbc.query(
        """SELECT we.exercise_id
            FROM workout w JOIN workout_exercise we ON we.workout_id=w.id
            WHERE w.owner_id=:owner AND w.status='COMPLETED'
              AND w.completed_at >= now() - interval '90 days'
              AND EXISTS (SELECT 1 FROM workout_set s WHERE s.workout_exercise_id=we.id)
            GROUP BY we.exercise_id
            ORDER BY count(DISTINCT w.id) DESC, max(w.completed_at) DESC, we.exercise_id LIMIT 20""",
        mapOf("owner" to owner), { rs, _ -> rs.getLong("exercise_id") }
    ).toSet()

    fun preferences(owner: UUID): Map<Long, Tracking> = jdbc.query(
        "SELECT exercise_id,tracking FROM exercise_preference WHERE owner_id=:owner", mapOf("owner" to owner),
        { rs, _ -> rs.getLong("exercise_id") to Tracking.valueOf(rs.getString("tracking")) }
    ).toMap()

    fun preference(owner: UUID, exercise: Long): Tracking? = jdbc.query(
        "SELECT tracking FROM exercise_preference WHERE owner_id=:owner AND exercise_id=:exercise",
        mapOf("owner" to owner, "exercise" to exercise), { rs, _ -> Tracking.valueOf(rs.getString("tracking")) }
    ).firstOrNull()

    fun savePreference(owner: UUID, exercise: Long, tracking: Tracking?) {
        val params = mapOf("owner" to owner, "exercise" to exercise, "tracking" to tracking?.name)
        if (tracking == null) {
            jdbc.update("DELETE FROM exercise_preference WHERE owner_id=:owner AND exercise_id=:exercise", params)
        } else {
            jdbc.update("""INSERT INTO exercise_preference(owner_id,exercise_id,tracking) VALUES (:owner,:exercise,:tracking)
                ON CONFLICT(owner_id,exercise_id) DO UPDATE SET tracking=excluded.tracking""", params)
        }
    }

    fun library(): List<Map<String, Any?>> = jdbc.query(
        "SELECT e.id,e.name,e.category,e.equipment,e.primary_muscles,e.secondary_muscles,e.difficulty,e.mechanic,e.source_id FROM exercise e WHERE e.active=TRUE ORDER BY e.name LIMIT 200",
        emptyMap<String, Any>(), rows
    )

    fun searchPicker(query: String, terms: List<String>): List<Map<String, Any?>> =
        search(query, terms, listOf("e.name"), "e.id,e.name,e.category,e.equipment", 100)

    fun searchLibrary(query: String, terms: List<String>): List<Map<String, Any?>> =
        search(query, terms, listOf("e.name", "e.primary_muscles", "e.equipment"),
            "e.id,e.name,e.category,e.equipment,e.primary_muscles,e.secondary_muscles,e.difficulty,e.mechanic,e.source_id", 200)

    private fun search(query: String, terms: List<String>, fields: List<String>, columns: String, limit: Int): List<Map<String, Any?>> {
        val parameters = mutableMapOf<String, Any>()
        val termConditions = terms.mapIndexed { termIndex, term ->
            fields.mapIndexed { fieldIndex, field ->
                val key = "term${termIndex}Field${fieldIndex}"
                parameters[key] = term
                if (term.length < 4) {
                    "lower($field) LIKE '%' || :$key || '%'"
                } else {
                    "(lower($field) LIKE '%' || :$key || '%' OR word_similarity(:$key, lower($field)) >= 0.45)"
                }
            }.joinToString(" OR ", prefix = "(", postfix = ")")
        }.joinToString(" AND ")
        val scoreExpression = terms.mapIndexed { termIndex, term ->
            fields.mapIndexed { fieldIndex, field ->
                val key = "score${termIndex}Field${fieldIndex}"
                parameters[key] = term
                "word_similarity(:$key, lower($field))"
            }.joinToString(", ", prefix = "GREATEST(", postfix = ")")
        }.joinToString(" + ")
        parameters["query"] = query
        return jdbc.query(
            """SELECT $columns FROM exercise e WHERE e.active=TRUE AND ($termConditions)
                ORDER BY CASE WHEN lower(e.name) LIKE '%' || :query || '%' THEN 1 ELSE 0 END DESC,
                    $scoreExpression DESC,e.name LIMIT $limit""",
            parameters, rows
        )
    }
}
