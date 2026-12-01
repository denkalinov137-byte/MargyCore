package cat.narezany.margycore.tools

enum class Decision { ALLOW, ASK, DENY }

data class PermissionVerdict(val decision: Decision, val reason: String)

/**
 * Правила, а не удача: одинаковые аргументы всегда дают одинаковое решение.
 * В песочнице воркера ASK превращается в DENY — воркер не может просить за человека.
 */
class PermissionEngine(
    private val sandboxed: Boolean = false,
    private val trustedPatterns: Set<String> = emptySet(),
    private val planMode: Boolean = false,
) {

    private val destructive = listOf(
        Regex("""\brm\s+-[a-zA-Z]*r[a-zA-Z]*f"""),
        Regex("""\brm\s+-[a-zA-Z]*f[a-zA-Z]*r"""),
        Regex("""\bmkfs(\.|\s)"""),
        Regex("""\bdd\s+if="""),
        Regex(""">\s*/dev/block"""),
        Regex("""\bchmod\s+-R\s+777\s+/"""),
    )

    private val privileged = listOf(
        Regex("""(^|[\s;&|])sudo\b"""),
        Regex("""(^|[\s;&|])su\b"""),
        Regex("""\bapt(-get)?\s+(install|remove|purge|upgrade)"""),
        Regex("""\bpip3?\s+install"""),
        Regex("""\bnpm\s+(install|i)\s+-g"""),
    )

    private val remoteCode = listOf(
        Regex("""\b(curl|wget)\b[^|]*\|\s*(sh|bash|zsh)"""),
        Regex("""\bgit\s+push\b"""),
        Regex("""\bgit\s+reset\s+--hard\b"""),
    )

    fun decide(tool: Tool, args: kotlinx.serialization.json.JsonObject): PermissionVerdict {
        val command = args["command"]?.toString()?.trim('"') ?: ""
        val raw = args.toString()

        val haystack = if (command.isNotBlank()) command else raw

        if (planMode && !PlanPolicy.allows(tool, haystack)) {
            return verdict(Decision.DENY, "план-режим: только чтение")
        }

        // Порядок важен: разрушительное запрещаем всегда, доверенное
        // пропускаем до мягких правил, иначе подтверждённая команда спрашивает снова.
        if (destructive.any { it.containsMatchIn(haystack) }) {
            return verdict(Decision.DENY, "разрушительная команда")
        }
        if (trustedPatterns.any { haystack.contains(it) }) {
            return verdict(Decision.ALLOW, "уже подтверждалось в этой сессии")
        }
        if (remoteCode.any { it.containsMatchIn(haystack) }) {
            return verdict(Decision.ASK, "выполняет чужой код или меняет удалённый репозиторий")
        }
        if (privileged.any { it.containsMatchIn(haystack) }) {
            return verdict(Decision.ASK, "меняет систему или ставит пакеты")
        }

        return when (tool.risk) {
            Risk.SAFE -> verdict(Decision.ALLOW, "безопасное чтение")
            Risk.WRITE -> verdict(Decision.ASK, "изменяет файлы")
            Risk.DANGEROUS -> verdict(Decision.ASK, "выполняет команды")
        }
    }

    private fun verdict(base: Decision, reason: String): PermissionVerdict {
        val decision = if (sandboxed && base == Decision.ASK) Decision.DENY else base
        val note = if (decision != base) "песочница воркера: $reason" else reason
        return PermissionVerdict(decision, note)
    }
}
