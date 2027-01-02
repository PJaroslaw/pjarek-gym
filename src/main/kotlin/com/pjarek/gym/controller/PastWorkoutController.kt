package com.pjarek.gym.controller

import com.pjarek.gym.model.PastExercise
import com.pjarek.gym.model.PastWorkout
import com.pjarek.gym.model.SetInput
import com.pjarek.gym.service.PastWorkoutService
import com.pjarek.gym.service.UserAccess
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.UUID
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.core.userdetails.UserDetails
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.validation.BindingResult
import org.springframework.web.bind.WebDataBinder
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.InitBinder
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestParam

@Controller
class PastWorkoutController(private val pastWorkoutService: PastWorkoutService, private val userAccess: UserAccess) {
    @InitBinder("entry")
    fun bindEntry(binder: WebDataBinder) {
        binder.setAllowedFields("dayId", "title", "completedAt", "durationMinutes",
            "exercises[*].routineItemId", "exercises[*].exerciseId", "exercises[*].name",
            "exercises[*].tracking", "exercises[*].sets[*].mode", "exercises[*].sets[*].duration",
            "exercises[*].sets[*].cardio", "exercises[*].sets[*].distance", "exercises[*].sets[*].assistance", "exercises[*].sets[*].band",
            "exercises[*].sets[*].reps", "exercises[*].sets[*].weight")
    }

    @GetMapping("/workouts/past")
    fun form(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) day: LocalDate?,
             @RequestParam(required = false) dayId: UUID?, @AuthenticationPrincipal user: UserDetails, model: Model): String {
        model.addAttribute("entry", pastWorkoutService.form(userAccess.userId(user), day, dayId))
        return render(model)
    }

    @PostMapping("/workouts/past")
    fun save(@ModelAttribute("entry") entry: PastWorkout, errors: BindingResult,
             @AuthenticationPrincipal user: UserDetails, model: Model): String {
        if (errors.hasErrors()) {
            model.addAttribute("errorMessage", "Check the date, duration and set values.")
        } else {
            try {
                val day = pastWorkoutService.save(userAccess.userId(user), entry)
                return "redirect:/history?day=$day"
            } catch (error: IllegalArgumentException) {
                model.addAttribute("errorMessage", error.message)
            }
        }
        model.addAttribute("errorTitle", "Could not save workout")
        return render(model)
    }

    private fun render(model: Model): String {
        model.addAttribute("blankExercise", PastExercise(sets = mutableListOf(SetInput())))
        model.addAttribute("latestFinish", LocalDateTime.now().truncatedTo(ChronoUnit.MINUTES))
        model.addAttribute("timeZone", ZoneId.systemDefault().id)
        return "past-workout"
    }
}
