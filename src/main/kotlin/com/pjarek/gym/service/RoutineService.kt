package com.pjarek.gym.service

import com.pjarek.gym.model.ExercisePlan
import com.pjarek.gym.model.RoutineDetail
import com.pjarek.gym.model.Tracking
import com.pjarek.gym.model.durationSeconds
import com.pjarek.gym.repository.RoutineRepository
import com.pjarek.gym.repository.WorkoutRepository
import java.util.UUID
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class RoutineService(
    private val routineRepository: RoutineRepository,
    private val trackingService: TrackingService,
    private val workoutRepository: WorkoutRepository,
    private val userAccess: UserAccess
) {
    fun list(owner: UUID): List<Map<String, Any?>> = routineRepository.list(owner)

    fun create(owner: UUID, name: String?): UUID {
        val routineName = name?.trim().orEmpty()
        require(routineName.isNotBlank() && routineName.length <= 160) { "Enter a name for your routine." }
        return routineRepository.create(owner, routineName)
    }

    fun detail(id: UUID, owner: UUID): RoutineDetail {
        userAccess.ownedRoutine(id, owner)
        return RoutineDetail(routineRepository.find(id), routineRepository.days(id),
            trackingService.suggestions(owner, routineRepository.items(id)).map { it.withPlanLabel() })
    }

    fun addDay(id: UUID, owner: UUID, name: String) {
        userAccess.ownedRoutine(id, owner)
        validateDayName(name)
        routineRepository.addDay(id, name.trim())
    }

    fun renameDay(id: UUID, dayId: UUID, owner: UUID, name: String) {
        userAccess.ownedRoutine(id, owner); userAccess.ownedDay(dayId, id)
        validateDayName(name)
        routineRepository.renameDay(id, dayId, name.trim())
    }

    @Transactional
    fun deleteDay(id: UUID, dayId: UUID, owner: UUID) {
        userAccess.ownedRoutine(id, owner); userAccess.ownedDay(dayId, id)
        routineRepository.deleteDay(id, dayId)
    }

    fun rename(id: UUID, owner: UUID, name: String) {
        userAccess.ownedRoutine(id, owner)
        require(name.isNotBlank() && name.length <= 160)
        routineRepository.rename(id, name.trim())
    }

    fun delete(id: UUID, owner: UUID) {
        userAccess.ownedRoutine(id, owner)
        routineRepository.delete(id)
    }

    fun deleteItem(id: UUID, itemId: UUID, owner: UUID) {
        userAccess.ownedRoutine(id, owner)
        routineRepository.deleteItem(id, itemId)
    }

    fun editItem(id: UUID, itemId: UUID, owner: UUID, exerciseId: Long, fields: PlanInput) {
        userAccess.ownedRoutine(id, owner)
        val plan = fields.plan(trackingService.default(owner, exerciseId))
        require(routineRepository.editItem(id, itemId, exerciseId, plan) == 1) { "Exercise not found in this routine." }
    }

    fun addItem(id: UUID, dayId: UUID, owner: UUID, exerciseId: Long, fields: PlanInput) {
        userAccess.ownedRoutine(id, owner)
        userAccess.ownedDay(dayId, id)
        routineRepository.addItem(dayId, exerciseId, fields.plan(trackingService.default(owner, exerciseId)))
    }

    @Transactional
    fun start(id: UUID, dayId: UUID, owner: UUID): UUID {
        userAccess.ownedRoutine(id, owner); userAccess.ownedDay(dayId, id)
        return workoutRepository.createFromRoutine(owner, dayId, routineRepository.dayName(dayId))
    }

    private fun validateDayName(name: String) {
        require(name.isNotBlank() && name.trim().length <= 120) { "Enter a day name up to 120 characters." }
    }
}

class PlanInput {
    var tracking: Tracking? = null
    var sets = 3
    var minReps = 8
    var maxReps = 12
    var rest = 90
    var target: String? = null

    fun plan(default: Tracking): ExercisePlan {
        val type = tracking ?: default
        if (type == Tracking.CARDIO) return ExercisePlan(type, 1, null, null, durationSeconds(target), 0)
        require(sets in 1..20 && rest in 0..900)
        if (type.timed) return ExercisePlan(type, sets, null, null, durationSeconds(target), rest)
        require(minReps in 1..1000 && maxReps in minReps..1000)
        return ExercisePlan(type, sets, minReps, maxReps, null, rest)
    }
}
