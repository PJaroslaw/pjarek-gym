package com.pjarek.gym.repository

import com.pjarek.gym.model.ProgressSession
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
}
