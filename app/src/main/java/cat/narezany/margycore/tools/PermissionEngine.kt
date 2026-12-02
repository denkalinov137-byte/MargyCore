package cat.narezany.margycore.tools

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.concurrent.ConcurrentHashMap

enum class Decision { ALLOW, ASK, DENY }

data class PermissionVerdict(val decision: Decision, val reason: String)

/**
 * Права — это порядок, а не удача.
 *
 * Силу имеет сначала план-режим, потом написанные человеком правила, потом
 * жёсткие запреты, потом доверие этой сессии и только потом риск инструмента.
 * В песочнице воркера ASK превращается в DENY: воркер не может дёргать человека.
 */
class PermissionEngine(
    private val sandboxed: Boolean = false,
    private val trustedPatterns: Set<String> = emptySet(),
    private val planMode: Boolean = false,
    private val rules: List<PermissionRule> = emptyList(),
) {

    private val extraTrusted = java.util.Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())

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
        Regex("""\bdpkg\s+(-i|--install)"""),
        Regex("""\bpacman\s+-S"""),
        Regex("""\bapk\s+(add|del)"""),
        Regex("""\bpip3?\s+install"""),
        Regex("""\bnpm\s+(install|i)\s+-g"""),
    )

    private val remoteCode = listOf(
        Regex("""\b(curl|wget)\b[^|]*\|\s*(sh|bash|zsh)"""),
        Regex("""\bgit\s+push\b"""),
        Regex("""\bgit\s+reset\s+--hard\b"""),
    )

    val isPlanMode: Boolean
        get() = planMode

    /** Подтверждённое в этой сессии больше не спрашиваем. */
    fun trustCommand(command: String) {
        val text = command.trim()
        if (text.isNotEmpty()) extraTrusted.add(text)
    }

    fun trustTool(name: String) {
        extraTrusted.add("tool:" + name)
    }

    fun trusted(): Set<String> = trustedPatterns + extraTrusted

    fun decide(tool: Tool, args: JsonObject): PermissionVerdict {
        val target = commandOf(args).ifBlank { args.toString() }

        if (planMode) {
            val allowed = if (tool.name == "git") GitPolicy.isReadOnly(target) else PlanPolicy.allows(tool, target)
            return if (allowed) {
                verdict(Decision.ALLOW, "план-режим: только чтение")
            } else {
                verdict(Decision.DENY, "план-режим: только чтение")
            }
        }

        PermissionRules.decide(rules, tool, target)?.let {
            return verdict(it.decision, it.reason)
        }

        if (tool.name == "git") {
            val access = GitPolicy.classify(target)
            val reason = GitPolicy.reason(access)
            return when (access) {
                GitAccess.READ -> verdict(Decision.ALLOW, reason)
                else -> verdict(Decision.ASK, reason)
            }
        }

        if (destructive.any { it.containsMatchIn(target) }) {
            return verdict(Decision.DENY, "разрушительная команда")
        }
        if (privileged.any { it.containsMatchIn(target) } && !exactTrust(target)) {
            return verdict(Decision.ASK, "меняет систему или ставит пакеты")
        }
        if (isTrusted(tool, target)) {
            return verdict(Decision.ALLOW, "уже подтверждалось в этой сессии")
        }
        if (remoteCode.any { it.containsMatchIn(target) }) {
            return verdict(Decision.ASK, "выполняет чужой код или меняет удалённый репозиторий")
        }
        return when (tool.risk) {
            Risk.SAFE -> verdict(Decision.ALLOW, "безопасное чтение")
            Risk.WRITE -> verdict(Decision.ASK, "изменяет файлы")
            Risk.DANGEROUS -> verdict(Decision.ASK, "выполняет команды")
        }
    }

    /**
     * Правила смотрим по реальной команде, а не по JSON целиком:
     * кавычки и скобки иначе ломают разбор на сегменты.
     */
    private fun commandOf(args: JsonObject): String {
        for (key in listOf("command", "cmd", "script", "path", "file_path", "file", "dir", "directory", "url", "pattern")) {
            val element = args[key] ?: continue
            val text = if (element is JsonPrimitive) element.content else element.toString().trim('"')
            if (text.isNotBlank()) return text
        }
        return ""
    }

    /** Доверие именно этой команде, а не всему инструменту целиком. */
    private fun exactTrust(target: String): Boolean =
        trustedPatterns.any { target.contains(it) } || extraTrusted.contains(target.trim())

    private fun isTrusted(tool: Tool, target: String): Boolean {
        if (trustedPatterns.any { target.contains(it) }) return true
        val text = target.trim()
        if (extraTrusted.isEmpty() || text.isEmpty()) return false
        if (extraTrusted.contains(text)) return true
        if (extraTrusted.contains("tool:" + tool.name)) return true
        return extraTrusted.any { it.startsWith("tool:") == false && text.startsWith(it) }
    }

    private fun verdict(base: Decision, reason: String): PermissionVerdict {
        val decision = if (sandboxed && base == Decision.ASK) Decision.DENY else base
        val note = if (decision != base) "песочница воркера: " + reason else reason
        return PermissionVerdict(decision, note)
    }
}
