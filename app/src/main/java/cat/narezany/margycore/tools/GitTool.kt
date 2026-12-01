package cat.narezany.margycore.tools

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/**
 * git как отдельный инструмент: права считаются по подкоманде, поэтому
 * "status" и "diff" проходят молча, а "commit" или "push" спрашиваются.
 * Оболочка для запуска не нужна, человек видит обычную git-команду.
 */
class GitTool(
    private val runner: ProcessRunner = SystemProcessRunner(),
    private val launcher: ShellLauncher = AndroidSh,
    private val gitBinary: String = "git",
    private val maxOutput: Int = 40_000,
) : Tool {

    override val name = "git"
    override val description =
        "Работает с git в рабочей папке: status, diff, log, add, commit. Команду писать без слова git."
    override val risk = Risk.DANGEROUS
    override val parametersJson = """
        {
          "type": "object",
          "properties": {
            "command": { "type": "string", "description": "подкоманда git, например status -s или commit -m сообщение" },
            "cwd": { "type": "string", "description": "папка репозитория, по умолчанию рабочая папка" },
            "timeout_seconds": { "type": "integer", "description": "сколько секунд ждать, по умолчанию 60" }
          },
          "required": ["command"]
        }
    """.trimIndent()

    override suspend fun execute(ctx: ToolContext, args: JsonObject): ToolResult {
        val raw = args.str("command")?.trim() ?: return ToolResult.error("нужен command")
        val command = raw.removePrefix("git").trim()
        if (command.isEmpty()) return ToolResult.error("нужна подкоманда git")
        if (command.length > 8_000) return ToolResult.error("команда слишком длинная")

        val cwd = try {
            PathGuard.resolve(ctx, args.str("cwd") ?: ".")
        } catch (e: PathOutsideWorkspaceException) {
            return ToolResult.error(e.message ?: "путь вне рабочей папки")
        }
        if (!cwd.isDirectory) return ToolResult.error("нет такой папки: " + (args.str("cwd") ?: "."))

        val timeout = (args.str("timeout_seconds")?.toLongOrNull() ?: 60L).coerceIn(1, 600)
        val temp = File(ctx.workspace, ".margycore-tmp").apply { mkdirs() }
        val environment = mapOf(
            "HOME" to ctx.workspace.absolutePath,
            "TMPDIR" to temp.absolutePath,
            "PATH" to "/system/bin:/system/xbin:/vendor/bin",
            "GIT_TERMINAL_PROMPT" to "0",
            "LANG" to "C.UTF-8",
        )

        val output = runCatching {
            runner.run(launcher.argv(gitBinary + " " + command), cwd, environment, timeout * 1000)
        }.getOrElse { return ToolResult.error("git не запустился: " + (it.message ?: it.toString())) }

        if (output.stderr.contains("not a git repository")) {
            return ToolResult.error("в этой папке нет git-репозитория: " + output.stderr.trim().take(300))
        }

        val body = StringBuilder()
        body.append("exit ").append(output.exitCode)
        if (output.timedOut) body.append(" (по таймауту ").append(timeout).append("c)")
        body.append('\n')

        val stdout = cap(output.stdout)
        val stderr = cap(output.stderr)
        if (stdout.first.isNotBlank()) body.append("out:\n").append(stdout.first).append('\n')
        if (stderr.first.isNotBlank()) body.append("err:\n").append(stderr.first).append('\n')
        if (stdout.first.isBlank() && stderr.first.isBlank()) body.append("(вывода нет)")

        return ToolResult.ok(body.toString().trimEnd(), stdout.second || stderr.second)
    }

    private fun cap(text: String): Pair<String, Boolean> {
        if (text.length <= maxOutput) return text to false
        val head = text.take(maxOutput / 2)
        val tail = text.takeLast(maxOutput / 4)
        val skipped = text.length - head.length - tail.length
        return (head + "\n… пропущено " + skipped + " символов …\n" + tail) to true
    }

    private fun JsonObject.str(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull
}
