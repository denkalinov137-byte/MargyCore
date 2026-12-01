package cat.narezany.margycore.tools

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Иногда дешевле спросить, чем гадать: выбор варианта, уточнение пути,
 * подтверждение спорного решения. Вопрос показывается человеку как диалог.
 */
class AskUserTool : Tool {

    override val name = "ask_user"
    override val description =
        "Задаёт человеку вопрос с вариантами ответа, когда развилка важнее догадки."
    override val risk = Risk.SAFE
    override val parametersJson = """
        {
          "type": "object",
          "properties": {
            "question": { "type": "string", "description": "вопрос" },
            "header": { "type": "string", "description": "короткая подпись вопроса" },
            "options": { "type": "string", "description": "варианты: JSON-массив или по одному на строку" },
            "multi": { "type": "boolean", "description": "можно выбрать несколько вариантов" }
          },
          "required": ["question"]
        }
    """.trimIndent()

    override suspend fun execute(ctx: ToolContext, args: JsonObject): ToolResult {
        val asker = ctx.question ?: return ToolResult.error("человек сейчас не может ответить")
        val text = args.str("question")?.trim() ?: return ToolResult.error("нужен question")
        if (text.isEmpty()) return ToolResult.error("вопрос пустой")

        val header = args.str("header")?.trim()?.take(40) ?: "Уточнение"
        val options = parseOptions(args.str("options"))
        val multi = args["multi"]?.jsonPrimitive?.contentOrNull == "true"

        val answer = runCatching { asker.ask(listOf(Question(text, header, options, multi))) }
            .getOrElse { return ToolResult.error("вопрос не дошёл: " + (it.message ?: it.toString())) }

        return if (answer.isNullOrBlank()) {
            ToolResult.error("человек не ответил")
        } else {
            ToolResult.ok(answer.trim())
        }
    }

    private fun parseOptions(raw: String?): List<QuestionOption> {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return emptyList()
        if (text.startsWith("[")) {
            val parsed = runCatching { Json.parseToJsonElement(text) as? JsonArray }.getOrNull() ?: return emptyList()
            return parsed.mapNotNull { element ->
                val primitive = element as? kotlinx.serialization.json.JsonPrimitive
                val value = primitive?.contentOrNull ?: return@mapNotNull null
                QuestionOption(value.take(120), "")
            }
        }
        return text.lines()
            .map { it.trim().removePrefix("-").trim() }
            .filter { it.isNotEmpty() }
            .map { QuestionOption(it.take(120), "") }
    }

    private fun JsonObject.str(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull
}
