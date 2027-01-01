package com.pjarek.gym.service

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import javax.imageio.ImageIO
import org.apache.pdfbox.Loader
import org.apache.pdfbox.text.PDFTextStripper
import org.springframework.web.multipart.MultipartFile

internal data class ImportSource(val text: String = "", val image: ByteArray? = null)

internal fun readRoutineSource(file: MultipartFile): ImportSource {
    require(file.size in 1..MAX_UPLOAD_BYTES) { "Use a PDF, PNG or JPEG up to 4 MB." }
    try {
        val bytes = file.bytes
        if (bytes.take(5).toByteArray().decodeToString() == "%PDF-") {
            Loader.loadPDF(bytes).use { pdf ->
                require(!pdf.isEncrypted && pdf.numberOfPages in 1..6) { "Use an unlocked PDF with 1–6 pages." }
                val text = PDFTextStripper().apply { wordSeparator = "\t" }.getText(pdf).trim()
                require(text.isNotEmpty()) { "For scanned PDFs, upload a screenshot of the routine." }
                require(text.length <= 5000) { "Choose a shorter PDF with up to 5000 characters." }
                return ImportSource(text)
            }
        }
        ImageIO.createImageInputStream(ByteArrayInputStream(bytes)).use { stream ->
            val reader = ImageIO.getImageReaders(stream).asSequence().firstOrNull()
            require(reader != null && reader.formatName.lowercase() in setOf("png", "jpeg")) { "Use a PDF, PNG or JPEG." }
            try {
                reader.input = stream
                val width = reader.getWidth(0)
                val height = reader.getHeight(0)
                require(width in 1..4096 && height in 1..4096 && width.toLong() * height <= 6_000_000) {
                    "Crop the screenshot to the routine and try again."
                }
                val output = ByteArrayOutputStream()
                ImageIO.write(reader.read(0), "png", output)
                require(output.size() <= MAX_UPLOAD_BYTES) { "Crop the screenshot and try again." }
                return ImportSource(image = output.toByteArray())
            } finally {
                reader.dispose()
            }
        }
    } catch (_: IOException) {
        throw IllegalArgumentException("Could not read this file. Use an unlocked PDF, PNG or JPEG.")
    }
}

private const val MAX_UPLOAD_BYTES = 4L * 1024 * 1024
