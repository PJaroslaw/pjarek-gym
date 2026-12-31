package com.pjarek.gym.controller

import com.pjarek.gym.service.PlanInput
import com.pjarek.gym.service.RoutinePlanner
import com.pjarek.gym.service.RoutineService
import com.pjarek.gym.service.UserAccess
import jakarta.servlet.http.HttpServletResponse
import java.util.UUID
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
class RoutineController(private val routineService: RoutineService, private val userAccess: UserAccess,
                        private val planner: RoutinePlanner) {
    @ModelAttribute("planningEnabled")
    fun planningEnabled() = planner.enabled

    @GetMapping("/routines")
    fun routines(@AuthenticationPrincipal user: UserDetails, model: Model): String {
        model.addAttribute("routines", routineService.list(userAccess.userId(user)))
        return "routines"
    }

    @PostMapping("/routines")
    fun createRoutine(@AuthenticationPrincipal user: UserDetails, @RequestParam(required = false) name: String?, model: Model, response: HttpServletResponse): String {
        val owner = userAccess.userId(user)
        val routineName = name?.trim().orEmpty()
        if (routineName.isBlank() || routineName.length > 160) {
            model.addAttribute("routines", routineService.list(owner))
            model.addAttribute("formError", if (routineName.isBlank()) "Enter a name for your routine." else "Routine names can be up to 160 characters.")
            model.addAttribute("routineName", name.orEmpty())
            response.status = HttpServletResponse.SC_BAD_REQUEST
            return "routines"
        }
        return "redirect:/routines/${routineService.create(owner, name)}"
    }

    @GetMapping("/routines/{id}")
    fun routine(@PathVariable id: UUID, @AuthenticationPrincipal user: UserDetails, model: Model): String {
        val detail = routineService.detail(id, userAccess.userId(user))
        model.addAttribute("routine", detail.routine)
        model.addAttribute("days", detail.days)
        model.addAttribute("items", detail.items)
        return "routine-detail"
    }

    @PostMapping("/routines/{id}/days")
    fun addDay(@PathVariable id: UUID, @AuthenticationPrincipal user: UserDetails, @RequestParam(defaultValue = "") name: String): String {
        routineService.addDay(id, userAccess.userId(user), name)
        return "redirect:/routines/$id"
    }

    @PostMapping("/routines/{id}/days/{dayId}/rename")
    fun renameDay(@PathVariable id: UUID, @PathVariable dayId: UUID, @AuthenticationPrincipal user: UserDetails, @RequestParam name: String): String {
        routineService.renameDay(id, dayId, userAccess.userId(user), name)
        return "redirect:/routines/$id"
    }

    @PostMapping("/routines/{id}/days/{dayId}/delete")
    fun deleteDay(@PathVariable id: UUID, @PathVariable dayId: UUID, @AuthenticationPrincipal user: UserDetails): String {
        routineService.deleteDay(id, dayId, userAccess.userId(user))
        return "redirect:/routines/$id"
    }

    @PostMapping("/routines/{id}/rename")
    fun renameRoutine(@PathVariable id: UUID, @AuthenticationPrincipal user: UserDetails, @RequestParam name: String): String {
        routineService.rename(id, userAccess.userId(user), name)
        return "redirect:/routines/$id"
    }

    @PostMapping("/routines/{id}/delete")
    fun deleteRoutine(@PathVariable id: UUID, @AuthenticationPrincipal user: UserDetails): String {
        routineService.delete(id, userAccess.userId(user))
        return "redirect:/routines"
    }

    @PostMapping("/routines/{id}/items/{itemId}/delete")
    fun deleteRoutineItem(@PathVariable id: UUID, @PathVariable itemId: UUID, @AuthenticationPrincipal user: UserDetails): String {
        routineService.deleteItem(id, itemId, userAccess.userId(user))
        return "redirect:/routines/$id"
    }

    @PostMapping("/routines/{id}/items/{itemId}/edit")
    fun editRoutineItem(@PathVariable id: UUID, @PathVariable itemId: UUID, @AuthenticationPrincipal user: UserDetails,
                        @RequestParam exerciseId: Long, @ModelAttribute fields: PlanInput, errors: BindingResult): String {
        require(!errors.hasErrors())
        routineService.editItem(id, itemId, userAccess.userId(user), exerciseId, fields)
        return "redirect:/routines/$id"
    }

    @PostMapping("/routines/{id}/items")
    fun addRoutineItem(@PathVariable id: UUID, @AuthenticationPrincipal user: UserDetails,
                       @RequestParam dayId: UUID, @RequestParam exerciseId: Long,
                       @ModelAttribute fields: PlanInput, errors: BindingResult): String {
        require(!errors.hasErrors())
        routineService.addItem(id, dayId, userAccess.userId(user), exerciseId, fields)
        return "redirect:/routines/$id"
    }

    @PostMapping("/routines/{routineId}/days/{dayId}/start")
    fun startRoutine(@PathVariable routineId: UUID, @PathVariable dayId: UUID, @AuthenticationPrincipal user: UserDetails): String =
        "redirect:/workouts/${routineService.start(routineId, dayId, userAccess.userId(user))}"
}
