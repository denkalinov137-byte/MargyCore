package cat.narezany.margycore.agent

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolPreviewTest {

    private fun json(vararg pairs: Pair<String, String>): JsonObject =
        JsonObject(pairs.associate { (key, value) -> key to JsonPrimitive(value) })

    @Test
    fun `shell preview is the command itself`() {
        val preview = ToolPreview.of("shell", json("command" to "gradle build", "timeout_seconds" to "60"))
        assertEquals("gradle build", preview)
    }

    @Test
    fun `git preview is the git command`() {
        assertEquals("commit -m готово", ToolPreview.of("git", json("command" to "commit -m готово")))
    }

    @Test
    fun `file preview shows the path`() {
        val args = json("path" to "app/src/Main.kt", "old" to "a", "new" to "b")
        assertEquals("app/src/Main.kt", ToolPreview.of("edit_file", args))
    }

    @Test
    fun `newlines do not break the confirmation card`() {
        val preview = ToolPreview.of("shell", json("command" to "echo one\ntwo"))
        assertTrue(preview, !preview.contains("\n"))
    }

    @Test
    fun `preview is cut when it is too long`() {
        val preview = ToolPreview.of("shell", json("command" to "x".repeat(2_000)))
        assertTrue(preview, preview.length <= 400)
    }

    @Test
    fun `unknown tool falls back to raw arguments`() {
        val preview = ToolPreview.of("weird", json("alpha" to "beta"))
        assertTrue(preview, preview.contains("alpha"))
    }
}
