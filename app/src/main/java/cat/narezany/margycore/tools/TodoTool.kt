package cat.narezany.margycore.tools

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * План хода должен быть виден человеку: он смотрит на полосу прогресса и понимает,
 * где агент застрял. Задачи живут в памяти сессии.
 */
class TodoTool : Tool {

    override val name = "todo"
    override val description =
        "Ведёт список задач хода. Действия: list, add, start, done, reopen, cancel, clear, replace."
    override val risk = Risk.SAFE
    override val parametersJson = """
        {
          "type": "object",
          "properties": {
            "action": { "type": "string", "enum": ["list", "add", "start", "done", "reopen", "cancel", "clear", "replace"] },
            "text": { "type": "string", "description": "текст задачи для add" },
            "items": { "type": "string", "description": "список задач построчно для replace" },
            "id": { "type": "string", "description": "идентификатор задачи" }
          },
          "required": ["action"]
        }
    """.trimIndent()

    override suspend fun execute(ctx: ToolContext, args: JsonObject): ToolResult {
        val state = ctx.state ?: return ToolResult.error("нет памяти сессии для задач")
        val action = args.str("action")?.lowercase() ?: return ToolResult.error("нужен action")

        return when (action) {
            "list" -> ToolResult.ok(state.renderTodos())

            "add" -> {
                val text = args.str("text")?.trim() ?: return ToolResult.error("нужен text")
                val todo = state.addTodo(text)
                ToolResult.ok("добавлено " + todo.id + ": " + todo.text + "\n" + state.renderTodos())
            }

            "replace" -> {
                val raw = args.str("items") ?: return ToolResult.error("нужен items")
                val next = raw.lineSequence()
                    .map { it.trim().removePrefix("-").trim() }
                    .filter { it.isNotEmpty() }
                    .mapIndexed { index, text -> Todo("t" + pad(index + 1), text, TodoStatus.PENDING) }
                    .toList()
                if (next.isEmpty()) return ToolResult.error("список пуст")
                state.replaceTodos(next)
                ToolResult.ok(state.renderTodos())
            }

            "clear" -> {
                state.clearTodos()
                ToolResult.ok("задачи очищены")
            }

            "start", "done", "reopen", "cancel" -> {
                val id = args.str("id")?.trim() ?: return ToolResult.error("нужен id")
                val status = when (action) {
                    "start" -> TodoStatus.IN_PROGRESS
                    "done" -> TodoStatus.DONE
                    "reopen" -> TodoStatus.PENDING
                    else -> TodoStatus.CANCELLED
                }
                val updated = state.setTodoStatus(id, status)
                    ?: return ToolResult.error("нет задачи " + id)
                ToolResult.ok("[" + updated.status.mark + "] " + updated.id + " " + updated.text)
            }

            else -> ToolResult.error("не знаю действие " + action)
        }
    }

    private fun pad(value: Int): String = String.format("%03d", value)

    private fun JsonObject.str(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull
}
