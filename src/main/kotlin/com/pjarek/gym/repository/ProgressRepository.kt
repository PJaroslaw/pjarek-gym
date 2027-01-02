package com.pjarek.gym.repository

import com.pjarek.gym.model.ExerciseEffort
import com.pjarek.gym.model.MuscleWork
import com.pjarek.gym.model.ProgressSession
import com.pjarek.gym.model.RecentExercise
import com.pjarek.gym.model.RecordedSet
import com.pjarek.gym.model.Tracking
import com.pjarek.gym.model.progressDate
import java.sql.Timestamp
import java.util.UUID
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository

@Repository
class ProgressRepository(private val jdbc: NamedParameterJdbcTemplate) {
    fun sessions(owner: UUID, start: Timestamp, end: Timestamp): List<ProgressSession> = jdbc.query(
        """SELECT w.id, w.title, w.completed_at, w.elapsed_seconds,
                  coalesce(sum(s.duration_seconds) FILTER (WHERE s.tracking='CARDIO'),0) cardio,
                  coalesce(sum(s.weight * s.reps),0) volume, bool_and(s.tracking='CARDIO') cardio_only
           FROM workout w
           LEFT JOIN workout_exercise we ON we.workout_id=w.id
           LEFT JOIN workout_set s ON s.workout_exercise_id=we.id
           WHERE w.owner_id=:owner AND w.status='COMPLETED' AND w.completed_at>=:start AND w.completed_at<:end
           GROUP BY w.id ORDER BY w.completed_at DESC, w.id""",
        mapOf("owner" to owner, "start" to start, "end" to end)
    ) { rs, _ ->
        ProgressSession(rs.getObject("id", UUID::class.java), rs.getString("title"),
            rs.getTimestamp("completed_at").toLocalDateTime().toLocalDate(), rs.getLong("elapsed_seconds"),
            rs.getLong("cardio"), rs.getBigDecimal("volume"), rs.getBoolean("cardio_only"))
    }
    fun recent(owner: UUID, start: Timestamp, end: Timestamp): List<RecentExercise> = jdbc.query(
        """SELECT e.id, e.name, max(w.completed_at) AS latest, count(DISTINCT w.id) AS workouts
           FROM workout w JOIN workout_exercise we ON we.workout_id=w.id
           JOIN exercise e ON e.id=we.exercise_id
           WHERE w.owner_id=:owner AND w.status='COMPLETED' AND w.completed_at>=:start AND w.completed_at<:end
             AND EXISTS (SELECT 1 FROM workout_set s WHERE s.workout_exercise_id=we.id)
           GROUP BY e.id ORDER BY latest DESC, e.name, e.id""",
        mapOf("owner" to owner, "start" to start, "end" to end)
    ) { rs, _ ->
        RecentExercise(rs.getLong("id"), rs.getString("name"),
            rs.getTimestamp("latest").toLocalDateTime().toLocalDate().progressDate(), rs.getInt("workouts"))
    }

    fun efforts(owner: UUID, id: Long, related: Set<String>): List<ExerciseEffort> = jdbc.query(
        """SELECT w.id,w.title,w.completed_at,e.id AS exercise_id,e.name,
                  s.tracking,s.reps,s.weight,s.assistance_kg,s.band,s.duration_seconds,s.distance_km
           FROM workout w JOIN workout_exercise we ON we.workout_id=w.id
           JOIN exercise e ON e.id=we.exercise_id JOIN workout_set s ON s.workout_exercise_id=we.id
           WHERE w.owner_id=:owner AND w.status='COMPLETED'
             AND (e.id=:id ${if (related.isEmpty()) "" else "OR e.source_id IN (:related)"})
           ORDER BY w.completed_at,w.id,we.position,s.set_number""",
        mapOf("owner" to owner, "id" to id, "related" to related)
    ) { rs, _ ->
        ExerciseEffort(rs.getObject("id", UUID::class.java), rs.getTimestamp("completed_at").toLocalDateTime().toLocalDate(),
            rs.getString("title"), rs.getLong("exercise_id"), rs.getString("name"),
            RecordedSet(Tracking.valueOf(rs.getString("tracking")), rs.getObject("reps") as Int?,
                rs.getBigDecimal("weight"), rs.getBigDecimal("assistance_kg"), rs.getString("band"),
                rs.getObject("duration_seconds") as Int?, rs.getBigDecimal("distance_km")))
    }

    fun muscleWork(owner: UUID, start: Timestamp, end: Timestamp): List<MuscleWork> = jdbc.query(
        """SELECT w.id, w.completed_at, e.id AS exercise_id, e.name, e.primary_muscles, s.tracking, count(*) AS sets
           FROM workout w JOIN workout_exercise we ON we.workout_id=w.id
           JOIN exercise e ON e.id=we.exercise_id JOIN workout_set s ON s.workout_exercise_id=we.id
           WHERE w.owner_id=:owner AND w.status='COMPLETED' AND w.completed_at>=:start AND w.completed_at<:end
             AND s.tracking<>'CARDIO' AND (s.reps>0 OR s.tracking='TIMED')
           GROUP BY w.id,e.id,s.tracking""",
        mapOf("owner" to owner, "start" to start, "end" to end)
    ) { rs, _ ->
        MuscleWork(rs.getObject("id", UUID::class.java), rs.getTimestamp("completed_at").toLocalDateTime().toLocalDate(),
            rs.getLong("exercise_id"), rs.getString("name"), rs.getString("primary_muscles"),
            rs.getInt("sets"), Tracking.valueOf(rs.getString("tracking")))
    }
}
