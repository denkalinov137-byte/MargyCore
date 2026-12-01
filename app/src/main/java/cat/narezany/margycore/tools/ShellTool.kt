package cat.narezany.margycore.tools

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit

data class ProcessOutput(val exitCode: Int, val stdout: String, val stderr: String, val timedOut: Boolean)

/**
 * Запуск процессов вынесен в интерфейс: в тестах подставляем фейк,
 * а на устройстве крутим настоящий /system/bin/sh.
 */
interface ProcessRunner {
    suspend fun run(
        argv: List<String>,
        cwd: File,
        environment: Map<String, String>,
        timeoutMs: Long,
    ): ProcessOutput
}

class SystemProcessRunner(private val io: CoroutineDispatcher = Dispatchers.IO) : ProcessRunner {

    override suspend fun run(
        argv: List<String>,
        cwd: File,
        environment: Map<String, String>,
        timeoutMs: Long,
    ): ProcessOutput = withContext(io) {
        val builder = ProcessBuilder(argv)
        builder.directory(cwd)
        builder.redirectErrorStream(false)
        for ((key, value) in environment) builder.environment()[key] = value

        val process = runCatching { builder.start() }.getOrElse {
            return@withContext ProcessOutput(-1, "", "не удалось запустить: " + (it.message ?: it.toString()), false)
        }

        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val readers = listOf(
            thread(process.inputStream, out),
            thread(process.errorStream, err),
        )

        val finished = runCatching { process.waitFor(timeoutMs, TimeUnit.MILLISECONDS) }.getOrDefault(false)
        if (!finished) runCatching { process.destroyForcibly() }
        readers.forEach { it.join(STREAM_GRACE_MS) }
        runCatching { process.destroy() }

        ProcessOutput(
            exitCode = if (finished) runCatching { process.exitValue() }.getOrDefault(-1) else -1,
            stdout = out.toString("UTF-8"),
            stderr = err.toString("UTF-8"),
            timedOut = !finished,
        )
    }

    private fun thread(source: java.io.InputStream, target: ByteArrayOutputStream): Thread ="
        Thread { runCatching { source.copyTo(target) } }
            .apply { isDaemon = true; start() }

    private companion object {
        private const val STREAM_GRACE_MS = 1_500L
    }
}

fun interface ShellLauncher {
    fun argv(command: String): List<String>
}

object AndroidSh : ShellLauncher {
    override fun argv(command: String): List<String> =
        listOf("/system/bin/sh", "-c", command)
}

/**
 * Запуск внутри Debian-rootfs через proot. Библиотека грузится как libproot.so,
 * поэтому не нужно ни root, ни папки с приложениями.
 */
class ProotLauncher(
    private val loader: File,
    private val rootfs: File,
    private val home: String = "/root",
) : ShellLauncher {

    override fun argv(command: String): List<String> = listOf(
        loader.absolutePath,
        "-r", rootfs.absolutePath,
        "-0",
        "-b", "/dev",
        "-b", "/proc",
        "-b", "/sys",
        "-b", "/etc/resolv.conf",
        "-w", home,
        "/usr/bin/env", "sh", "-c", command,
    )
}

class ShellTool(
    private val runner: ProcessRunner = SystemProcessRunner(),
    private val launcher: ShellLauncher = AndroidSh,
    private val maxOutput: Int = 60_000,
) : Tool {

    override val name = "shell"
    override val description =
        "Выполняет shell-команду в рабочей папке. Возвращает код возврата, stdout и stderr."
    override val risk = Risk.DANGEROUS
    override val parametersJson = """
        {
          "type": "object",
          "properties": {
            "command": { "type": "string", "description": "команда для /system/bin/sh -c" },
            "cwd": { "type": "string", "description": "папка запуска, по умолчанию рабочая папка" },
            "timeout_seconds": { "type": "integer", "description": "сколько секунд ждать, по умолчанию 120" }
          },
          "required": ["command"]
        }
    """.trimIndent()

    override suspend fun execute(ctx: ToolContext, args: JsonObject): ToolResult {
        val command = args.str("command")?.trim() ?: return ToolResult.error("нужен command")
        if (command.isEmpty()) return ToolResult.error("команда пустая")
        if (command.length > 20_000) return ToolResult.error("команда слишком длинная")

        val cwd = try {
            PathGuard.resolve(ctx, args.str("cwd") ?: ".")
        } catch (e: PathOutsideWorkspaceException) {
            return ToolResult.error(e.message ?: "путь вне рабочей папки")
        }
        if (!cwd.isDirectory) return ToolResult.error("нет такой папки: " + (args.str("cwd") ?: "."))

        val timeoutSeconds = args.str("timeout_seconds")?.toLongOrNull()?.coerceIn(1, 900) ?: 120L
        val temp = File(ctx.workspace, ".margycore-tmp").apply { mkdirs() }
        val environment = mapOf(
            "HOME" to ctx.workspace.absolutePath,
            "TMPDIR" to temp.absolutePath,
            "PATH" to "/system/bin:/system/xbin:/vendor/bin",
            "LANG" to "C.UTF-8",
        )

        val output = runCatching {
            runner.run(launcher.argv(command), cwd, environment, timeoutSeconds * 1000)
        }.getOrElse { return ToolResult.error("запуск не удался: " + (it.message ?: it.toString())) }

        val body = StringBuilder()
        body.append("exit ").append(output.exitCode)
        if (output.timedOut) body.append(" (по таймауту ").append(timeoutSeconds).append("c)")
        body.append('\n')

        var truncated = false
        val stdout = cap(output.stdout)
        val stderr = cap(output.stderr)
        truncated = stdout.second || stderr.second

        if (stdout.first.isNotBlank()) body.append("out:\n").append(stdout.first).append('\n')
        if (stderr.first.isNotBlank()) body.append("err:\n").append(stderr.first).append('\n')
        if (stdout.first.isBlank() && stderr.first.isBlank()) body.append("(вывода нет)")

        return ToolResult.ok(body.toString().trimEnd(), truncated)
    }

    private fun cap(text: String): Pair<String, Boolean> {
        if (text.length <= maxOutput) return text to false
        val head = text.take(maxOutput / 2)
        val tail = text.takeLast(maxOutput / 4)
        return (head + "\n… пропущено " + (text.length - head.length - tail.length) + " символов …\n" + tail) to true
    }

    private fun JsonObject.str(key: String): String? =
        this[key]?.jsonPrimitive?.contentOrNull
}
