package com.pjarek.gym.model

data class SessionSpec(
    val focus: String,
    val minutes: Int,
    val minimum: Int = 0,
    val required: String = "",
    val kind: String = "training",
    val suggestedFocus: Boolean = false
) {
    val cardio get() = kind == "cardio"

    init {
        require(kind in setOf("training", "strength", "cardio") && focus.length <= 80) { "Check the session type and focus." }
        require(minutes in 5..180 && (minimum == 0 || minimum in 5..minutes)) {
            "Use 5–180 minutes. The minimum cannot exceed the maximum."
        }
        require(required.length <= 200 && required.split(',').size <= 10) { "Use up to 10 movements per session." }
        require(!cardio || (required.isNotBlank() && ',' !in required)) { "Choose one cardio activity, such as treadmill." }
    }
}

data class TrainingBrief(
    val request: String,
    val name: String,
    val days: Int,
    val minutes: Int,
    val count: Int,
    val equipment: String,
    val exclude: String,
    val include: String,
    val unique: Boolean,
    val personalize: Boolean = false,
    val minVisits: Int = days,
    val maxVisits: Int = days,
    val sessions: List<SessionSpec> = emptyList()
) {
    fun session(index: Int) = sessions.getOrNull(index) ?: SessionSpec("", minutes)

    init {
        require(minVisits in 1..7 && maxVisits in minVisits..7) { "Check the range of weekly visits (1–7)." }
        require(sessions.isEmpty() || sessions.size == days) { "Check the number of sessions." }
        require(request.isNotBlank() && request.length <= 1500 && name.isNotBlank() && name.length <= 160) {
            "Enter a training goal and a short routine name."
        }
        require(days in 1..7 && minutes in 5..180 && count in 0..10) {
            "Choose 1–7 days, 5–180 minutes and up to 10 exercises per day."
        }
        require(listOf(equipment, exclude, include).all { it.length <= 200 && it.split(',').size <= 12 }) {
            "Use at most 12 terms and 200 characters per list."
        }
    }
}

private val perSide = Regex("""\b(?:one|single)[ -](?:arm|leg)\b|\bunilateral\b""", RegexOption.IGNORE_CASE)

data class DraftItem(val id: Long, val name: String, val plan: ExercisePlan, val locked: Boolean = false) {
    val seconds: Long get() {
        val work = plan.targetSeconds?.toLong() ?: (plan.maxReps!! * if (perSide.containsMatchIn(name)) 8L else 4L)
        return work * plan.sets + (plan.sets - 1L) * plan.rest
    }
}

data class DraftDay(val name: String, val items: List<DraftItem>) {
    private val floorSession get() = items.all { it.plan.tracking == Tracking.BODYWEIGHT || it.plan.tracking == Tracking.TIMED }
    val warmupMinutes: Int get() = when {
        items.firstOrNull()?.plan?.tracking == Tracking.CARDIO -> 0
        floorSession && items.any { !it.plan.tracking.timed } -> 3
        else -> 2 * items.count { !it.plan.tracking.timed }.coerceAtMost(5)
    }
    val transitionSeconds: Int get() = if (floorSession || items.all { it.plan.tracking.timed }) 30 else 120
    val seconds: Long get() = items.sumOf { it.seconds } + 60L * warmupMinutes +
        transitionSeconds * (items.size - 1).coerceAtLeast(0)
    val minutes: Long get() = (seconds + 59) / 60
}

data class TrainingDraft(
    val brief: TrainingBrief,
    val days: List<DraftDay>,
    val refinements: List<String> = emptyList()
)
