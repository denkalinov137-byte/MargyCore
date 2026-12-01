package cat.narezany.margycore.tools

import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellToolTest {

    private class FakeRunner(private val output: ProcessOutput) : ProcessRunner {
        var argv: List<String> = emptyList()
        var cwd: File? = null
        var environment: Map<String, String> = emptyMap()
        var timeoutMs: Long = 0
        var calls: Int = 0

        override suspend fun run(
            argv: List<String>,
            cwd: File,
            environment: Map<String, String>,
            timeoutMs: Long,
        ): ProcessOutput {
            this.argv = argv
            this.cwd = cwd
            this.environment = environment
            this.timeoutMs = timeoutMs
            calls++
            return output
        }
    }

    private fun workspace(): File =
        File(System.getProperty("java.io.tmpdir"), "margy-shell-" + System.nanoTime()).apply { mkdirs() }

    private fun args(vararg pairs: Pair<String, String>): JsonObject =
        JsonObject(pairs.associate { (key, value) -> key to JsonPrimitive(value) })

    @Test
    fun `runs the command through sh and reports output`() {
        val workspace = workspace()
        val runner = FakeRunner(ProcessOutput(0, "hello", "", false))
        val result = runBlocking {
            ShellTool(runner).execute(ToolContext(workspace, 1L), args("command" to "ls"))
        }

        assertTrue(result.ok)
        assertTrue(result.content, result.content.contains("exit 0"))
        assertTrue(result.content, result.content.contains("hello"))
        assertEquals(listOf("/system/bin/sh", "-c", "ls"), runner.argv)
        assertEquals(workspace.canonicalFile, runner.cwd?.canonicalFile)
        assertEquals(120_000L, runner.timeoutMs)
        assertEquals(workspace.absolutePath, runner.environment["HOME"])
        assertTrue(runner.environment["PATH"].orEmpty().contains("/system/bin"))
    }

    @Test
    fun `timeout is reported as a failure of the command, not of the tool`() {
        val workspace = workspace()
        val runner = FakeRunner(ProcessOutput(-1, "", "висяк", true))
        val result = runBlocking {
            ShellTool(runner).execute(
                ToolContext(workspace, 1L),
                args("command" to "sleep 100", "timeout_seconds" to "5"),
            )
        }

        assertTrue(result.ok)
        assertTrue(result.content, result.content.contains("по таймауту"))
        assertTrue(result.content, result.content.contains("висяк"))
        assertEquals(5_000L, runner.timeoutMs)
    }

    @Test
    fun `huge output is cut and marked`() {
        val workspace = workspace()
        val noise = "x".repeat(5_000)
        val runner = FakeRunner(ProcessOutput(0, noise, "", false))
        val result = runBlocking {
            ShellTool(runner, maxOutput = 300).execute(ToolContext(workspace, 1L), args("command" to "ls"))
        }

        assertTrue(result.truncated)
        assertTrue(result.content.length < noise.length)
        assertTrue(result.content, result.content.contains("пропущено"))
    }

    @Test
    fun `empty command is rejected before any process starts`() {
        val workspace = workspace()
        val runner = FakeRunner(ProcessOutput(0, "", "", false))
        val result = runBlocking {
            ShellTool(runner).execute(ToolContext(workspace, 1L), args("command" to "   "))
        }

        assertFalse(result.ok)
        assertEquals(0, runner.calls)
    }

    @Test
    fun `sandboxed context cannot run outside the workspace`() {
        val workspace = workspace()
        val runner = FakeRunner(ProcessOutput(0, "", "", false))
        val result = runBlocking {
            ShellTool(runner).execute(
                ToolContext(workspace, 1L, sandboxed = true),
                args("command" to "ls", "cwd" to "../outside"),
            )
        }

        assertFalse(result.ok)
        assertTrue(result.content, result.content.contains("вне рабочей папки"))
        assertEquals(0, runner.calls)
    }

    @Test
    fun `missing working directory is reported`() {
        val workspace = workspace()
        val runner = FakeRunner(ProcessOutput(0, "", "", false))
        val result = runBlocking {
            ShellTool(runner).execute(ToolContext(workspace, 1L), args("command" to "ls", "cwd" to "nope"))
        }

        assertFalse(result.ok)
        assertEquals(0, runner.calls)
    }
}
