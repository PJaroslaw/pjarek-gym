package com.pjarek.gym.controller

import com.pjarek.gym.model.ProgressRange
import com.pjarek.gym.repository.ExerciseRepository
import com.pjarek.gym.service.ExerciseProgressService
import com.pjarek.gym.service.ProgressService
import com.pjarek.gym.service.UserAccess
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.core.userdetails.UserDetails
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam

@Controller
class ProgressController(
    private val progress: ProgressService,
    private val access: UserAccess,
    private val exercises: ExerciseRepository,
    private val performance: ExerciseProgressService
) {
    @GetMapping("/progress")
    fun overview(@AuthenticationPrincipal user: UserDetails, model: Model,
                 @RequestParam(defaultValue = "8") weeks: Int, @RequestParam(defaultValue = "sessions") metric: String,
                 @RequestParam(required = false) week: Int?): String {
        val range = ProgressRange(weeks)
        model.addAttribute("range", range)
        model.addAttribute("report", progress.overview(access.userId(user), range, model.getAttribute("weightUnit") as String, metric, week))
        return "progress"
    }

    @GetMapping("/progress/exercises")
    fun exercises(@AuthenticationPrincipal user: UserDetails, model: Model,
                  @RequestParam(defaultValue = "8") weeks: Int, @RequestParam(required = false) exerciseId: Long?): String {
        val range = ProgressRange(weeks)
        val owner = access.userId(user)
        model.addAttribute("range", range)
        if (exerciseId == null) {
            model.addAttribute("recent", performance.recent(owner, range))
        } else {
            val exercise = exercises.find(exerciseId)
            model.addAttribute("exercise", exercise)
            model.addAttribute("report", performance.report(owner, exercise, range, model.getAttribute("weightUnit") as String))
        }
        return "progress-exercises"
    }

    @GetMapping("/progress/muscles")
    fun muscles(@AuthenticationPrincipal user: UserDetails, model: Model, @RequestParam(defaultValue = "8") weeks: Int): String {
        val range = ProgressRange(weeks)
        model.addAttribute("range", range)
        model.addAttribute("muscles", progress.muscles(access.userId(user), range))
        return "progress-muscles"
    }
}
