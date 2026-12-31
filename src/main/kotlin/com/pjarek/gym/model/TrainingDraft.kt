package com.pjarek.gym.model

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
    val personalize: Boolean = false
) {
    init {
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

data class DraftItem(val id: Long, val name: String, val plan: ExercisePlan, val locked: Boolean = false) {
    val seconds: Long get() = (plan.targetSeconds?.toLong() ?: (plan.maxReps!! * 4L)) * plan.sets +
        (plan.sets - 1L) * plan.rest
}

data class DraftDay(val name: String, val items: List<DraftItem>) {
    val minutes: Long get() = (items.sumOf { it.seconds } + 30L * (items.size - 1) + 59) / 60
}

data class TrainingDraft(
    val brief: TrainingBrief,
    val days: List<DraftDay>,
    val refinements: List<String> = emptyList()
)
