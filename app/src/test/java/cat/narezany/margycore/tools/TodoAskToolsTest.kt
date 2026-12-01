package cat.narezany.margycore.tools

import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TodoAskToolsTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val quote = String.fromCharCode(34)

    private fun json(vararg pairs: Pair<String, String>): JsonObject =
        JsonObject(pairs.associate { (key, value) -> key to JsonPrimitive(value) })

    private fun workspace(): File = temp.newFolder("ws")

    private class Asker(private val answer: String) : QuestionAsker {
        var asked: List<Question>? = null
        override suspend fun ask(questions: List<Question>): String {
            asked = questions
            return answer
        }
    }

    @Test
    fun `todo lifecycle moves through statuses`() {
        val state = SessionState(1L)
        val ctx = ToolContext(workspace(), 1L, state = state)
        val tool = TodoTool()

        val added = runBlocking { tool.execute(ctx, json("action" to "add", "text" to "написать тест")) }
        assertTrue(added.ok)
        assertTrue(added.content, added.content.contains("написать тест"))

        val id = state.todos().first().id
        runBlocking { tool.execute(ctx, json("action" to "start", "id" to id)) }
        assertEquals(TodoStatus.IN_PROGRESS, state.todos().first().status)

        runBlocking { tool.execute(ctx, json("action" to "done", "id" to id)) }
        assertEquals(TodoStatus.DONE, state.todos().first().status)
        assertEquals(1 to 1, state.progress())
    }

    @Test
    fun `todo replace rebuilds the list`() {
        val state = SessionState(1L)
        state.addTodo("старая")
        val ctx = ToolContext(workspace(), 1L, state = state)

        val result = runBlocking {
            TodoTool().execute(ctx, json("action" to "replace", "items" to "- первый шаг" + "\n" + "второй шаг"))
        }
        assertTrue(result.ok)
        assertEquals(2, state.todos().size)
        assertEquals("первый шаг", state.todos()[0].text)
        assertEquals("второй шаг", state.todos()[1].text)
    }

    @Test
    fun `todo unknown id and action are errors`() {
        val ctx = ToolContext(workspace(), 1L, state = SessionState(1L))
        assertFalse(TodoTool().let { runBlocking { it.execute(ctx, json("action" to "done", "id" to "t999")) }.ok })
        assertFalse(TodoTool().let { runBlocking { it.execute(ctx, json("action" to "explode")) }.ok })
        assertFalse(TodoTool().let { runBlocking { it.execute(ctx, json("action" to "add")) }.ok })
    }

    @Test
    fun `todo needs session memory`() {
        val ctx = ToolContext(workspace(), 1L)
        val result = runBlocking { TodoTool().execute(ctx, json("action" to "list")) }
        assertFalse(result.ok)
    }

    @Test
    fun `todo renders marks the human can read`() {
        val state = SessionState(1L)
        val first = state.addTodo("сделать")
        state.setTodoStatus(first.id, TodoStatus.DONE)
        val rendered = state.renderTodos()
        assertTrue(rendered, rendered.contains("[x]"))
        assertTrue(rendered, rendered.contains("сделать"))
    }

    @Test
    fun `ask user returns the answer and shows the question`() {
        val asker = Asker("второй вариант")
        val ctx = ToolContext(workspace(), 1L, question = asker)
        val result = runBlocking {
            AskUserTool().execute(
                ctx,
                json("question" to "какой путь?", "header" to "выбор", "options" to "первый вариант" + "\n" + "второй вариант"),
            )
        }
        assertTrue(result.ok)
        assertEquals("второй вариант", result.content)
        val question = asker.asked?.firstOrNull()
        assertNotNull(question)
        assertEquals("какой путь?", question?.text)
        assertEquals(2, question?.options?.size)
        assertEquals("выбор", question?.header)
    }

    @Test
    fun `ask user parses json options`() {
        val asker = Asker("ok")
        val ctx = ToolContext(workspace(), 1L, question = asker)
        val raw = "[" + quote + "да" + quote + "," + quote + "нет" + quote + "]"
        val result = runBlocking { AskUserTool().execute(ctx, json("question" to "продолжать?", "options" to raw)) }
        assertTrue(result.ok)
        assertEquals(listOf("да", "нет"), asker.asked?.firstOrNull()?.options?.map { it.label })
    }

    @Test
    fun `ask user without a human is an error`() {
        val ctx = ToolContext(workspace(), 1L)
        val result = runBlocking { AskUserTool().execute(ctx, json("question" to "есть кто?")) }
        assertFalse(result.ok)
    }

    @Test
    fun `ask user refuses an empty question`() {
        val ctx = ToolContext(workspace(), 1L, question = Asker("ок"))
        assertFalse(runBlocking { AskUserTool().execute(ctx, json("question" to "   ")).ok })
        assertFalse(runBlocking { AskUserTool().execute(ctx, json("header" to "без вопроса")).ok })
    }

    @Test
    fun `render ui stores a card the interface can draw`() {
        val state = SessionState(1L)
        val ctx = ToolContext(workspace(), 1L, state = state)
        val blocks = "[{" + quote + "type" + quote + ":" + quote + "text" + quote + "," + quote + "text" + quote + ":" + quote + "готово" + quote + "}]"
        val result = runBlocking { RenderUiTool().execute(ctx, json("title" to "итог", "blocks" to blocks)) }
        assertTrue(result.ok)
        assertTrue(result.content, result.content.contains(RenderUi.MARKER))
        val card = state.ui()
        assertNotNull(card)
        assertTrue(card.orEmpty(), card.orEmpty().contains("готово"))
    }

    @Test
    fun `render ui rejects unknown blocks and garbage`() {
        val ctx = ToolContext(workspace(), 1L, state = SessionState(1L))
        val bad = "[{" + quote + "type" + quote + ":" + quote + "fireworks" + quote + "}]"
        val unknown = runBlocking { RenderUiTool().execute(ctx, json("blocks" to bad)) }
        assertFalse(unknown.ok)
        assertTrue(unknown.content, unknown.content.contains("fireworks"))
        assertFalse(runBlocking { RenderUiTool().execute(ctx, json("blocks" to "не json")).ok })
        assertFalse(runBlocking { RenderUiTool().execute(ctx, json("blocks" to "[]")).ok })
        assertFalse(runBlocking { RenderUiTool().execute(ctx, json("title" to "без блоков")).ok })
    }

    @Test
    fun `render ui marker is found in tool output`() {
        assertNull(RenderUi.payloadOf("обычный вывод"))
        val payload = RenderUi.payloadOf(RenderUi.MARKER + " " + "{" + quote + "blocks" + quote + ":[]}")
        assertNotNull(payload)
    }

    @Test
    fun `worker tool requires a real task`() {
        val runner = WorkerRunner { prompt, role -> "вывод " + role + " по " + prompt.take(5) }
        val ctx = ToolContext(workspace(), 1L)
        assertFalse(runBlocking { WorkerTool(runner).execute(ctx, json("prompt" to "кратко")).ok })
        assertFalse(runBlocking { WorkerTool(runner).execute(ctx, json("role" to "worker")).ok })
        val ok = runBlocking { WorkerTool(runner).execute(ctx, json("prompt" to "разобрать модуль авторизации", "role" to "reviewer")) }
        assertTrue(ok.ok)
        assertTrue(ok.content, ok.content.contains("reviewer"))
    }

    @Test
    fun `worker failure is reported as an error`() {
        val runner = WorkerRunner { _, _ -> error("нет сети") }
        val result = runBlocking { WorkerTool(runner).execute(ToolContext(workspace(), 1L), json("prompt" to "длинная задача для воркера")) }
        assertFalse(result.ok)
        assertTrue(result.content, result.content.contains("нет сети"))
    }
}
