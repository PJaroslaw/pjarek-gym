package com.pjarek.gym.service

import com.pjarek.gym.model.Tracking
import tools.jackson.databind.JsonNode

/** Defaults for generated working sets only. Preserve explicit rep schemes and rest instructions. */
internal class PrescriptionLimits(request: String, change: String) {
    private val text = "$request $change".lowercase().replace('-', ' ')
    private val schemes = Regex("""\b(\d+)\s*[x×]\s*(\d+)\b""").findAll(text).toList()
    private val shortRest = Regex("""\b((no|short|minimal) (rest|break)s?|circuits?|supersets?|intervals?|hiit)\b""")
        .containsMatchIn(text)

    fun keepReps(value: Int) = requestedReps(value) ||
        Regex("""\b(?:fixed|exact) (?:rep|reps|repetitions)\b""").containsMatchIn(text)

    private fun requestedReps(value: Int) = schemes.any { it.groupValues[2].toIntOrNull() == value } ||
        Regex("""\b($value\s*(reps?|repetitions?)|sets? of $value)\b""").containsMatchIn(text) ||
        (value == 1 && "singles" in text) || (value == 2 && "doubles" in text)

    private fun requestedSets(value: Int) = schemes.any { it.groupValues[1].toIntOrNull() == value } ||
        Regex("""\b$value\s*sets?\b""").containsMatchIn(text)

    private fun requestedRest(seconds: Int): Boolean {
        if (shortRest && seconds < 30) return true
        val duration = "$seconds\\s*(?:s|secs?|seconds?)"
        return Regex("""\b($duration\s*(?:of )?(?:rest|break)s?|rest (?:for )?$duration)\b""").containsMatchIn(text)
    }

    fun read(node: JsonNode, type: Tracking): PlanInput = PlanInput().apply {
        sets = node.int("sets")
        rest = node.int("rest")
        val value = node.int("target")
        require(value > 0 && sets in 1..10 && rest in 0..300) { "Check sets, target and rest." }
        if (type.timed) {
            target = when {
                value > 1 -> value
                type == Tracking.CARDIO -> 300
                else -> 30
            }.toString()
            return@apply
        }
        val placeholder = sets == 1 && value == 1 && !requestedReps(value)
        if ((placeholder || sets > 5) && !requestedSets(sets)) sets = 3
        if (rest !in 30..180 && !requestedRest(rest)) rest = 60
        if (value in 3..20 || requestedReps(value)) {
            minReps = value
            maxReps = value
        }
    }
}
