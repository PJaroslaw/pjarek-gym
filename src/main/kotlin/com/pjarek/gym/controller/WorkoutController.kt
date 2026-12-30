package com.pjarek.gym.controller

import com.pjarek.gym.model.SetInput
import com.pjarek.gym.model.Tracking
import com.pjarek.gym.service.UserAccess
import com.pjarek.gym.service.WorkoutService
import java.time.LocalDate
import java.util.UUID
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.core.userdetails.UserDetails
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.validation.BindingResult
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestParam

@Controller
class WorkoutController(private val workoutService: WorkoutService, private val userAccess: UserAccess) {
    @PostMapping("/workouts/ad-hoc")
    fun startAdHoc(@AuthenticationPrincipal user: UserDetails, @RequestParam(required = false) exerciseId: Long?): String {
        val (workout, item) = workoutService.startAdHoc(userAccess.userId(user), exerciseId)
        return if (item == null) "redirect:/workouts/$workout" else "redirect:/workouts/$workout?exercise=$item"
    }

    @GetMapping("/workouts/{id}")
    fun workout(@PathVariable id: UUID, @RequestParam(required = false) exercise: UUID?,
                @RequestParam(required = false) restSeconds: Int?, @RequestParam(required = false) restStartedAt: Long?,
                @AuthenticationPrincipal user: UserDetails, model: Model): String {
        val page = workoutService.page(id, userAccess.userId(user), exercise, restSeconds, restStartedAt)
        model.addAttribute("restRemainingMillis", page.restRemainingMillis)
        model.addAttribute("workout", page.workout)
        model.addAttribute("workoutElapsedSeconds", page.workout["displayed_elapsed_seconds"])
        if (page.workout["status"] == "COMPLETED") {
            model.addAttribute("sessionExercises", page.items)
            model.addAttribute("sessionVolume", page.sessionVolume)
            model.addAttribute("sessionSets", page.sessionSets)
        }
        model.addAttribute("currentItem", page.currentItem)
        model.addAttribute("exerciseNumber", page.exerciseNumber)
        model.addAttribute("exerciseCount", page.items.size)
        model.addAttribute("previousExerciseId", page.previousExerciseId)
        model.addAttribute("nextExerciseId", page.nextExerciseId)
        model.addAttribute("sets", page.sets)
        model.addAttribute("previousSets", page.previousSets)
        model.addAttribute("nextSet", page.nextSet)
        return "workout"
    }

    @PostMapping("/workouts/{id}/exercises")
    fun addWorkoutExercise(@PathVariable id: UUID, @AuthenticationPrincipal user: UserDetails, @RequestParam exerciseId: Long): String =
        "redirect:/workouts/$id?exercise=${workoutService.addExercise(id, userAccess.userId(user), exerciseId)}"

    @PostMapping("/workouts/{id}/exercises/{itemId}/replace")
    fun replaceExercise(@PathVariable id: UUID, @PathVariable itemId: UUID, @AuthenticationPrincipal user: UserDetails,
                        @RequestParam currentExerciseId: Long, @RequestParam exerciseId: Long): String {
        workoutService.replaceExercise(id, userAccess.userId(user), itemId, currentExerciseId, exerciseId)
        return workoutRedirect(id, itemId)
    }

    @PostMapping("/workouts/{id}/tracking")
    fun changeTracking(@PathVariable id: UUID, @AuthenticationPrincipal user: UserDetails,
                       @RequestParam itemId: UUID, @RequestParam tracking: Tracking,
                       @RequestParam(required = false) currentExerciseId: Long?): String {
        workoutService.changeTracking(id, userAccess.userId(user), itemId, tracking, currentExerciseId)
        return workoutRedirect(id, itemId)
    }

    @PostMapping("/workouts/{id}/sets")
    fun logSet(@PathVariable id: UUID, @AuthenticationPrincipal user: UserDetails, @RequestParam itemId: UUID,
               @RequestParam(required = false) currentExerciseId: Long?,
               @ModelAttribute input: SetInput, errors: BindingResult): String {
        require(!errors.hasErrors())
        val logged = workoutService.logSet(id, userAccess.userId(user), itemId, input, currentExerciseId)
        if (logged.restSeconds == 0) return workoutRedirect(id, itemId)
        return "redirect:/workouts/$id?exercise=${logged.itemId}&restSeconds=${logged.restSeconds}&restStartedAt=${logged.restStartedAt}"
    }

    @PostMapping("/workouts/{id}/sets/{setId}/edit")
    fun editWorkoutSet(@PathVariable id: UUID, @PathVariable setId: UUID, @AuthenticationPrincipal user: UserDetails,
                       @ModelAttribute input: SetInput, errors: BindingResult): String {
        require(!errors.hasErrors())
        return workoutRedirect(id, workoutService.editSet(id, userAccess.userId(user), setId, input))
    }

    @PostMapping("/workouts/{id}/sets/{setId}/delete")
    fun deleteWorkoutSet(@PathVariable id: UUID, @PathVariable setId: UUID, @AuthenticationPrincipal user: UserDetails): String =
        "redirect:/workouts/$id?exercise=${workoutService.deleteSet(id, userAccess.userId(user), setId)}"

    @PostMapping("/workouts/{id}/finish")
    fun finishWorkout(@PathVariable id: UUID, @AuthenticationPrincipal user: UserDetails): String {
        workoutService.finish(id, userAccess.userId(user))
        return "redirect:/"
    }

    @PostMapping("/workouts/{id}/pause")
    fun pause(@PathVariable id: UUID, @AuthenticationPrincipal user: UserDetails, @RequestParam(required = false) exercise: UUID?): String {
        workoutService.pause(id, userAccess.userId(user))
        return workoutRedirect(id, exercise)
    }

    @PostMapping("/workouts/{id}/resume")
    fun resume(@PathVariable id: UUID, @AuthenticationPrincipal user: UserDetails, @RequestParam(required = false) exercise: UUID?): String {
        workoutService.resume(id, userAccess.userId(user))
        return workoutRedirect(id, exercise)
    }

    @PostMapping("/workouts/{id}/delete")
    fun deleteWorkout(@PathVariable id: UUID, @RequestParam returnTo: String,
                      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) day: LocalDate?,
                      @AuthenticationPrincipal user: UserDetails): String {
        val destination = when (returnTo) {
            "overview" -> "redirect:/"
            "history" -> if (day == null) "redirect:/history" else "redirect:/history?day=$day"
            else -> throw IllegalArgumentException("Unknown workout deletion destination")
        }
        workoutService.delete(id, userAccess.userId(user))
        return destination
    }

    private fun workoutRedirect(id: UUID, exercise: UUID?): String =
        if (exercise == null) "redirect:/workouts/$id" else "redirect:/workouts/$id?exercise=$exercise"
}
