package cat.narezany.margycore.core

/**
 * Унифицированный дифф: заголовки @@ -a,b +c,d @@, строки контекста с пробелом,
 * удалённые с минусом, добавленные с плюсом.
 *
 * Применяем без догадок: если контекст не совпал, лучше отказаться и сказать,
 * где именно, чем молча испортить файл. Воркеры предлагают диффы, а сливает их
 * основной агент — и делает это предсказуемо.
 */
object Patch {

    class PatchException(message: String) : Exception(message)

    private data class Hunk(
        val oldStart: Int,
        val newStart: Int,
        val lines: List<String>,
    )

    private val header = Regex("@@ -([0-9]+)(?:,([0-9]+))? \\+([0-9]+)(?:,([0-9]+))? @@.*")

    /** Применяет дифф одного файла. Бросает PatchException с понятной причиной. */
    fun apply(original: String, patch: String): String {
        val hunks = parse(patch)
        if (hunks.isEmpty()) throw PatchException("в диффе нет ни одного блока @@ ... @@")

        val clean = original.replace(Char(13).toString(), "")
        val hadNewline = clean.isEmpty() || clean.endsWith(Char(10))
        val result = clean.split(Char(10)).toMutableList()
        if (hadNewline && result.isNotEmpty() && result.last().isEmpty()) result.removeAt(result.lastIndex)

        var delta = 0
        for (hunk in hunks) {
            val oldLines = hunk.lines.filter { it.startsWith(" ") || it.startsWith("-") }.map { it.drop(1) }
            val newLines = hunk.lines.filter { it.startsWith(" ") || it.startsWith("+") }.map { it.drop(1) }
            val raw = hunk.oldStart - 1
            val expected = raw + delta
            val at = locate(result, oldLines, expected)
                ?: throw PatchException(
                    "контекст не совпал у блока, начинающегося со строки " + hunk.oldStart +
                        ": в файле там другое содержимое",
                )
            repeat(oldLines.size) { result.removeAt(at) }
            result.addAll(at, newLines)
            delta += newLines.size - oldLines.size
        }

        val text = result.joinToString(Char(10).toString())
        return if (hadNewline && text.isNotEmpty()) text + Char(10) else text
    }

    private fun parse(patch: String): List<Hunk> {
        val hunks = mutableListOf<Hunk>()
        var current: MutableList<String>? = null
        var oldStart = 0
        var newStart = 0
        for (line in patch.replace(Char(13).toString(), "").split(Char(10))) {
            val match = header.matchEntire(line)
            if (match != null) {
                oldStart = match.groupValues[1].toIntOrNull() ?: 0
                newStart = match.groupValues[3].toIntOrNull() ?: 0
                current = mutableListOf()
                hunks += Hunk(oldStart, newStart, current)
                continue
            }
            val target = current ?: continue
            if (line.startsWith("\\")) continue
            if (line.startsWith(" ") || line.startsWith("-") || line.startsWith("+")) {
                target += line
            }
        }
        return hunks.filter { it.lines.isNotEmpty() }
    }

    private fun locate(lines: List<String>, expected: List<String>, near: Int): Int? {
        if (expected.isEmpty()) return near.coerceIn(0, lines.size)
        for (shift in 0..80) {
            val forward = near + shift
            if (matches(lines, expected, forward)) return forward
            if (shift > 0) {
                val backward = near - shift
                if (matches(lines, expected, backward)) return backward
            }
        }
        return null
    }

    private fun matches(lines: List<String>, expected: List<String>, at: Int): Boolean {
        if (at < 0) return false
        if (at + expected.size > lines.size) return false
        for (index in expected.indices) {
            if (lines[at + index] != expected[index]) return false
        }
        return true
    }
}