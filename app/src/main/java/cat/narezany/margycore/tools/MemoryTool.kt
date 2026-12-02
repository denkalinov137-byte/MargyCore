package cat.narezany.margycore.tools

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/**
 * Память проекта: агент сам записывает решения и найденные факты,
 * чтобы через десять ходов не открывать тот же вопрос заново.
 * Файл лежит в рабочей папке и читается в каждом ходу.
 */
class MemoryTool : Tool {

    override val name = "remember"
    override val description =
        "Записывает решение или заметку в память проекта (.margycore/memory.md). Коротко и по делу."
    override val risk = Risk.WRITE
    override val parametersJson = """
        {
          "type": "object",
          "properties": {
            "note": { "type": "string", "description": "что запомнить: факт, решение или запрет" }
          },
          "required": ["note"]
        }
    """.trimIndent()

    override suspend fun execute(ctx: ToolContext, args: JsonObject): ToolResult {
        val note = args.str("note")?.trim()
        if (note.isNullOrBlank()) return ToolResult.error("нужен note: что запомнить")
        if (note.length > 4_000) return ToolResult.error("заметка слишком длинная: уложись в 4000 символов")

        val file = File(ctx.workspace, ".margycore/memory.md")
        file.parentFile?.mkdirs()
        ctx.recorder?.capture(file)
        val written = runCatching { file.appendText("- " + note + Char(10)) }
        if (written.isFailure) {
            return ToolResult.error("не удалось записать: " + (written.exceptionOrNull()?.message ?: "ошибка"))
        }
        return ToolResult.ok("запомнил: " + note.take(160))
    }

    private fun JsonObject.str(key: String): String? =
        this[key]?.jsonPrimitive?.contentOrNull
}