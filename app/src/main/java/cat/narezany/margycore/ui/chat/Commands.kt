package cat.narezany.margycore.ui.chat

/**
 * Slash-команды — это то, чем человек управляет агентом с клавиатуры.
 * Разбором занимается этот объект, чтобы ViewModel оставалась про состояние.
 */
data class CommandInfo(val name: String, val usage: String, val description: String, val template: String? = null)

data class ParsedCommand(val name: String, val args: List<String>, val raw: String)

object Commands {

    val builtIn: List<CommandInfo> = listOf(
        CommandInfo("help", "/help", "список команд"),
        CommandInfo("plan", "/plan [on|off]", "только читать и предлагать"),
        CommandInfo("diff", "/diff [номер хода]", "что агент менял в ходе"),
        CommandInfo("undo", "/undo", "откатить последний ход"),
        CommandInfo("rewind", "/rewind <номер хода>", "откатить ходы от указанного"),
        CommandInfo("turns", "/turns", "список ходов с откатом"),
        CommandInfo("status", "/status", "модель, режим, рабочая папка"),
        CommandInfo("reset", "/reset", "новая сессия"),
        CommandInfo("swarm", "/swarm [on|off]", "роить воркеров или нет"),
        CommandInfo("linux", "/linux [on|off]", "Debian как среда для команд"),
        CommandInfo("budget", "/budget [токены]", "лимит токенов на сессию"),
        CommandInfo("rules", "/rules", "показать правила прав"),
        CommandInfo("trust", "/trust <префикс команды>", "перестать спрашивать про эти команды"),
        CommandInfo("memory", "/memory [текст]", "правила проекта из AGENTS.md"),
        CommandInfo("init", "/init", "создать AGENTS.md для проекта"),
        CommandInfo("compact", "/compact", "сжать историю хода"),
        CommandInfo("model", "/model", "какая модель сейчас"),
    )

    /**
     * Свои команды человек пишет в настройках построчно:
     *   имя | описание | текст-подстановка с плейсхолдером ARGUMENTS после знака доллара
     */
    fun custom(text: String): List<CommandInfo> =
        text.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") && it.contains("|") }
            .mapNotNull { line ->
                val parts = line.split("|").map { it.trim() }
                val name = parts[0].removePrefix("/").trim().lowercase()
                if (name.isEmpty()) return@mapNotNull null
                CommandInfo(
                    name = name,
                    usage = "/" + name,
                    description = parts.getOrNull(1)?.take(80).orEmpty().ifBlank { "своя команда" },
                    template = parts.drop(2).joinToString(" | ").trim().ifEmpty { null },
                )
            }
            .toList()

    fun all(customText: String): List<CommandInfo> {
        val custom = custom(customText)
        val names = custom.map { it.name }.toSet()
        return (custom + builtIn.filter { it.name !in names }).sortedBy { it.name }
    }

    fun parse(input: String): ParsedCommand? {
        val text = input.trim()
        if (!text.startsWith("/")) return null
        val body = text.removePrefix("/")
        if (body.isBlank()) return null
        val parts = body.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val name = parts.firstOrNull()?.lowercase()?.removeSuffix(":") ?: return null
        if (name.isEmpty()) return null
        return ParsedCommand(name = name, args = parts.drop(1), raw = text)
    }

    /** Подсказка в поле ввода: префикс без слэша тоже подходит. */
    fun match(query: String, list: List<CommandInfo> = all("")): List<CommandInfo> {
        val prefix = query.trim().removePrefix("/").lowercase()
        if (prefix.isEmpty()) return list.take(8)
        return list.filter { it.name.startsWith(prefix) }.take(8)
    }

    fun isCommand(input: String): Boolean = input.trim().startsWith("/")

    fun expand(template: String, args: List<String>): String {
        val dollar = Char(36).toString()
        var result = template
        result = result.replace(dollar + "ARGUMENTS", args.joinToString(" "))
        for (index in 1..9) {
            result = result.replace(dollar + index, args.getOrNull(index - 1).orEmpty())
        }
        return result.trim()
    }
}