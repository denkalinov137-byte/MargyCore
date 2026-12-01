package cat.narezany.margycore.tools

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Сборка или dev-сервер не должны вешать весь ход: процесс уходит в фон,
 * вывод читается частями, процесс можно остановить.
 */
class ShellBgTool : Tool {

    override val name = "shell_bg"
    override val description = "Запускает команду в фоне и сразу возвращает идентификатор процесса."
    override val risk = Risk.DANGEROUS
    override val parametersJson = """
        {
          "type": "object",
          "properties": {
            "command": { "type": "string", "description": "команда для /system/bin/sh -c" },
            "cwd": { "type": "string", "description": "папка запуска" }
          },
          "required": ["command"]
        }
    """.trimIndent()

    override suspend fun execute(ctx: ToolContext, args: JsonObject): ToolResult {
        val state = ctx.state ?: return ToolResult.error("нет памяти сессии для фоновых процессов")
        val command = args.str("command")?.trim() ?: return ToolResult.error("нужен command")
        if (command.isEmpty()) return ToolResult.error("команда пустая")

        val cwd = try {
            PathGuard.resolve(ctx, args.str("cwd") ?: ".")
        } catch (e: PathOutsideWorkspaceException) {
            return ToolResult.error(e.message ?: "путь вне рабочей папки")
        }
        if (!cwd.isDirectory) return ToolResult.error("нет такой папки: " + (args.str("cwd") ?: "."))

        val entry = runCatching { state.startProcess(command, cwd) }
            .getOrElse { return ToolResult.error("не удалось запустить: " + (it.message ?: it.toString())) }

        return ToolResult.ok("запущен процесс " + entry.id + ": " + command)
    }

    private fun JsonObject.str(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull
}

class ShellOutputTool : Tool {

    override val name = "shell_output"
    override val description = "Показывает вывод фонового процесса и его состояние."
    override val risk = Risk.SAFE
    override val parametersJson = """
        {
          "type": "object",
          "properties": {
            "id": { "type": "string", "description": "идентификатор процесса" },
            "tail": { "type": "integer", "description": "сколько последних строк вернуть" }
          },
          "required": ["id"]
        }
    """.trimIndent()

    override suspend fun execute(ctx: ToolContext, args: JsonObject): ToolResult {
        val state = ctx.state ?: return ToolResult.error("нет памяти сессии")
        val id = args.str("id")?.toLongOrNull() ?: return ToolResult.error("нужен id процесса")
        val entry = state.processes().get(id) ?: return ToolResult.error("нет процесса " + id)

        val tail = (args.str("tail")?.toIntOrNull() ?: 200).coerceIn(1, 2_000)
        val lines = entry.handle.output().lines()
        val shown = if (lines.size <= tail) lines else lines.takeLast(tail)
        val status = if (entry.handle.alive()) "работает" else "завершён, код " + entry.handle.exitCode()

        return ToolResult.ok(
            "процесс " + id + " " + status + "\nкоманда: " + entry.command + "\n" +
                shown.joinToString("\n").ifEmpty { "(вывода пока нет)" },
        )
    }

    private fun JsonObject.str(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull
}

class ShellStopTool : Tool {

    override val name = "shell_stop"
    override val description = "Останавливает фоновый процесс."
    override val risk = Risk.SAFE
    override val parametersJson = """
        {
          "type": "object",
          "properties": {
            "id": { "type": "string", "description": "идентификатор процесса" }
          },
          "required": ["id"]
        }
    """.trimIndent()

    override suspend fun execute(ctx: ToolContext, args: JsonObject): ToolResult {
        val state = ctx.state ?: return ToolResult.error("нет памяти сессии")
        val id = args.str("id")?.toLongOrNull() ?: return ToolResult.error("нужен id процесса")
        if (state.processes().get(id) == null) return ToolResult.error("нет процесса " + id)
        return if (state.processes().stop(id)) {
            ToolResult.ok("процесс " + id + " остановлен")
        } else {
            ToolResult.error("не удалось остановить " + id)
        }
    }

    private fun JsonObject.str(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull
}
