package com.pjarek.gym.controller

import com.pjarek.gym.model.SessionSpec
import com.pjarek.gym.model.TrainingBrief
import com.pjarek.gym.model.TrainingDraft
import com.pjarek.gym.service.BuilderSession
import com.pjarek.gym.service.DraftEditor
import com.pjarek.gym.service.DraftSnapshot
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
        model.addAttribute("pendingImport", state.pendingImport)
        val review = model.getAttribute("review") as? TrainingBrief ?: draft?.brief
        if (review == null && state.pendingImport == null) {
            planner.warmUp()
            if (model.getAttribute("importFailed") == true) {
                model.addAttribute("importError", model.asMap().remove("errorMessage"))
            }
        }
        model.addAttribute("brief", review)
        model.addAttribute("sessions", review?.let { brief ->
            brief.sessions.ifEmpty { List(brief.days) { SessionSpec(draft?.days?.getOrNull(it)?.name.orEmpty().take(80), brief.minutes) } }
        })
        model.addAttribute("locked", draft?.days.orEmpty().any { day -> day.items.any { it.locked } })
        model.addAttribute("days", draft?.days.orEmpty().map { day ->
            mapOf("name" to day.name, "minutes" to day.minutes, "warmup" to day.warmupMinutes,
                "transition" to day.transitionSeconds,
                "sets" to day.items.filterNot { it.plan.tracking.timed }.sumOf { it.plan.sets },
                "items" to day.items.map(editor::view))
        })
        return "builder"
    }

    @PostMapping("/routines/builder")
    fun change(@AuthenticationPrincipal user: UserDetails, @RequestParam revision: UUID, @RequestParam action: String,
               @RequestParam params: Map<String, String>, @ModelAttribute fields: PlanInput, errors: BindingResult,
               @RequestParam(name = "exerciseId", required = false) selections: List<String>?,
               @RequestParam(required = false) source: MultipartFile?, redirect: RedirectAttributes): String {
        val owner = owner(user)
        var pending: TrainingBrief? = null
        var next = "redirect:/routines/builder"
        fun reportFailure(error: RuntimeException) {
            pending?.let { redirect.addFlashAttribute("review", it) }
            if (action == "import") redirect.addFlashAttribute("importFailed", true)
            val title = when (action) {
                "import" -> "Could not import routine"
                "match" -> "Check the exercise matches"
                "interpret" -> "Could not read your preferences"
                "generate", "day" -> "Could not generate routine"
                "save" -> "Could not save routine"
                else -> "Could not update draft"
            }
            redirect.addFlashAttribute("errorTitle", title)
            redirect.addFlashAttribute("errorMessage", error.message ?: "Check your entries and try again.")
        }
        try {
            require(!errors.hasErrors()) { "Check the plan fields." }
            session.update(owner, revision) { state ->
                val draft = state.draft
                val review = state.pendingImport
                require(review == null || action in setOf("match", "reset")) { "Review the imported exercises first." }
                val updated = when (action) {
                    "interpret" -> TrainingDraft(planner.interpret(params["request"].orEmpty().trim()), emptyList())
                    "import" -> {
                        val parsed = importer.read(requireNotNull(source) { "Choose a routine document." })
                        if (parsed.choices.isNotEmpty()) return@update DraftSnapshot(owner, pendingImport = parsed)
                        importer.preview(owner, parsed)
                    }
                    "match" -> importer.preview(owner, requireNotNull(review) { "Import a routine first." }, selections.orEmpty())
                    "reset" -> null
                    "generate" -> {
                        val brief = params.brief(draft?.brief)
                        pending = brief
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
                DraftSnapshot(owner, updated)
            }
        } catch (error: IllegalArgumentException) {
            reportFailure(error)
        } catch (error: PlanningFailure) {
            reportFailure(error)
        }
        return next
    }

    private fun Map<String, String>.index(key: String) = requireNotNull(get(key)?.toIntOrNull()) { "Check $key." }

    private fun Map<String, String>.brief(previous: TrainingBrief?): TrainingBrief {
        val days = index("days")
        require(days in 1..7) { "Choose 1–7 sessions." }
        val sessions = List(days) { i ->
            val kind = get("kind$i").orEmpty()
            val minutes = index("minutes$i")
            val minimum = if (kind == "cardio") minutes else if (get("minimum$i").isNullOrBlank()) 0 else index("minimum$i")
            val focus = get("focus$i").orEmpty().trim()
            val original = previous?.sessions?.getOrNull(i)
            val suggested = original?.suggestedFocus == true && original.focus == focus
            SessionSpec(focus, minutes, minimum, get("required$i").orEmpty().trim().lowercase(), kind, suggested)
        }
        return TrainingBrief(
            get("request").orEmpty().trim(), get("name").orEmpty().trim(), days, sessions.maxOf { it.minutes }, index("count"),
            get("equipment").orEmpty().trim(), get("exclude").orEmpty().trim(), get("include").orEmpty().trim(),
            get("unique") == "true", get("personalize") == "true", index("minVisits"), index("maxVisits"), sessions
        )
    }
}
