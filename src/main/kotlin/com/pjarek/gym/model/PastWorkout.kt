package com.pjarek.gym.model

import java.math.BigDecimal
import java.time.LocalDateTime
import java.util.UUID
import org.springframework.format.annotation.DateTimeFormat

class PastWorkout {
    var dayId: UUID? = null
    var title: String = ""
    @field:DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    var completedAt: LocalDateTime? = null
    var durationMinutes: Int? = null
    var exercises: MutableList<PastExercise> = mutableListOf()
}

class PastExercise(
    var routineItemId: UUID? = null,
    var exerciseId: Long? = null,
    var name: String = "",
    var sets: MutableList<PastSet> = mutableListOf()
)

class PastSet(var reps: Int? = null, var weight: BigDecimal? = null)

data class RecordedSet(val reps: Int, val kilograms: BigDecimal)
