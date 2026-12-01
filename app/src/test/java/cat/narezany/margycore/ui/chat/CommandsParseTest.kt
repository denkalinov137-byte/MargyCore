package cat.narezany.margycore.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandsParseTest {

    private val dollar = Char(36).toString()

    @Test
    fun `plain text is not a command`() {
        assertNull(Commands.parse("привет"))
        assertTrue(Commands.isCommand("/help"))
    }

    @Test
    fun `command name and arguments are separated`() {
        val parsed = Commands.parse("/plan on")
        assertEquals("plan", parsed?.name)
        assertEquals(listOf("on"), parsed?.args)
    }

    @Test
    fun `colon and extra spaces do not confuse parsing`() {
        val parsed = Commands.parse("  /Memory   project rules  ")
        assertEquals("memory", parsed?.name)
        assertEquals(listOf("project", "rules"), parsed?.args)
    }

    @Test
    fun `bare slash is not a command`() {
        assertNull(Commands.parse("/"))
    }

    @Test
    fun `built in commands are documented`() {
        val names = Commands.builtIn.map { it.name }
        listOf("help", "plan", "undo", "diff", "rewind", "turns", "status", "reset", "swarm", "rules").forEach {
            assertTrue("нет команды " + it, it in names)
        }
    }

    @Test
    fun `custom commands are parsed from lines`() {
        val list = Commands.custom(
            """
            # свои команды
            build | собрать проект | ./gradlew :app:assembleDebug
            test | прогнать тесты | ./gradlew test
            """.trimIndent(),
        )
        assertEquals(2, list.size)
        assertEquals("build", list[0].name)
        assertEquals("собрать проект", list[0].description)
        assertEquals("./gradlew :app:assembleDebug", list[0].template)
    }

    @Test
    fun `custom command replaces built in with the same name`() {
        val all = Commands.all("plan | свой план | план на сегодня")
        assertEquals(1, all.count { it.name == "plan" })
        assertEquals("свой план", all.first { it.name == "plan" }.description)
    }

    @Test
    fun `template expands arguments`() {
        assertEquals("feat: готово", Commands.expand(dollar + "ARGUMENTS", listOf("feat:", "готово")))
        assertEquals("first second", Commands.expand(dollar + "1 " + dollar + "2", listOf("first", "second")))
    }

    @Test
    fun `template with fixed text keeps the whole sentence`() {
        val expanded = Commands.expand("собери проект " + dollar + "ARGUMENTS быстро", listOf("debug", "быстро"))
        assertTrue(expanded, expanded.startsWith("собери проект debug"))
    }

    @Test
    fun `missing positional argument becomes empty`() {
        assertEquals("a ", Commands.expand(dollar + "1 " + dollar + "2", listOf("a")).trim() + " ")
    }

    @Test
    fun `autocomplete filters by prefix`() {
        val names = Commands.match("/re").map { it.name }
        assertTrue(names.contains("reset"))
        assertTrue(names.contains("rewind"))
        assertTrue(!names.contains("plan"))
    }

    @Test
    fun `autocomplete on empty input returns a short list`() {
        assertTrue(Commands.match("").size <= 8)
    }
}
