package com.pjarek.gym.model

import java.math.BigDecimal
import java.math.RoundingMode
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

data class CardioStep(val seconds: Int, val label: String, val values: Map<String, Double>)
data class CardioGroup(val repeat: Int, val steps: List<CardioStep>)

fun Double.metricLabel() = BigDecimal.valueOf(this).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()

class CardioData private constructor(
    val json: String,
    val profile: String,
    val values: Map<String, Double>,
    val groups: List<CardioGroup>
) {
    private val segments = groups.flatMap { group -> group.steps.map { it.values to it.seconds * group.repeat } }
    val seconds = segments.sumOf { it.second }

    // Never fill gaps in interval measurements with zero or a session-wide average.
    private fun weighted(metric: String): Double? {
        if (seconds == 0) return values[metric]
        var total = 0.0
        for ((fields, length) in segments) total += (fields[metric] ?: return null) * length
        return total / seconds
    }

    val speed = weighted("speed")
    fun distance(duration: Int): BigDecimal? = speed?.let {
        BigDecimal.valueOf(it * (seconds.takeIf { it > 0 } ?: duration) / 3600)
            .setScale(3, RoundingMode.HALF_UP).takeIf { km -> km.signum() > 0 }
    }

    private fun ascent(distance: BigDecimal?): Double? {
        if (profile != "treadmill") return values["gain"]
        if (seconds == 0) return (distance?.toDouble() ?: return null) * (values["grade"] ?: return null).coerceAtLeast(0.0) * 10
        var metres = 0.0
        for ((fields, length) in segments) {
            val grade = fields["grade"] ?: return null
            if (grade > 0) metres += grade * (fields["speed"] ?: return null) * length / 360
        }
        return metres
    }

    fun metrics(distance: BigDecimal?): Map<String, Double> = buildMap {
        putAll(this@CardioData.values)
        for (key in settings) weighted(key)?.let { put(key, it) }
        if (seconds > 0 && containsKey("grade")) put("peakGrade", segments.maxOf { it.first.getValue("grade") })
        ascent(distance)?.let { put("gain", it) }
    }

    fun summary(distance: BigDecimal?) = metrics(distance).entries.joinToString(" · ") { (key, value) ->
        val prefix = when {
            key == "gain" && profile == "treadmill" -> "Est. "
            seconds > 0 && key == "speed" -> "Interval avg "
            seconds > 0 && key in settings -> "Avg "
            else -> ""
        }
        prefix + value.metricLabel() + units.getValue(key)
    }

    fun breakdown() = groups.map { group ->
        (if (group.repeat > 1) "${group.repeat} × " else "") + group.steps.joinToString(" → ") { step ->
            listOf(step.label, clockLabel(step.seconds), step.values.entries.joinToString(" · ") {
                it.value.metricLabel() + units.getValue(it.key)
            }).filter(String::isNotEmpty).joinToString(" ")
        }
    }

    companion object {
        private val mapper = JsonMapper.builder().build()
        private val profiles = mapOf(
            "treadmill" to setOf("grade"), "bike" to setOf("resistance", "rpm", "watts"),
            "elliptical" to setOf("resistance", "grade"), "rower" to setOf("resistance", "spm", "watts"),
            "stairs" to setOf("level", "floors"), "run" to setOf("gain"),
            "cycling" to setOf("gain", "rpm", "watts"), "other" to emptySet()
        )
        private val settings = setOf("speed", "grade", "resistance", "rpm", "watts", "spm", "level")
        val units = mapOf(
            "speed" to " km/h", "grade" to "% incline", "peakGrade" to "% peak incline",
            "resistance" to " resistance", "rpm" to " rpm", "watts" to " W", "spm" to " strokes/min",
            "level" to " level", "floors" to " floors", "gain" to " m gain", "calories" to " kcal",
            "avgHr" to " bpm avg", "maxHr" to " bpm max", "hrLow" to " bpm low", "hrHigh" to " bpm high"
        )
        private val limits = mapOf(
            "speed" to 0.01..500.0, "grade" to -100.0..100.0, "rpm" to 0.0..500.0, "spm" to 0.0..300.0,
            "level" to 0.0..1000.0, "watts" to 0.0..10000.0, "resistance" to 0.0..10000.0,
            "gain" to 0.0..100000.0, "floors" to 0.0..100000.0, "calories" to 0.0..100000.0
        )
        private fun JsonNode.shape(vararg fields: String) {
            require(isObject && propertyNames().all { it in fields }) { "Check the cardio fields." }
        }

        private fun JsonNode.number(field: String, range: IntRange): Int {
            val node = path(field)
            require(node.isIntegralNumber && node.canConvertToInt() && node.intValue() in range) {
                "Enter ${range.first}–${range.last} for $field."
            }
            return node.intValue()
        }

        private fun JsonNode.metrics(allowed: Set<String>): Map<String, Double> {
            val fields = path("values")
            if (fields.isMissingNode) return emptyMap()
            fields.shape(*allowed.toTypedArray())
            return fields.properties().associate { (name, node) ->
                val range = limits[name] ?: 1.0..300.0
                require(node.isNumber && node.doubleValue() in range && node.decimalValue().stripTrailingZeros().scale() <= 2) {
                    "Check $name. Enter a number from ${range.start} to ${range.endInclusive} with up to two decimals."
                }
                name to node.doubleValue()
            }
        }

        fun parse(raw: String?, plan: Boolean = false): CardioData? {
            if (raw.isNullOrBlank()) return null
            require(raw.length <= 64000 && '\u0000' !in raw && !raw.contains("\\u0000")) { "Check the cardio plan length and text." }
            val root = try {
                mapper.readTree(raw)
            } catch (_: JacksonException) {
                throw IllegalArgumentException("Check the cardio settings and intervals.")
            }
            root.shape("profile", "values", "groups")
            val profile = root.path("profile").asString("")
            val allowed = requireNotNull(profiles[profile]) { "Choose a cardio activity." } + "speed"
            val list = root.path("groups")
            require(list.isMissingNode || (list.isArray && list.size() <= 100)) { "Use at most 100 interval groups." }
            val groups = list.toList().map { group ->
                group.shape("repeat", "steps")
                val steps = group.path("steps")
                require(steps.isArray && steps.size() in 1..30) { "Use 1–30 steps per group." }
                CardioGroup(group.number("repeat", 1..100), steps.toList().map {
                    it.shape("label", "seconds", "values")
                    val label = it.path("label")
                    require(label.isMissingNode || (label.isString && label.asString().length <= 40)) { "Use a short interval name." }
                    CardioStep(it.number("seconds", 1..86400), label.asString(""), it.metrics(allowed intersect settings))
                })
            }
            require(groups.sumOf { it.repeat * it.steps.size } <= 500 &&
                groups.sumOf { it.repeat.toLong() * it.steps.sumOf(CardioStep::seconds) } <= 86400) {
                "Limit an activity to 500 intervals and 24 hours."
            }
            val common = if (plan) setOf("hrLow", "hrHigh") else setOf("avgHr", "maxHr", "calories")
            val values = root.metrics(common + if (groups.isEmpty()) allowed else allowed - settings)
            require((values["avgHr"] ?: 0.0) <= (values["maxHr"] ?: 300.0) &&
                (values["hrLow"] ?: 0.0) <= (values["hrHigh"] ?: 300.0)) { "Check the heart rate range." }
            val json = root.toString()
            require(json.length <= 32000) { "Use fewer steps or shorter interval labels." }
            return CardioData(json, profile, values, groups)
        }
    }
}
