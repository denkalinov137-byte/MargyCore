package cat.narezany.margycore.tools

/**
 * Правило прав, которое может написать человек:
 *   allow git(status*)
 *   ask shell(npm run *)
 *   deny shell(rm -rf *)
 * deny сильнее ask, ask сильнее allow: так одно забытое правило не открывает всё.
 */
data class PermissionRule(val decision: Decision, val tool: String, val glob: String?) {

    fun render(): String {
        val head = when (decision) {
            Decision.ALLOW -> "allow"
            Decision.ASK -> "ask"
            Decision.DENY -> "deny"
        }
        return head + " " + tool + (if (glob == null) "" else "(" + glob + ")")
    }
}

object PermissionRules {

    private val aliases = mapOf(
        "bash" to "shell",
        "sh" to "shell",
        "exec" to "shell",
        "terminal" to "shell",
        "read" to "read_file",
        "write" to "write_file",
        "edit" to "edit_file",
        "ls" to "list_dir",
        "dir" to "list_dir",
        "http" to "http_fetch",
        "fetch" to "http_fetch",
        "search" to "grep",
        "find" to "glob",
    )

    private val decisions = mapOf(
        "allow" to Decision.ALLOW,
        "разрешить" to Decision.ALLOW,
        "ask" to Decision.ASK,
        "спросить" to Decision.ASK,
        "deny" to Decision.DENY,
        "запретить" to Decision.DENY,
    )

    fun canonical(tool: String): String {
        val lower = tool.trim().lowercase()
        return aliases[lower] ?: lower
    }

    fun parse(text: String): List<PermissionRule> =
        text.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("//") }
            .mapNotNull { parseLine(it) }
            .toList()

    fun render(rules: List<PermissionRule>): String =
        rules.joinToString("\n") { it.render() }

    /**
     * Ищем в порядке силы, а не в порядке записи: человек не должен помнить,
     * какое правило написал первым.
     */
    fun decide(rules: List<PermissionRule>, tool: Tool, target: String): PermissionVerdict? {
        if (rules.isEmpty()) return null
        val candidates = rules.filter { matchesTool(it.tool, tool.name, target) }
        if (candidates.isEmpty()) return null
        for (decision in listOf(Decision.DENY, Decision.ASK, Decision.ALLOW)) {
            for (rule in candidates.filter { it.decision == decision }) {
                val glob = rule.glob
                if (glob == null || matchesGlob(glob, target)) {
                    return PermissionVerdict(decision, "правило " + rule.render())
                }
            }
        }
        return null
    }

    private fun parseLine(line: String): PermissionRule? {
        val parts = line.split(Regex("\\s+"), limit = 2)
        val decision = decisions[parts[0].lowercase()] ?: return null
        val rest = parts.getOrNull(1)?.trim().orEmpty()
        if (rest.isEmpty()) return null
        val open = rest.indexOf('(')
        if (open < 0) return PermissionRule(decision, canonical(rest), null)
        if (!rest.endsWith(")")) return PermissionRule(decision, canonical(rest.substring(0, open).trim()), null)
        val tool = rest.substring(0, open).trim()
        val glob = rest.substring(open + 1, rest.length - 1).trim()
        return PermissionRule(decision, canonical(tool), glob.ifEmpty { null })
    }

    /**
     * Правило, написанное для git, работает и для shell: команду git человек
     * запускает именно через shell, и спрашивать её в обход правила было бы обманом.
     */
    private fun matchesTool(ruleTool: String, actual: String, target: String): Boolean {
        if (ruleTool == "*") return true
        if (ruleTool == canonical(actual)) return true
        if (ruleTool == "git" && canonical(actual) == "shell") {
            val text = target.trim()
            return text == "git" || text.startsWith("git ") || text.startsWith("git\t")
        }
        return false
    }

    private fun matchesGlob(glob: String, target: String): Boolean {
        val text = target.trim()
        if (glob == "*") return true
        if (matches(glob, text)) return true
        // для git пишем правило без префикса: allow git(status*) и allow shell(git status*)
        val stripped = text.removePrefix("git ").removePrefix("git\t").trim()
        return stripped != text && matches(glob, stripped)
    }

    private fun matches(glob: String, text: String): Boolean {
        if (text.isEmpty()) return false
        if (!glob.contains('*') && !glob.contains('?')) {
            val prefix = glob.removeSuffix(":*").trim()
            if (prefix.isEmpty()) return false
            return text.startsWith(prefix, ignoreCase = true)
        }
        val pattern = runCatching { Regex(globToRegex(glob), RegexOption.IGNORE_CASE) }.getOrNull() ?: return false
        return pattern.matches(text)
    }

    private fun globToRegex(glob: String): String {
        val sb = StringBuilder("^")
        var i = 0
        while (i < glob.length) {
            val c = glob[i]
            when {
                c == '*' -> { sb.append(".*"); i++ }
                c == '?' -> { sb.append('.'); i++ }
                c == '.' -> { sb.append("\\."); i++ }
                c == ':' && i + 1 < glob.length && glob[i + 1] == '*' -> { sb.append(".*"); i += 2 }
                else -> { sb.append(Regex.escape(c.toString())); i++ }
            }
        }
        sb.append("$")
        return sb.toString()
    }
}
