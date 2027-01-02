package com.pjarek.gym.controller

import com.pjarek.gym.model.Tracking
import com.pjarek.gym.model.muscleNames
import com.pjarek.gym.service.ExerciseLibraryService
import com.pjarek.gym.service.ExerciseSearchService
import com.pjarek.gym.service.TrackingService
import com.pjarek.gym.service.UserAccess
import jakarta.servlet.http.HttpServletResponse
import java.nio.file.Files
import java.nio.file.Path
import org.springframework.beans.factory.annotation.Value
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.core.userdetails.UserDetails
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseBody

@Controller
class ExerciseLibraryController(
    private val trackingService: TrackingService,
    private val userAccess: UserAccess,
    private val exerciseLibraryService: ExerciseLibraryService,
    private val exerciseSearchService: ExerciseSearchService,
    @Value("\${app.exercise-image-dir}") private val imageDir: String
) {
    @GetMapping("/exercises")
    fun exercises(@RequestParam(defaultValue="") q: String, @RequestHeader(name="HX-Request", required=false) hx: String?, model: Model): String {
        model.addAttribute("q", q)
        model.addAttribute("exercises", exerciseSearchService.searchLibrary(q).map { it.withMuscles() })
        return if (hx != null) "fragments/exercises :: rows" else "exercises"
    }

    @ResponseBody
    @GetMapping("/api/exercises/search")
    fun searchExercises(@RequestParam(defaultValue = "") q: String, @AuthenticationPrincipal user: UserDetails) =
        trackingService.suggestions(userAccess.userId(user), exerciseSearchService.search(q))

    @GetMapping("/exercise/{id}")
    fun exercise(@PathVariable id: Long, @AuthenticationPrincipal user: UserDetails, model: Model): String {
        val exercise = exerciseLibraryService.exercise(id).withMuscles()
        model.addAttribute("exercise", exercise)
        model.addAttribute("libraryTracking", Tracking.suggest(exercise))
        model.addAttribute("preference", trackingService.preference(userAccess.userId(user), id)?.name)
        return "exercise-detail"
    }

    @GetMapping("/exercise/{id}/preview")
    fun preview(@PathVariable id: Long, model: Model): String {
        model.addAttribute("exercise", exerciseLibraryService.exercise(id).withMuscles())
        model.addAttribute("preview", true)
        return "fragments/exercise-detail-main :: overview"
    }

    @PostMapping("/exercise/{id}/tracking")
    fun preference(@PathVariable id: Long, @AuthenticationPrincipal user: UserDetails,
                   @RequestParam tracking: Tracking?): String {
        trackingService.save(userAccess.userId(user), id, tracking)
        return "redirect:/exercise/$id"
    }

    @GetMapping("/exercise-images/{sourceId}/{index}")
    fun image(@PathVariable sourceId: String, @PathVariable index: Int, response: HttpServletResponse) {
        val base = Path.of(imageDir).toAbsolutePath().normalize()
        Files.createDirectories(base)
        val path = exerciseLibraryService.imagePath(sourceId, index)
        if (path == null) { response.sendError(404); return }
        val currentImage = base.resolve("current/exercises/$path").normalize()
        val legacyImage = base.resolve("exercises/$path").normalize()
        if (!currentImage.startsWith(base) || !legacyImage.startsWith(base)) { response.sendError(404); return }
        val image = currentImage.takeIf { Files.isRegularFile(it) } ?: legacyImage
        if (!Files.isRegularFile(image)) { response.sendError(404); return }
        response.contentType = "image/jpeg"
        Files.newInputStream(image).use { it.copyTo(response.outputStream) }
    }

}

private fun Map<String, Any?>.withMuscles(): Map<String, Any?> {
    val primary = (get("primary_muscles") as String).muscleNames()
    val secondary = (get("secondary_muscles") as String).muscleNames() - primary
    return this + mapOf("primary" to primary, "secondary" to secondary)
}
