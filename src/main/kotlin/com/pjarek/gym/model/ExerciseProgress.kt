package com.pjarek.gym.model

import java.time.LocalDate
import java.util.UUID

data class RecentExercise(val id: Long, val name: String, val date: String, val workouts: Int)

data class ExerciseEffort(
    val workout: UUID, val day: LocalDate, val title: String, val exerciseId: Long,
    val name: String, val set: RecordedSet
)

data class TrendPoint(val workout: UUID, val date: String, val label: String, val x: Double, val y: Double)

data class ExerciseTrend(
    val name: String, val metric: String, val mode: Tracking,
    val points: List<TrendPoint>, val record: String, val recordDate: String, val recordWorkout: UUID
) {
    val path = points.joinToString(" ") { "${it.x},${it.y}" }
}

data class SetLine(val name: String, val mode: Tracking, val result: String)
data class ExerciseLog(val workout: UUID, val title: String, val date: String, val sets: List<SetLine>)
data class ExerciseProgress(val name: String, val trends: List<ExerciseTrend>, val history: List<ExerciseLog>)
