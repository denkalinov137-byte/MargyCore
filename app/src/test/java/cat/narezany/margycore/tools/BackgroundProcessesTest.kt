package cat.narezany.margycore.tools

import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BackgroundProcessesTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val nl = String.fromCharCode(10)

    private fun json(vararg pairs: Pair<String, String>): JsonObject =
        JsonObject(pairs.associate { (key, value) -> key to JsonPrimitive(value) })

    private class FakeHandle : BackgroundHandle {
        var alive = true
        var text = ""
        var code: Int? = null
        var stopped = false

        override fun alive(): Boolean = alive
        override fun output(): String = text
        override fun exitCode(): Int? = code
        override fun stop() {
            stopped = true
            alive = false
            code = 143
        }
    }

    private class FakeSpawner : ProcessSpawner {
        val spawned = ArrayList<Pair<String, File>>()
        val handles = ArrayList<FakeHandle>()
        override fun spawn(command: String, cwd: File): BackgroundHandle {
            val handle = FakeHandle()
            spawned += command to cwd
            handles += handle
            return handle
        }
    }

    private fun state(spawner: ProcessSpawner): SessionState = SessionState(1L, spawner)

    @Test
    fun `background start returns an id and never blocks`() {
        val spawner = FakeSpawner()
        val session = state(spawner)
        val result = runBlocking {
            ShellBgTool().execute(ToolContext(temp.newFolder("ws"), 1L, state = session), json("command" to "gradle build"))
        }
        assertTrue(result.ok)
        assertTrue(result.content, result.content.contains("запущен процесс 1"))
        assertEquals(1, spawner.spawned.size)
        assertEquals("gradle build", spawner.spawned.first().first)
    }

    @Test
    fun `output shows live log and exit state`() {
        val spawner = FakeSpawner()
        val session = state(spawner)
        val root = temp.newFolder("ws")
        runBlocking { ShellBgTool().execute(ToolContext(root, 1L, state = session), json("command" to "sleep 100")) }
        val handle = spawner.handles.first()
        handle.text = (1..50).joinToString(nl) { "лог " + it }

        val shown = runBlocking { ShellOutputTool().execute(ToolContext(root, 1L, state = session), json("id" to "1")) }
        assertTrue(shown.content, shown.content.contains("работает"))
        assertTrue(shown.content, shown.content.contains("лог 50"))

        val tail = runBlocking { ShellOutputTool().execute(ToolContext(root, 1L, state = session), json("id" to "1", "tail" to "3")) }
        assertTrue(tail.content, tail.content.contains("лог 50"))
        assertTrue(tail.content, !tail.content.contains("лог 40"))

        handle.stop()
        val done = runBlocking { ShellOutputTool().execute(ToolContext(root, 1L, state = session), json("id" to "1")) }
        assertTrue(done.content, done.content.contains("завершён, код 143"))
    }

    @Test
    fun `stop kills the process and reports it`() {
        val spawner = FakeSpawner()
        val session = state(spawner)
        val root = temp.newFolder("ws")
        runBlocking { ShellBgTool().execute(ToolContext(root, 1L, state = session), json("command" to "tail -f log")) }

        val stopped = runBlocking { ShellStopTool().execute(ToolContext(root, 1L, state = session), json("id" to "1")) }
        assertTrue(stopped.ok)
        assertTrue(spawner.handles.first().stopped)
        assertEquals(0, session.processes().running())
    }

    @Test
    fun `unknown or broken ids are errors`() {
        val session = state(FakeSpawner())
        val root = temp.newFolder("ws")
        assertFalse(runBlocking { ShellOutputTool().execute(ToolContext(root, 1L, state = session), json("id" to "42")).ok })
        assertFalse(runBlocking { ShellStopTool().execute(ToolContext(root, 1L, state = session), json("id" to "42")).ok })
        assertFalse(runBlocking { ShellOutputTool().execute(ToolContext(root, 1L, state = session), json("tail" to "5")).ok })
    }

    @Test
    fun `tools without session memory say so`() {
        val root = temp.newFolder("ws")
        assertFalse(runBlocking { ShellBgTool().execute(ToolContext(root, 1L), json("command" to "ls")).ok })
        assertFalse(runBlocking { ShellOutputTool().execute(ToolContext(root, 1L), json("id" to "1")).ok })
        assertFalse(runBlocking { ShellStopTool().execute(ToolContext(root, 1L), json("id" to "1")).ok })
    }

    @Test
    fun `empty command is refused`() {
        val session = state(FakeSpawner())
        val root = temp.newFolder("ws")
        assertFalse(runBlocking { ShellBgTool().execute(ToolContext(root, 1L, state = session), json("command" to "   ")).ok })
        assertFalse(runBlocking { ShellBgTool().execute(ToolContext(root, 1L, state = session), json("cwd" to ".")).ok })
    }

    @Test
    fun `background start stays inside the sandbox`() {
        val spawner = FakeSpawner()
        val session = state(spawner)
        val root = temp.newFolder("ws")
        val outside = temp.newFolder("out")
        val result = runBlocking {
            ShellBgTool().execute(
                ToolContext(root, 1L, sandboxed = true, state = session),
                json("command" to "ls", "cwd" to outside.absolutePath),
            )
        }
        assertFalse(result.ok)
        assertTrue(result.content, result.content.contains("вне рабочей папки"))
        assertTrue(spawner.spawned.isEmpty())
    }

    @Test
    fun `stop all releases every process`() {
        val spawner = FakeSpawner()
        val session = state(spawner)
        val root = temp.newFolder("ws")
        val context = ToolContext(root, 1L, state = session)
        runBlocking { ShellBgTool().execute(context, json("command" to "server one")) }
        runBlocking { ShellBgTool().execute(context, json("command" to "server two")) }
        assertEquals(2, session.processes().running())
        session.processes().stopAll()
        assertEquals(0, session.processes().running())
        assertEquals(2, session.processes().list().size)
    }
}
