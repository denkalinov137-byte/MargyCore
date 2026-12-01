package cat.narezany.margycore.tools

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Модель может вернуть не простыню текста, а карточку: заголовок, список,
 * таблицу, код, прогресс. Интерфейс рисует блоки сам, текст остаётся коротким.
 */
object RenderUi {
    const val MARKER = "MARGYCORE_UI"

    val blockTypes = setOf(
        "heading", "text", "list", "ordered_list", "table", "kv", "code", "progress", "badge", "checklist",
    )

    fun payloadOf(content: String): String? {
        val index = content.indexOf(MARKER)
        if (index < 0) return null
        return content.substring(index + MARKER.length).trim().ifEmpty { null }
    }
}

class RenderUiTool : Tool {

    override val name = "render_ui"
    override val description =
        "Показывает человеку карточку вместо простыни текста. Блоки: heading, text, list, ordered_list, table, kv, code, progress, badge, checklist."
    override val risk = Risk.SAFE
    override val parametersJson = """
        {
          "type": "object",
          "properties": {
            "title": { "type": "string", "description": "заголовок карточки" },
            "blocks": { "type": "string", "description": "JSON-массив блоков, например [{\"type\":\"text\",\"text\":\"готово\"}]" }
          },
          "required": ["blocks"]
        }
    """.trimIndent()

    override suspend fun execute(ctx: ToolContext, args: JsonObject): ToolResult {
        val raw = args.str("blocks")?.trim() ?: return ToolResult.error("нужен blocks")
        val array = runCatching { Json.parseToJsonElement(raw) as? JsonArray }.getOrNull()
            ?: return ToolResult.error("blocks должен быть JSON-массивом")
        if (array.isEmpty()) return ToolResult.error("блоки пустые")
        if (array.size > 40) return ToolResult.error("слишком много блоков, максимум 40")

        val unknown = array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull "?"
            val type = obj["type"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull "?"
            if (type in RenderUi.blockTypes) null else type
        }
        if (unknown.isNotEmpty()) {
            return ToolResult.error("не знаю блоки: " + unknown.joinToString(", ") + ". доступно: " + RenderUi.blockTypes.joinToString(", "))
        }

        val title = args.str("title")?.trim()?.take(120)
        val payload = JsonObject(
            buildMap {
                if (!title.isNullOrBlank()) put("title", kotlinx.serialization.json.JsonPrimitive(title))
                put("blocks", array)
            },
        )
        val json = payload.toString()
        ctx.state?.setUi(json)
        return ToolResult.ok(RenderUi.MARKER + "\n" + json)
    }

    private fun JsonObject.str(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull
}
