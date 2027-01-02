package com.pjarek.gym.model

import com.pjarek.gym.service.record
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class CardioTest {
    private val hour = """{"profile":"treadmill","groups":[
        {"repeat":1,"steps":[{"seconds":300,"values":{"speed":6,"grade":0}},{"seconds":150,"values":{"speed":8,"grade":0}}]},
        {"repeat":7,"steps":[{"seconds":300,"values":{"speed":6,"grade":4}},{"seconds":150,"values":{"speed":9,"grade":0}}]}
    ]}"""

    @Test
    fun `machine totals override interval estimates without losing the climb`() {
        val estimate = SetInput(cardio = hour).record(Tracking.CARDIO, "KG")
        assertEquals(3600, estimate.seconds)
        assertEquals("6.958", estimate.distance.toString())
        assertEquals(true, estimate.estimatedDistance)
        val actual = SetInput(cardio = hour, distance = "6.89".toBigDecimal()).record(Tracking.CARDIO, "KG")
        assertEquals(false, actual.estimatedDistance)
        assertEquals("6.89", actual.distance.toString())
        val metrics = actual.cardio!!.metrics(actual.distance)
        assertEquals(140.0, metrics["gain"])
        assertEquals(4.0, metrics["peakGrade"])
        assertEquals("2.33", metrics.getValue("grade").metricLabel())
        val partial = CardioData.parse(hour.replace(",\"grade\":0", ""))!!.metrics(null)
        assertNull(partial["grade"])
        assertNull(partial["gain"])
    }

    @Test
    fun `infer duration from measured distance and speed`() {
        val input = SetInput(distance = "5".toBigDecimal(), cardio = """{"profile":"bike","values":{"speed":20,"rpm":80}}""")
        assertEquals(900, input.record(Tracking.CARDIO, "KG").seconds)
        assertThrows(IllegalArgumentException::class.java) { input.record(Tracking.TIMED, "KG") }
    }

    @Test
    fun `bad metrics and excessive repeats fail before storage`() {
        for (raw in listOf("{", "{}", hour.replace("repeat\":7", "repeat\":101"), hour.replace("300", "0"),
            """{"profile":"bike","values":{"grade":2}}""", """{"profile":"bike","values":{"avgHr":170,"maxHr":130}}""",
            """{"profile":"bike","values":{"speed":-1}}""", """{"profile":"other","values":{"gain":200}}""")) {
            assertThrows(IllegalArgumentException::class.java) { CardioData.parse(raw) }
        }
    }
}
