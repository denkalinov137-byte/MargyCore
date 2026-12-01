package cat.narezany.margycore.tools

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

fun interface WorkerRunner {
    suspend fun run(prompt: String, role: String): String
}

/**
 * Рой — дополнительная функция, а не основной режим. Один воркер получает
 * песочницу и план-режим: он может исследовать, но не может испортить работу.
 * Вызывается только когда человек включил рой.
 */
class WorkerTool(private val runner: WorkerRunner) : Tool {

    override val name = "worker"
    override val description =
        "Запускает отдельного воркера в песочнице для большой исследовательской работы и возвращает его вывод."
    override val risk = Risk.SAFE
    override val parametersJson = """
        {
          "type": "object",
          "properties": {
            "prompt": { "type": "string", "description": "задача воркера целиком: контекст, цель, что вернуть" },
            "role": { "type": "string", "enum": ["worker", "reviewer"], "description": "роль модели для воркера" }
          },
          "required": ["prompt"]
        }
    """.trimIndent()

    override suspend fun execute(ctx: ToolContext, args: JsonObject): ToolResult {
        val prompt = args.str("prompt")?.trim() ?: return ToolResult.error("нужен prompt")
        if (prompt.length < 10) return ToolResult.error("слишком короткая задача для воркера")
        val role = when (args.str("role")?.lowercase()) {
            "reviewer", "проверка" -> "reviewer"
            else -> "worker"
        }

        val answer = runCatching { runner.run(prompt, role) }
            .getOrElse { return ToolResult.error("воркер не отработал: " + (it.message ?: it.toString())) }

        return if (answer.isBlank()) {
            ToolResult.error("воркер вернул пустой ответ")
        } else {
            ToolResult.ok(answer.trim())
        }
    }

    private fun JsonObject.str(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull
}
