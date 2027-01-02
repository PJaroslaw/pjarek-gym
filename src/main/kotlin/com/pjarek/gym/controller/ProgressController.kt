package com.pjarek.gym.controller

import com.pjarek.gym.model.ProgressRange
import com.pjarek.gym.service.ProgressService
import com.pjarek.gym.service.UserAccess
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.core.userdetails.UserDetails
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam

@Controller
class ProgressController(private val progress: ProgressService, private val access: UserAccess) {
    @GetMapping("/progress")
    fun overview(@AuthenticationPrincipal user: UserDetails, model: Model,
                 @RequestParam(defaultValue = "8") weeks: Int, @RequestParam(defaultValue = "time") metric: String,
                 @RequestParam(required = false) week: Int?): String {
        val range = ProgressRange(weeks)
        model.addAttribute("range", range)
        model.addAttribute("report", progress.overview(access.userId(user), range, model.getAttribute("weightUnit") as String, metric, week))
        return "progress"
    }
}
