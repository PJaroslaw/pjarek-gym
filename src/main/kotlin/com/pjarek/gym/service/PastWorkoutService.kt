package com.pjarek.gym.service

import com.pjarek.gym.model.PastExercise
import com.pjarek.gym.model.PastWorkout
import com.pjarek.gym.model.SetInput
import com.pjarek.gym.model.Tracking
import com.pjarek.gym.model.clockLabel
import com.pjarek.gym.repository.RoutineRepository
import com.pjarek.gym.repository.WorkoutRepository
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.util.UUID
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class PastWorkoutService(
    private val workoutRepository: WorkoutRepository,
    private val trackingService: TrackingService,
    private val routineRepository: RoutineRepository,
    private val accountService: AccountService,
    private val userAccess: UserAccess
) {
    fun form(owner: UUID, day: LocalDate?, dayId: UUID?): PastWorkout {
        val now = LocalDateTime.now().truncatedTo(ChronoUnit.MINUTES)
        val date = day ?: now.toLocalDate()
        require(date.year in 1..9999 && date <= now.toLocalDate()) { "Choose today or an earlier day." }
        val entry = PastWorkout()
        entry.dayId = dayId
        entry.title = dayId?.let { userAccess.ownedDayName(it, owner) } ?: "Ad hoc workout"
        entry.completedAt = date.atTime(now.toLocalTime())
        if (dayId != null) {
            routineRepository.dayItems(dayId).forEach { item ->
                entry.exercises.add(PastExercise(
                    item["id"] as UUID, item["exercise_id"] as Long, item["exercise_name"] as String,
                    MutableList(item["planned_sets"] as Int) {
                        SetInput(reps = item["max_reps"] as Int?, duration = (item["target_seconds"] as Int?)?.let(::clockLabel))
                    }, Tracking.valueOf(item["tracking"] as String)
                ))
            }
        }
        if (entry.exercises.isEmpty()) entry.exercises.add(PastExercise(sets = mutableListOf(SetInput())))
        return entry
    }

    @Transactional
    fun save(owner: UUID, entry: PastWorkout): LocalDate {
        entry.dayId?.let { userAccess.ownedDayName(it, owner) }
        val title = entry.title.trim()
        require(title.isNotEmpty() && title.length <= 160) { "Enter a workout name up to 160 characters." }
        val end = pastWorkoutFinish(entry.completedAt, ZoneId.systemDefault(), Instant.now())
        val minutes = requireNotNull(entry.durationMinutes) { "Enter the duration in minutes." }
        require(minutes in 1..Int.MAX_VALUE / 60) { "Enter a positive duration in minutes." }
        require(entry.exercises.isNotEmpty()) { "Add at least one exercise." }
        val unit = accountService.account(owner).weightUnit
        val workout = workoutRepository.createCompleted(owner, entry.dayId, title, end.toInstant(), minutes * 60)
        entry.exercises.forEachIndexed { index, exercise ->
            val exerciseId = requireNotNull(exercise.exerciseId) { "Choose an exercise from the library." }
            val planned = exercise.routineItemId
            val item = if (planned == null) {
                val tracking = exercise.tracking ?: trackingService.default(owner, exerciseId)
                workoutRepository.addExercise(workout, exerciseId, tracking)
            } else {
                workoutRepository.addPlannedExercise(workout, planned, exerciseId, index + 1)
            }
            requireNotNull(item) { "An exercise is no longer available. Remove it or choose another." }
            val tracking = exercise.tracking ?: workoutRepository.itemTracking(workout, item, exerciseId)
            if (planned != null) require(workoutRepository.changeTracking(workout, item, tracking) == 1)
            require(exercise.sets.isNotEmpty()) { "Enter at least one set for each exercise." }
            val sets = exercise.sets.map { it.record(tracking, unit) }
            workoutRepository.insertPastSets(item, sets, end.toInstant())
        }
        return end.toLocalDate()
    }
}

internal fun pastWorkoutFinish(completedAt: LocalDateTime?, zone: ZoneId, now: Instant): ZonedDateTime {
    val local = requireNotNull(completedAt) { "Enter the finish date and time." }
    val end = local.atZone(zone)
    require(local.year in 1..9999 && end.toLocalDateTime() == local && !end.toInstant().isAfter(now)) {
        "Choose a valid finish time that is not in the future."
    }
    return end
}
