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

class ReadBeforeEditTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val nl = String.fromCharCode(10)

    private fun json(vararg pairs: Pair<String, String>): JsonObject =
        JsonObject(pairs.associate { (key, value) -> key to JsonPrimitive(value) })

    private fun file(root: File, name: String, text: String): File =
        File(root, name).apply { parentFile?.mkdirs(); writeText(text) }

    private fun ctx(root: File, sandboxed: Boolean = false, state: SessionState? = null) =
        ToolContext(root, 1L, sandboxed = sandboxed, state = state)

    @Test
    fun `edit is refused until the file was read`() {
        val root = temp.newFolder("ws")
        file(root, "a.txt", "один" + nl + "два" + nl)
        val state = SessionState(1L)

        val result = runBlocking {
            EditFileTool().execute(ctx(root, state = state), json("path" to "a.txt", "old" to "два", "new" to "три"))
        }
        assertFalse(result.ok)
        assertTrue(result.content, result.content.contains("прочитай"))
        assertEquals("один" + nl + "два" + nl, File(root, "a.txt").readText())
    }

    @Test
    fun `reading first unlocks the edit`() {
        val root = temp.newFolder("ws")
        file(root, "a.txt", "один" + nl + "два" + nl)
        val state = SessionState(1L)
        val context = ctx(root, state = state)
        runBlocking { ReadFileTool().execute(context, json("path" to "a.txt")) }

        val result = runBlocking {
            EditFileTool().execute(context, json("path" to "a.txt", "old" to "два", "new" to "три"))
        }
        assertTrue(result.content, result.ok)
        assertEquals("один" + nl + "три" + nl, File(root, "a.txt").readText())
    }

    @Test
    fun `ambiguous fragment is not replaced silently`() {
        val root = temp.newFolder("ws")
        file(root, "a.txt", "x" + nl + "x" + nl + "x" + nl)
        val state = SessionState(1L)
        val context = ctx(root, state = state)
        runBlocking { ReadFileTool().execute(context, json("path" to "a.txt")) }

        val result = runBlocking {
            EditFileTool().execute(context, json("path" to "a.txt", "old" to "x", "new" to "y"))
        }
        assertFalse(result.ok)
        assertTrue(result.content, result.content.contains("replace_all"))
    }

    @Test
    fun `replace all changes every occurrence`() {
        val root = temp.newFolder("ws")
        file(root, "a.txt", "x" + nl + "x" + nl + "x" + nl)
        val state = SessionState(1L)
        val context = ctx(root, state = state)
        runBlocking { ReadFileTool().execute(context, json("path" to "a.txt")) }

        val result = runBlocking {
            EditFileTool().execute(
                context,
                json("path" to "a.txt", "old" to "x", "new" to "y", "replace_all" to "true"),
            )
        }
        assertTrue(result.content, result.ok)
        assertTrue(result.content, result.content.contains("3"))
        assertEquals("y" + nl + "y" + nl + "y" + nl, File(root, "a.txt").readText())
    }

    @Test
    fun `overwriting an unread file is refused but force lets it through`() {
        val root = temp.newFolder("ws")
        file(root, "a.txt", "старое")
        val state = SessionState(1L)
        val context = ctx(root, state = state)

        val refused = runBlocking {
            WriteFileTool().execute(context, json("path" to "a.txt", "content" to "новое"))
        }
        assertFalse(refused.ok)
        assertTrue(refused.content, refused.content.contains("прочитай"))

        val forced = runBlocking {
            WriteFileTool().execute(context, json("path" to "a.txt", "content" to "новое", "force" to "true"))
        }
        assertTrue(forced.content, forced.ok)
        assertEquals("новое", File(root, "a.txt").readText())
    }

    @Test
    fun `creating a new file does not need a prior read`() {
        val root = temp.newFolder("ws")
        val result = runBlocking {
            WriteFileTool().execute(
                ctx(root, state = SessionState(1L)),
                json("path" to "docs/new.md", "content" to "привет"),
            )
        }
        assertTrue(result.content, result.ok)
        assertTrue(result.content, result.content.contains("создан"))
    }

    @Test
    fun `without session memory the tools keep working as before`() {
        val root = temp.newFolder("ws")
        file(root, "a.txt", "один" + nl + "два" + nl)
        val result = runBlocking {
            EditFileTool().execute(ctx(root), json("path" to "a.txt", "old" to "два", "new" to "три"))
        }
        assertTrue(result.content, result.ok)
    }

    @Test
    fun `edit outside the workspace is refused`() {
        val root = temp.newFolder("ws")
        val outside = temp.newFolder("out")
        val target = File(outside, "a.txt")
        target.writeText("данные")
        val state = SessionState(1L)
        state.markRead(target.absolutePath)

        val result = runBlocking {
            EditFileTool().execute(
                ctx(root, sandboxed = true, state = state),
                json("path" to target.absolutePath, "old" to "данные", "new" to "другое"),
            )
        }
        assertFalse(result.ok)
        assertTrue(result.content, result.content.contains("вне рабочей папки"))
    }

    @Test
    fun `read reports line numbers and stops at the limit`() {
        val root = temp.newFolder("ws")
        val many = (1..30).joinToString(nl) { "строка " + it }
        file(root, "long.txt", many)
        val result = runBlocking {
            ReadFileTool().execute(ctx(root, state = SessionState(1L)), json("path" to "long.txt", "limit" to "5"))
        }
        assertTrue(result.content, result.content.startsWith("1: строка 1"))
        assertTrue(result.content, result.content.contains("5: строка 5"))
        assertTrue(result.content, !result.content.contains("6: строка 6"))
        assertTrue(result.truncated)
    }
}
