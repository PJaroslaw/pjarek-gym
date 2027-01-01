package com.pjarek.gym.service

import com.sun.net.httpserver.HttpServer
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import javax.imageio.ImageIO
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.mock.web.MockMultipartFile
import tools.jackson.databind.json.JsonMapper

class RoutineImportTest {
    @Test
    fun `rep tables preserve ranges across wrapped options and reject partial extraction`() {
        val text = """
            Strength
            Day 1 - Upper
            Exercise|Options|Sets x Rep Range|1st Set RIR
            Cable Flyes|Dumbbell or
            machine
            2 x 14-16|2
            Pull-ups|Chin-ups|3 x 6|1
            Day 2 - Lower
            Exercise|Sets x Reps
            Barbell Squat|3 x 5–7
        """.trimIndent().replace('|', '\t')
        val routine = requireNotNull(readRepTable(text))
        assertEquals("Strength", routine.name)
        assertEquals(listOf("Day 1 - Upper", "Day 2 - Lower"), routine.days.map { it.name })
        assertEquals(listOf(ImportedExercise("Cable Flyes", 2, 14, 16, 0, 60),
            ImportedExercise("Pull-ups", 3, 6, 6, 0, 60)), routine.days.first().items)
        assertEquals(7, routine.days.last().items.single().maxReps)
        assertNull(readRepTable(text.replace("3 x 5–7", "45 seconds")))
        assertNull(readRepTable(text.replace("Day 2", "Day 3")))
        assertNull(readRepTable(text.replace("Sets x Reps", "Rest")))
        assertNull(readRepTable("Plank 3 x 45 seconds"))
    }

    @Test
    fun `reads PDF text and rejects invalid or oversized images regardless of MIME`() {
        val bytes = ByteArrayOutputStream()
        PDDocument().use { document ->
            val page = PDPage()
            document.addPage(page)
            PDPageContentStream(document, page).use { stream ->
                stream.beginText()
                stream.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA), 12f)
                stream.newLineAtOffset(40f, 600f)
                stream.showText("Plank 3 x 45 seconds")
                stream.endText()
            }
            document.save(bytes)
        }
        val source = readRoutineSource(MockMultipartFile("source", bytes.toByteArray()))
        assertEquals("Plank 3 x 45 seconds", source.text)
        assertNull(source.image)
        for (bad in listOf("fake".toByteArray(), ByteArray(4_194_305), "%PDF-invalid".toByteArray())) {
            assertThrows(IllegalArgumentException::class.java) {
                readRoutineSource(MockMultipartFile("source", "run.png", "image/png", bad))
            }
        }
    }

    @Test
    fun `OpenAI compatible requests use a configured vision model and schema`() {
        val mapper = JsonMapper.builder().build()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val messages = mutableListOf<String>()
        server.createContext("/v1/chat/completions") { exchange ->
            messages.add(exchange.requestHeaders.getFirst("Authorization"))
            messages.add(exchange.requestBody.bufferedReader().readText())
            val bytes = mapper.writeValueAsBytes(mapOf("choices" to listOf(mapOf("message" to mapOf("content" to """{"name":"Core"}""")))))
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val model = PlanningModel(mapper, "http://127.0.0.1:${server.address.port}/v1", "text", "openai", "example", "vision")
            val png = ByteArrayOutputStream()
            ImageIO.write(BufferedImage(12, 16, BufferedImage.TYPE_INT_RGB), "png", png)
            val image = readRoutineSource(MockMultipartFile("source", png.toByteArray())).image!!
            val result = model.readImage("Read training plan", fields("name" to textField), image)
            assertEquals("Core", result.string("name"))
            assertEquals("Bearer example", messages.first())
            val request = mapper.readTree(messages.last())
            assertEquals("vision", request.string("model"))
            assertFalse(request.has("keep_alive"))
            assertTrue("data:image/png;base64," in messages.last())
            assertEquals("json_schema", request.path("response_format").string("type"))
        } finally {
            server.stop(0)
        }
    }
}
