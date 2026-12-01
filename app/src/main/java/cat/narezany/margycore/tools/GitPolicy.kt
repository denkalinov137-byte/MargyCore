package cat.narezany.margycore.tools

enum class GitAccess { READ, WRITE, NETWORK, UNKNOWN }

/**
 * git разбираем по подкоманде: просмотр и diff не должны спрашивать разрешение,
 * а push или reset обязаны. Неверно распознанная команда считается неизвестной
 * и спрашивается, а не пропускается молча.
 */
object GitPolicy {

    private val read = setOf(
        "status", "diff", "log", "show", "blame", "annotate", "describe", "rev-parse", "rev-list",
        "ls-files", "ls-tree", "cat-file", "show-ref", "shortlog", "help", "version", "merge-base",
        "diff-tree", "cherry", "grep", "show-current", "reflog", "diff-index", "diff-files",
    )

    private val network = setOf(
        "push", "pull", "fetch", "clone", "ls-remote", "request-pull", "archive", "submodule", "fetch-pack", "upload-pack",
    )

    private val write = setOf(
        "add", "am", "apply", "branch", "checkout", "clean", "commit", "gc", "init", "merge", "mv",
        "prune", "rebase", "reset", "restore", "revert", "rm", "stash", "switch", "tag", "worktree",
        "bisect", "cherry-pick", "replace", "update-index", "update-ref", "symbolic-ref",
        "filter-branch", "notes", "remote", "maintenance", "write-tree", "config", "ls-remote", "stripspace",
    )

    private val globalWithArgument = setOf("-C", "-c", "--git-dir", "--work-tree", "--namespace", "--exec-path")

    fun classify(raw: String): GitAccess {
        val tokens = tokenize(raw)
        if (tokens.isEmpty()) return GitAccess.UNKNOWN
        var index = if (program(tokens[0]) == "git") 1 else 0
        while (index < tokens.size && tokens[index].startsWith("-")) {
            index += if (globalWithArgument.contains(tokens[index])) 2 else 1
        }
        val sub = tokens.getOrNull(index)?.lowercase() ?: return GitAccess.UNKNOWN
        val tail = tokens.drop(index + 1)
        val positional = tail.filter { !it.startsWith("-") }
        return when {
            sub in read -> GitAccess.READ
            sub in network -> GitAccess.NETWORK
            sub in write -> classifyWrite(sub, tail, positional)
            else -> GitAccess.UNKNOWN
        }
    }

    fun isReadOnly(raw: String): Boolean = classify(raw) == GitAccess.READ

    fun reason(access: GitAccess): String = when (access) {
        GitAccess.READ -> "git только читает"
        GitAccess.WRITE -> "git меняет репозиторий"
        GitAccess.NETWORK -> "git обращается в сеть"
        GitAccess.UNKNOWN -> "непонятная git-команда"
    }

    private fun classifyWrite(sub: String, tail: List<String>, positional: List<String>): GitAccess = when (sub) {
        "branch" ->
            if (tail.any { it == "-d" || it == "-D" || it == "--delete" || it == "-m" || it == "-M" }) {
                GitAccess.WRITE
            } else {
                GitAccess.READ
            }

        "tag" -> if (positional.isEmpty()) GitAccess.READ else GitAccess.WRITE
        "config" -> if (positional.size >= 2) GitAccess.WRITE else GitAccess.READ
        "remote" ->
            if (positional.isEmpty() || positional.first() in setOf("show", "get-url", "show-url")) {
                GitAccess.READ
            } else {
                GitAccess.WRITE
            }

        "stash" -> if (positional.firstOrNull() in setOf("list", "show")) GitAccess.READ else GitAccess.WRITE
        "worktree" -> if (positional.firstOrNull() == "list") GitAccess.READ else GitAccess.WRITE
        else -> GitAccess.WRITE
    }

    private fun program(token: String): String = token.substringAfterLast('/')

    private fun tokenize(text: String): List<String> {
        val out = ArrayList<String>()
        val current = StringBuilder()
        var quote: Char? = null
        for (ch in text) {
            when {
                quote != null -> if (ch == quote) quote = null else current.append(ch)
                ch == '"' || ch == '\'' -> quote = ch
                ch == ' ' || ch == '\t' || ch == '\n' || ch == '\r' -> {
                    if (current.isNotEmpty()) {
                        out += current.toString()
                        current.setLength(0)
                    }
                }

                else -> current.append(ch)
            }
        }
        if (current.isNotEmpty()) out += current.toString()
        return out
    }
}
