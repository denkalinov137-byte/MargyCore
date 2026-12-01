package cat.narezany.margycore.tools

/**
 * План-режим: агент думает и предлагает, но ничего не трогает.
 * Разрешено только то, что доказуемо не меняет файлы.
 */
object PlanPolicy {

    private val readOnly = setOf(
        "ls", "pwd", "cat", "head", "tail", "wc", "du", "df", "find", "grep", "egrep",
        "rg", "stat", "file", "which", "whereis", "env", "printenv", "date", "id", "uname",
        "uptime", "tree", "sort", "uniq", "cut", "tr", "awk", "basename", "dirname",
        "realpath", "readlink", "seq", "echo", "printf", "test", "bc", "md5sum", "sha256sum",
        "sed", "free", "top", "lscpu", "getprop", "dumpsys",
    )

    private val readOnlyGit = setOf(
        "status", "diff", "log", "show", "branch", "blame", "describe", "rev-parse",
        "remote", "ls-files", "tag", "shortlog", "show-current",
    )

    fun allows(tool: Tool, command: String): Boolean {
        if (tool.risk == Risk.SAFE) return true
        return tool.name == "shell" && isReadOnlyCommand(command)
    }

    fun isReadOnlyCommand(command: String): Boolean {
        val text = withoutFdRedirects(command)
        if (text.isEmpty()) return false
        if (text.contains('>')) return false

        val segments = text.split(Regex("[;&|]+")).map { it.trim() }.filter { it.isNotEmpty() }
        if (segments.isEmpty()) return false

        return segments.all { segmentIsReadOnly(it) }
    }

    private fun withoutFdRedirects(command: String): String =
        command
            .replace(Regex("\\d*>&!\\d+"), " ")
            .replace(Regex("\\d*>&\\d+"), " ")
            .replace(Regex("\\d*>&"), " ")
            .trim()

    private fun segmentIsReadOnly(segment: String): Boolean {
        val tokens = segment.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return false
        val program = tokens.first().substringAfterLast('/')
        return when (program) {
            "git" -> tokens.getOrNull(1) in readOnlyGit
            "sed" -> tokens.none { it.startsWith("-i") }
            "top" -> tokens.none { it == "-b" || it.startsWith("-n") }
            in readOnly -> true
            else -> false
        }
    }
}
