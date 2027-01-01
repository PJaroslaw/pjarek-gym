package com.pjarek.gym.service

data class ImportedExercise(
    val name: String, val sets: Int, val minReps: Int, val maxReps: Int, val seconds: Int, val rest: Int
)

data class ImportedDay(val name: String, val items: List<ImportedExercise>)
data class ImportedRoutine(val name: String, val days: List<ImportedDay>)

private val dayHeading = Regex("""Day\s+(\d+)\s*[-–—:]\s*.+""", RegexOption.IGNORE_CASE)
private val tableHeader = Regex(
    """Exercise\t(Options\t)?Sets\s*[x×]\s*Rep(?:s| Range)?(\t(?:1st Set )?RIR)?""", RegexOption.IGNORE_CASE
)
private val repRange = Regex("""(\d+)\s*[x×]\s*(\d+)(?:\s*[-–—]\s*(\d+))?""", RegexOption.IGNORE_CASE)

/** PDFBox inserts tabs between cells. Only use local extraction when every row fits the header. */
internal fun readRepTable(text: String): ImportedRoutine? {
    val lines = text.lineSequence().map { it.trim() }.filter { it.isNotBlank() }.toList()
    val headings = lines.indices.filter { dayHeading.matches(lines[it]) }
    if (headings.isEmpty() || lines.count { tableHeader.matches(it) } != headings.size) return null
    val days = headings.mapIndexed { index, start ->
        val title = lines[start]
        if (dayHeading.matchEntire(title)!!.groupValues[1].toIntOrNull() != index + 1) return null
        val header = tableHeader.matchEntire(lines.getOrNull(start + 1) ?: return null) ?: return null
        val options = header.groups[1] != null
        val rir = header.groups[2] != null
        val end = headings.getOrNull(index + 1) ?: lines.size
        val items = mutableListOf<ImportedExercise>()
        var i = start + 2
        while (i < end) {
            val line = lines[i++]
            if (i == lines.size && line.startsWith("Progression", ignoreCase = true) && '\t' !in line) break
            val cells = line.split('\t')
            if (cells.size < 2) return null
            // A wrapped Options cell can put the target on a separate line.
            val targets = if (options && cells.size == 2) {
                while (i < end && '\t' !in lines[i] && !repRange.matches(lines[i])) i++
                if (i == end) return null
                lines[i++].split('\t')
            } else cells.drop(if (options) 2 else 1)
            if (targets.size != (if (rir) 2 else 1) || (rir && targets.last().toIntOrNull() == null)) return null
            val (sets, min, max) = repRange.matchEntire(targets.first())?.destructured ?: return null
            items.add(ImportedExercise(cells.first().trim(), sets.toIntOrNull() ?: return null,
                min.toIntOrNull() ?: return null, max.ifBlank { min }.toIntOrNull() ?: return null, 0, 60))
        }
        if (items.isEmpty()) return null
        ImportedDay(title, items)
    }
    val name = lines.first().takeIf { headings.first() > 0 && it.length <= 160 } ?: "Imported routine"
    return ImportedRoutine(name, days)
}
