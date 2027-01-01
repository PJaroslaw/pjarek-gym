package com.pjarek.gym.service

import com.pjarek.gym.model.SessionSpec
import kotlin.math.roundToInt

internal data class TrainingSchedule(val visits: IntRange, val sessions: List<SessionSpec>)

private const val unit = """(?:hours?|hrs?|h|minutes?|mins?|m)"""
private val duration = Regex(
    """\b(\d+(?:\.\d+)?)\s*($unit)?\s*(?:([-–—]|to)\s*(\d+(?:\.\d+)?)\s*($unit)?)?\b"""
)
private val visits = Regex("""\b(\d)(?:\s*(?:[-–—]|to|or)\s*(\d))?\s*(?:days?|visits?|sessions?|times?)\s*(?:a |per |each |every |/\s*)?week\b""")
private val visitRange = Regex("""\b(\d)\s*(?:[-–—]|to|or)\s*(\d)\s*(?:days|visits|sessions)\b""")
private val dedicated = Regex("""\b(?:1|a|dedicated|separate) (?:day|session) (?:\w+ ){0,7}(?:cardio|treadmill)\b|\b(?:dedicated|separate|1) (?:cardio|treadmill)\b|\bcardio (?:only |focused )?(?:day|session)\b""")
private val activity = Regex("""\b(treadmill|cycling|stationary bike|elliptical)\b""")
private val restBefore = Regex(
    """\b(?:(?:rest(?:ing|s)?|breaks?|recovery)(?: (?:periods?|intervals?))?|between (?:sets|exercises|rounds))\s*:?\s*(?:(?:of|for|up to|about)\s+)?$"""
)
private val restAfter = Regex(
    """^\s*(?:of\s+)?(?:rest(?:ing|s)?|breaks?|recovery|between (?:sets|exercises|rounds))\b"""
)

private fun minutes(value: String, unit: String): Int =
    (value.toDouble() * if (unit.startsWith("h")) 60 else 1).roundToInt()

private fun MatchResult.sessionInterval(source: String): IntRange? {
    val (a, first, _, b, last) = destructured
    if (first.isBlank() && last.isBlank()) return null
    if (restBefore.containsMatchIn(source.take(range.first)) ||
        restAfter.containsMatchIn(source.substring(range.last + 1))) return null
    val start = minutes(a, first.ifBlank { last })
    val end = if (b.isBlank()) start else minutes(b, last.ifBlank { first })
    if (start < 5 && b.isBlank()) return null
    require(start in 5..180 && end in start..180) { "Use a session duration between 5 and 180 minutes." }
    return start..end
}

internal fun trainingSchedule(source: String, defaultDays: Int, defaultMinutes: Int,
                              pattern: DayPattern, labels: List<String>): TrainingSchedule {
    val match = visits.find(source) ?: visitRange.find(source)
    val low = match?.groupValues?.get(1)?.toInt() ?: defaultDays
    val high = match?.groupValues?.get(2)?.toIntOrNull() ?: low
    require(low in 1..7 && high in low..7) { "Choose 1–7 weekly visits in increasing order." }
    val text = source.replace('-', ' ')
    val cardio = pattern.runSeconds == null && dedicated.containsMatchIn(text) &&
        !Regex("""\b(no|without|avoid) (cardio|treadmill)\b""").containsMatchIn(text)
    val machine = activity.find(source)
    val dailyRun = pattern.runSeconds?.div(60)
    var cardioTime: Int? = null
    var window: IntRange? = null
    for (time in duration.findAll(source)) {
        val range = time.sessionInterval(source) ?: continue
        val nearMachine = machine != null && (time.range.first - machine.range.last in 1..7 ||
            machine.range.first - time.range.last in 1..7)
        when {
            cardio && (nearMachine || source.take(time.range.first).trimEnd().endsWith("cardio")) -> cardioTime = range.last
            dailyRun != null && (nearMachine || range.last == dailyRun) -> continue
            range.first != range.last || window == null -> window = range
        }
    }
    val max = window?.last ?: defaultMinutes
    val min = window?.first?.takeIf { it != max } ?: 0
    val hasSplit = listOf("push", "pull", "legs").all { Regex("\\b$it\\b").containsMatchIn(text) }
    val strengthDays = (high - if (cardio) 1 else 0).coerceAtLeast(if (hasSplit) 1 else 0)
    val sessions = buildList {
        if (cardio) {
            val time = cardioTime ?: max
            add(SessionSpec("Cardio", time, time, machine?.value ?: "treadmill", "cardio"))
        }
        repeat(strengthDays) { index ->
            val focus = when {
                hasSplit && strengthDays == 1 -> "Push + Pull + Legs"
                hasSplit && strengthDays == 2 -> if (index == 0) "Push + Legs" else "Pull + Legs"
                hasSplit -> listOf("Push", "Pull", "Legs")[index % 3]
                else -> labels.getOrNull(size).orEmpty().take(80)
            }
            add(SessionSpec(focus, max, min, kind = if (hasSplit || cardio) "strength" else "training",
                suggestedFocus = !hasSplit))
        }
    }
    return TrainingSchedule(low..high, sessions)
}
