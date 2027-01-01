package com.pjarek.gym.service

import com.pjarek.gym.model.DraftItem
import com.pjarek.gym.model.TrainingDraft
import com.pjarek.gym.repository.ExerciseRepository
import com.pjarek.gym.repository.RoutineRepository
import java.util.UUID
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.context.annotation.SessionScope

data class DraftSnapshot(
    val owner: UUID, val draft: TrainingDraft? = null, val pendingImport: ImportReview? = null,
    val revision: UUID = UUID.randomUUID()
)

@Service
@SessionScope
class BuilderSession {
    private var snapshot: DraftSnapshot? = null

    @Synchronized
    fun current(owner: UUID): DraftSnapshot =
        snapshot?.takeIf { it.owner == owner } ?: DraftSnapshot(owner).also { snapshot = it }

    @Synchronized
    fun update(owner: UUID, revision: UUID, change: (DraftSnapshot) -> DraftSnapshot) {
        val state = current(owner)
        require(state.revision == revision) { "This draft changed or expired. Review the latest version." }
        snapshot = change(state)
    }
}

@Service
class DraftEditor(
    private val catalog: ExerciseRepository,
    private val routines: RoutineRepository,
    private val tracking: TrackingService,
    private val rules: DraftRules
) {
    fun edit(owner: UUID, draft: TrainingDraft, dayIndex: Int, position: Int, replacement: Long?,
             fields: PlanInput): TrainingDraft {
        val day = requireNotNull(draft.days.getOrNull(dayIndex))
        val old = requireNotNull(day.items.getOrNull(position))
        val item = if (replacement == null) {
            old.copy(locked = !old.locked)
        } else {
            val plan = fields.plan(tracking.default(owner, replacement))
            DraftItem(replacement, catalog.find(replacement)["name"].toString(), plan, old.locked)
        }
        val items = day.items.toMutableList().apply { set(position, item) }
        val updated = day.copy(items = items)
        val spec = draft.brief.sessions.getOrNull(dayIndex)
        val named = if (replacement == null || spec == null) updated else updated.withTrainingTitle(spec) {
            catalog.find(it)["primary_muscles"].toString().terms().toSet()
        }
        val days = draft.days.toMutableList().apply { set(dayIndex, named) }
        return draft.copy(days = days).also(rules::validate)
    }

    @Transactional
    fun save(owner: UUID, draft: TrainingDraft): UUID {
        rules.validate(draft)
        val id = routines.create(owner, draft.brief.name)
        draft.days.forEach { day ->
            val dayId = routines.addDay(id, day.name)
            day.items.forEach { routines.addItem(dayId, it.id, it.plan) }
        }
        return id
    }

    fun view(item: DraftItem): Map<String, Any?> = with(item.plan) {
        mapOf("id" to item.id, "name" to item.name, "locked" to item.locked,
            "tracking" to tracking.name, "suggestion" to tracking.name,
            "planned_sets" to sets, "min_reps" to minReps, "max_reps" to maxReps,
            "target_seconds" to targetSeconds, "rest_seconds" to rest).withPlanLabel()
    }
}
