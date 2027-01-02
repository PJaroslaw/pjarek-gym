package com.pjarek.gym.model

import java.time.LocalDate
import java.util.UUID

data class MuscleWork(
    val workout: UUID, val day: LocalDate, val exerciseId: Long,
    val name: String, val primary: String, val sets: Int, val tracking: Tracking
)

data class MuscleExercise(val id: Long, val name: String, val modes: String, val sets: Int)
data class MuscleWeek(val date: String, val sets: Int)
data class MuscleProgress(
    val name: String, val sets: Int, val sessions: Int, val days: Int, val lastTrained: String,
    val weeks: List<MuscleWeek>, val exercises: List<MuscleExercise>
)
