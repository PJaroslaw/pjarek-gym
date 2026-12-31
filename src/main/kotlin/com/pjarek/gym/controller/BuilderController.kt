package com.pjarek.gym.controller

import com.pjarek.gym.model.TrainingBrief
import com.pjarek.gym.model.TrainingDraft
import com.pjarek.gym.service.BuilderSession
import com.pjarek.gym.service.DraftEditor
import com.pjarek.gym.service.PlanInput
import com.pjarek.gym.service.PlanningFailure
import com.pjarek.gym.service.RoutineImport
import com.pjarek.gym.service.RoutinePlanner
import com.pjarek.gym.service.UserAccess
import java.util.UUID
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.core.userdetails.UserDetails
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.validation.BindingResult
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.multipart.MultipartFile
import org.springframework.web.server.ResponseStatusException
import org.springframework.web.servlet.mvc.support.RedirectAttributes

@Controller
class BuilderController(
    private val session: BuilderSession,
    private val access: UserAccess,
    private val planner: RoutinePlanner,
    private val importer: RoutineImport,
    private val editor: DraftEditor
) {
    private fun owner(user: UserDetails): UUID {
        if (!planner.enabled) throw ResponseStatusException(HttpStatus.NOT_FOUND)
        return access.userId(user)
    }

    @GetMapping("/routines/builder")
    fun builder(@AuthenticationPrincipal user: UserDetails, model: Model): String {
        val state = session.current(owner(user))
        val draft = state.draft
        model.addAttribute("provider", importer.provider)
        model.addAttribute("images", importer.supportsImages)
        model.addAttribute("revision", state.revision)
        model.addAttribute("brief", draft?.brief)
        model.addAttribute("days", draft?.days.orEmpty().map { day ->
            mapOf("name" to day.name, "minutes" to day.minutes, "items" to day.items.map(editor::view))
        })
        return "builder"
    }

    @PostMapping("/routines/builder")
    fun change(@AuthenticationPrincipal user: UserDetails, @RequestParam revision: UUID, @RequestParam action: String,
               @RequestParam params: Map<String, String>, @ModelAttribute fields: PlanInput, errors: BindingResult,
               @RequestParam(required = false) source: MultipartFile?, redirect: RedirectAttributes): String {
        val owner = owner(user)
        var next = "redirect:/routines/builder"
        try {
            require(!errors.hasErrors()) { "Check the plan fields." }
            session.update(owner, revision) { draft ->
                when (action) {
                    "interpret" -> TrainingDraft(planner.interpret(params["request"].orEmpty().trim()), emptyList())
                    "import" -> importer.read(owner, requireNotNull(source) { "Choose a routine document." })
                    "reset" -> null
                    "generate" -> {
                        val brief = params.brief()
                        val change = params["change"].orEmpty().trim()
                        planner.generate(owner, brief, draft, change = change)
                    }
                    "day" -> planner.generate(owner, requireNotNull(draft).brief, draft, params.index("day"))
                    "edit", "lock" -> editor.edit(owner, requireNotNull(draft), params.index("day"), params.index("position"),
                        if (action == "edit") requireNotNull(params["exerciseId"]?.toLongOrNull()) { "Pick an exercise." } else null,
                        fields)
                    "save" -> {
                        val id = editor.save(owner, requireNotNull(draft))
                        next = "redirect:/routines/$id"
                        null
                    }
                    else -> throw IllegalArgumentException("Unknown builder action.")
                }
            }
        } catch (error: IllegalArgumentException) {
            redirect.addFlashAttribute("errorMessage", error.message)
        } catch (error: PlanningFailure) {
            redirect.addFlashAttribute("errorMessage", error.message)
        }
        return next
    }

    private fun Map<String, String>.index(key: String) = requireNotNull(get(key)?.toIntOrNull()) { "Check $key." }

    private fun Map<String, String>.brief() = TrainingBrief(
        get("request").orEmpty().trim(), get("name").orEmpty().trim(), index("days"), index("minutes"), index("count"),
        get("equipment").orEmpty().trim(), get("exclude").orEmpty().trim(), get("include").orEmpty().trim(),
        get("unique") == "true", get("personalize") == "true"
    )
}
