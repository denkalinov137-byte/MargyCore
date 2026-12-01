package cat.narezany.margycore.core

/**
 * Дифф по строкам через LCS. Нужен не для красоты: и человек, и ревьюер
 * должны видеть, что именно меняет агент, до и после применения правки.
 */
object Diff {

    private const val MAX_CELLS = 4_000_000L

    const val DEFAULT_CONTEXT = 3

    private class Row(val kind: Char, val text: String, val oldNo: Int, val newNo: Int)

    fun unified(
        oldPath: String,
        oldText: String,
        newPath: String,
        newText: String,
        context: Int = DEFAULT_CONTEXT,
    ): String {
        if (oldText == newText) return ""
        val a = lines(oldText)
        val b = lines(newText)
        if (a.size.toLong() * b.size > MAX_CELLS) {
            return tooBig(oldPath, newPath)
        }

        val rows = rows(a, b)
        val changed = ArrayList<Int>()
        rows.forEachIndexed { index, row -> if (row.kind != ' ') changed.add(index) }
        if (changed.isEmpty()) return ""

        val sb = StringBuilder()
        sb.append("--- ").append(oldPath).append('\n')
        sb.append("+++ ").append(newPath).append('\n')

        for (group in groups(changed, context.coerceAtLeast(0))) {
            val from = group.first.coerceAtLeast(0)
            val to = (group.last + 1).coerceAtMost(rows.size)
            if (from >= to) continue
            val slice = rows.subList(from, to)
            val oldStart = slice.firstOrNull { it.kind != '+' }?.oldNo?.plus(1) ?: (a.size + 1)
            val newStart = slice.firstOrNull { it.kind != '-' }?.newNo?.plus(1) ?: (b.size + 1)
            val oldCount = slice.count { it.kind != '+' }
            val newCount = slice.count { it.kind != '-' }
            sb.append("@@ -").append(oldStart).append(',').append(oldCount)
                .append(" +").append(newStart).append(',').append(newCount)
                .append(" @@\n")
            slice.forEach { row -> sb.append(row.kind).append(row.text).append('\n') }
        }
        return sb.toString()
    }

    fun stats(oldText: String, newText: String): String {
        if (oldText == newText) return "+0 -0"
        val a = lines(oldText)
        val b = lines(newText)
        if (a.size.toLong() * b.size > MAX_CELLS) return "+? -?"
        val rows = rows(a, b)
        val added = rows.count { it.kind == '+' }
        val removed = rows.count { it.kind == '-' }
        return "+" + added + " -" + removed
    }

    private fun tooBig(oldPath: String, newPath: String): String =
        "--- " + oldPath + "\n" + "+++ " + newPath + "\n(файл слишком большой для точного диффа)\n"
        "--- " + oldPath + "\n" + "+++ " + newPath + "\n(файл слишком большой для точного диффа)\n"

    private fun lines(text: String): List<String> =
        if (text.isEmpty()) emptyList() else text.split('\n')

    private fun groups(changed: List<Int>, context: Int): List<IntRange> {
        val result = ArrayList<IntRange>()
        var start = changed.first() - context
        var previous = changed.first()
        for (index in 1 until changed.size) {
            val current = changed[index]
            if (current - previous > 2 * context + 1) {
                result.add(start..previous)
                start = current - context
            }
            previous = current
        }
        result.add(start..previous)
        return result
    }

    private fun rows(a: List<String>, b: List<String>): List<Row> {
        val n = a.size
        val m = b.size
        val table = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) {
            for (j in m - 1 downTo 0) {
                table[i][j] = if (a[i] == b[j]) {
                    table[i + 1][j + 1] + 1
                } else {
                    maxOf(table[i + 1][j], table[i][j + 1])
                }
            }
        }

        val result = ArrayList<Row>(n + m)
        var i = 0
        var j = 0
        while (i < n && j < m) {
            when {
                a[i] == b[j] -> { result.add(Row(' ', a[i], i, j)); i++; j++ }
                table[i + 1][j] >= table[i][j + 1] -> { result.add(Row('-', a[i], i, j)); i++ }
                else -> { result.add(Row('+', b[j], i, j)); j++ }
            }
        }
        while (i < n) { result.add(Row('-', a[i], i, j)); i++ }
        while (j < m) { result.add(Row('+', b[j], i, j)); j++ }
        return result
    }
}
