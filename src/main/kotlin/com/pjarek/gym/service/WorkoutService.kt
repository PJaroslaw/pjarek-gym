package com.pjarek.gym.service

import com.pjarek.gym.model.LoggedSet
import com.pjarek.gym.model.SetInput
import com.pjarek.gym.model.Tracking
import com.pjarek.gym.model.WorkoutPage
import com.pjarek.gym.model.clockLabel
import com.pjarek.gym.repository.WorkoutRepository
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class WorkoutService(
    private val workoutRepository: WorkoutRepository,
    private val trackingService: TrackingService,
    private val accountService: AccountService,
    private val userAccess: UserAccess
) {
    @Transactional
    fun startAdHoc(owner: UUID, exerciseId: Long?): Pair<UUID, UUID?> {
        val workout = workoutRepository.createAdHoc(owner)
        return workout to exerciseId?.let { addExercise(workout, owner, it) }
    }

    fun page(id: UUID, owner: UUID, exercise: UUID?, restSeconds: Int?, restStartedAt: Long?): WorkoutPage {
        userAccess.ownedWorkout(id, owner)
        val workout = workoutRepository.find(id)
        val items = workoutRepository.items(id).map { it.withPlanLabel() }
        val unit = accountService.account(owner).weightUnit
        val completed = workout["status"] == "COMPLETED"
        val sessionSets = if (completed) workoutRepository.sessionSets(id).map { it.withMeasurements(unit) } else emptyList()
        val requestedCurrent = exercise?.let { requested -> items.firstOrNull { it["id"] == requested } }
        require(exercise == null || requestedCurrent != null) { "Exercise not found in this workout." }
        val current = requestedCurrent
            ?: items.firstOrNull {
                (it["planned_sets"] as Number).toInt() == 0 ||
                    (it["completed_sets"] as Number).toInt() < (it["planned_sets"] as Number).toInt()
            }
            ?: items.lastOrNull()
        val currentIndex = current?.let { items.indexOf(it) } ?: -1
        val storedSets = current?.let { workoutRepository.storedSets(it["id"] as UUID) }.orEmpty()
        val previousSets = current?.let { workoutRepository.previousSets(owner, it["exercise_id"] as Long) }.orEmpty()
        val sets = storedSets.map { it.withMeasurements(unit) }
        val previousDisplaySets = previousSets.map { it.withMeasurements(unit) }
        val next = if (current == null) SetInput() else nextSet(current, sets, previousDisplaySets)
        return WorkoutPage(
            workout, restRemainingMillis(restSeconds, restStartedAt), items,
            if (completed) workoutRepository.sessionVolume(id) else null, sessionSets,
            current, currentIndex + 1, items.getOrNull(currentIndex - 1)?.get("id") as? UUID,
            items.getOrNull(currentIndex + 1)?.get("id") as? UUID,
            sets, previousDisplaySets, next
        )
    }

    private fun nextSet(item: Map<String, Any?>, sets: List<Map<String, Any?>>, previous: List<Map<String, Any?>>): SetInput {
        val tracking = Tracking.valueOf(item["tracking"] as String)
        val last = (sets.lastOrNull()?.get("input") as SetInput?)?.mode
        val mode = if (tracking.bodyweight && last != null) last else tracking
        val prior = (previous + sets).lastOrNull { it["tracking"] == mode.name }?.get("input") as SetInput?
        val reps = if (!tracking.timed && (item["planned_sets"] as Int) > 0) item["max_reps"] as Int? else null
        val time = if (tracking.timed) (item["target_seconds"] as Int?)?.let(::clockLabel) else null
        return SetInput(reps, prior?.weight ?: if (mode == Tracking.WEIGHTED) BigDecimal.ZERO else null,
            mode, prior?.assistance, prior?.band, time)
    }

    @Transactional
    fun replaceExercise(id: UUID, owner: UUID, itemId: UUID, currentExerciseId: Long, exerciseId: Long) {
        userAccess.ownedWorkout(id, owner)
        userAccess.requireActive(id)
        require(currentExerciseId != exerciseId) { "Choose a different exercise." }
        val current = workoutRepository.itemTracking(id, itemId, currentExerciseId)
        val replacement = trackingService.default(owner, exerciseId)
        val keepPlan = current == replacement || (!current.timed && !replacement.timed)
        require(workoutRepository.replaceExercise(id, itemId, exerciseId, replacement, keepPlan) == 1) {
            "Replace the exercise before logging sets."
        }
    }

    @Transactional
    fun changeTracking(id: UUID, owner: UUID, itemId: UUID, tracking: Tracking, currentExerciseId: Long?) {
        userAccess.ownedWorkout(id, owner)
        userAccess.requireActive(id)
        workoutRepository.itemTracking(id, itemId, currentExerciseId)
        require(workoutRepository.changeTracking(id, itemId, tracking) == 1) { "Change tracking before logging sets." }
    }

    @Transactional
    fun addExercise(id: UUID, owner: UUID, exerciseId: Long): UUID {
        userAccess.ownedWorkout(id, owner); userAccess.requireActive(id)
        return workoutRepository.addExercise(id, exerciseId, trackingService.default(owner, exerciseId))
            ?: throw IllegalArgumentException("Choose an exercise from the list.")
    }

    @Transactional
    fun logSet(id: UUID, owner: UUID, itemId: UUID, input: SetInput, currentExerciseId: Long?): LoggedSet {
        userAccess.ownedWorkout(id, owner); userAccess.requireActive(id)
        val unit = accountService.account(owner).weightUnit
        val tracking = workoutRepository.itemTracking(id, itemId, currentExerciseId)
        val restSeconds = if (tracking == Tracking.CARDIO) 0 else workoutRepository.restSeconds(id, itemId)
        workoutRepository.insertSet(itemId, input.record(tracking, unit))
        return LoggedSet(itemId, restSeconds, Instant.now().toEpochMilli())
    }

    @Transactional
    fun editSet(id: UUID, owner: UUID, setId: UUID, input: SetInput): UUID {
        userAccess.ownedWorkout(id, owner); userAccess.requireActive(id)
        val unit = accountService.account(owner).weightUnit
        val itemId = workoutRepository.setItem(id, setId) ?: throw IllegalArgumentException("Set not found in this workout.")
        workoutRepository.editSet(setId, input.record(workoutRepository.itemTracking(id, itemId), unit))
        return itemId
    }

    @Transactional
    fun deleteSet(id: UUID, owner: UUID, setId: UUID): UUID {
        userAccess.ownedWorkout(id, owner); userAccess.requireActive(id)
        val itemId = workoutRepository.setItem(id, setId) ?: throw IllegalArgumentException("Set not found in this workout.")
        workoutRepository.deleteSet(setId, itemId)
        return itemId
    }

    fun finish(id: UUID, owner: UUID) {
        userAccess.ownedWorkout(id, owner)
        require(workoutRepository.finish(id) == 1) { "This workout is already finished." }
    }

    @Transactional
    fun pause(id: UUID, owner: UUID) {
        userAccess.ownedWorkout(id, owner)
        require(workoutRepository.pause(id) == 1) { "This workout is not running." }
        workoutRepository.event(id, "PAUSED")
    }

    @Transactional
    fun resume(id: UUID, owner: UUID) {
        userAccess.ownedWorkout(id, owner)
        require(workoutRepository.resume(id) == 1) { "This workout is not paused." }
        workoutRepository.event(id, "RESUMED")
    }

    fun delete(id: UUID, owner: UUID) {
        userAccess.ownedWorkout(id, owner)
        workoutRepository.delete(id)
    }

    private fun restRemainingMillis(restSeconds: Int?, restStartedAt: Long?): Long {
        if (restSeconds == null || restSeconds !in 1..900 || restStartedAt == null || restStartedAt <= 0) return 0
        val durationMillis = restSeconds * 1000L
        val now = Instant.now().toEpochMilli()
        val elapsedMillis = if (restStartedAt < now) (now - restStartedAt).coerceAtMost(durationMillis) else 0
        return durationMillis - elapsedMillis
    }
}
