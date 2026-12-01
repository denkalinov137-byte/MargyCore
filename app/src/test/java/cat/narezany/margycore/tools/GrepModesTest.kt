package cat.narezany.margycore.tools

import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GrepModesTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun json(vararg pairs: Pair<String, String>): JsonObject =
        JsonObject(pairs.associate { (key, value) -> key to JsonPrimitive(value) })

    private fun workspace(): File {
        val root = temp.newFolder("ws")
        File(root, "src").mkdirs()
        File(root, "src/Alpha.kt").writeText("class Alpha" + "\n" + "fun alpha() = 1" + "\n")
        File(root, "src/Beta.kt").writeText("class Beta" + "\n")
        File(root, "notes.txt").writeText("alpha в заметке" + "\n")
        return root
    }

    private fun run(root: File, vararg pairs: Pair<String, String>): ToolResult =
        runBlocking { GrepTool().execute(ToolContext(root, 1L), json(*pairs)) }

    @Test
    fun `content mode returns file line and text`() {
        val result = run(workspace(), "query" to "class Alpha")
        assertTrue(result.content, result.content.contains("src/Alpha.kt:1:"))
        assertFalse(result.truncated)
    }

    @Test
    fun `files with matches returns only names`() {
        val result = run(workspace(), "query" to "alpha", "mode" to "files_with_matches", "case_insensitive" to "true")
        assertTrue(result.content, result.content.contains("src/Alpha.kt"))
        assertTrue(result.content, result.content.contains("notes.txt"))
        assertTrue(result.content, !result.content.contains("src/Beta.kt"))
        assertTrue(result.content, !result.content.contains(":1:"))
    }

    @Test
    fun `count mode counts per file and in total`() {
        val result = run(workspace(), "query" to "alpha", "mode" to "count", "case_insensitive" to "true")
        assertTrue(result.content, result.content.contains("src/Alpha.kt: 2"))
        assertTrue(result.content, result.content.contains("всего совпадений: 3"))
    }

    @Test
    fun `glob narrows the search to matching files`() {
        val result = run(
            workspace(),
            "query" to "alpha",
            "mode" to "files_with_matches",
            "case_insensitive" to "true",
            "glob" to "*.kt",
        )
        assertTrue(result.content, result.content.contains("src/Alpha.kt"))
        assertTrue(result.content, !result.content.contains("notes.txt"))
    }

    @Test
    fun `head limit cuts the output and says so`() {
        val result = run(workspace(), "query" to "alpha", "case_insensitive" to "true", "head_limit" to "1")
        assertTrue(result.truncated)
        assertTrue(result.content, result.content.lines().size <= 1)
    }

    @Test
    fun `regular expression is used when it is valid`() {
        val result = run(workspace(), "query" to "fun\\s+\\w+")
        assertTrue(result.content, result.content.contains("fun alpha"))
    }

    @Test
    fun `broken regular expression is treated as text`() {
        val result = run(workspace(), "query" to "([unclosed")
        assertTrue(result.content, result.content.contains("(ничего не найдено)"))
    }

    @Test
    fun `binary files are skipped`() {
        val root = workspace()
        File(root, "bin.dat").writeBytes(byteArrayOf(0, 1, 2, 0, 97, 0))
        val result = run(root, "query" to "alpha")
        assertTrue(result.content, result.content.contains("src/Alpha.kt"))
        assertTrue(result.content, !result.content.contains("bin.dat"))
    }
    }

    @Test
    fun `missing query is an error`() {
        val result = run(workspace(), "mode" to "count")
        assertFalse(result.ok)
    }

    @Test
    fun `glob tool finds files by name pattern`() {
        val root = workspace()
        val result = runBlocking { GlobTool().execute(ToolContext(root, 1L), json("pattern" to "*.kt")) }
        assertTrue(result.content, result.content.contains("src/Alpha.kt"))
        assertTrue(result.content, result.content.contains("src/Beta.kt"))
        assertTrue(result.content, !result.content.contains("notes.txt"))
    }
}
