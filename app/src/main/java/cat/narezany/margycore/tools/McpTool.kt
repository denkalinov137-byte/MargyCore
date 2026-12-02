package cat.narezany.margycore.tools

import cat.narezany.margycore.mcp.McpClient
import cat.narezany.margycore.mcp.McpConfig
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Коннекторы MCP: человек описывает серверы строками "имя | url | токен",
 * а агент получает один инструмент. Права у него строгие: сеть и чужие
 * инструменты — опасное действие, спрашиваем как обычно.
 */
class McpTool(private val servers: suspend () -> String) : Tool {

    override val name = "mcp"
    override val description =
        "MCP-сервер: action=list — какие инструменты у сервера, action=call — вызвать один из них."
    override val risk = Risk.DANGEROUS
    override val parametersJson = """
        {
          "type": "object",
          "properties": {
            "action": { "type": "string", "description": "list или call" },
            "server": { "type": "string", "description": "имя сервера из настроек" },
            "tool": { "type": "string", "description": "инструмент для call" },
            "arguments": { "type": "string", "description": "аргументы инструмента как JSON" }
          },
          "required": ["action"]
        }
    """.trimIndent()

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    override suspend fun execute(ctx: ToolContext, args: JsonObject): ToolResult {
        val action = args.str("action") ?: "list"
        val config = McpConfig.parse(servers())
        if (config.isEmpty()) {
            return ToolResult.error("серверы MCP не настроены: заполни строки вида имя | url | токен")
        }
        val wanted = args.str("server")?.trim()
        val server = if (wanted.isNullOrBlank()) {
            config.first()
        } else {
            config.firstOrNull { it.name.equals(wanted, ignoreCase = true) }
                ?: return ToolResult.error("нет сервера " + wanted + ". Есть: " + config.joinToString(", ") { it.name })
        }

        val client = McpClient(server)
        val result = when (action) {
            "list" -> client.listTools()
            "call" -> {
                val tool = args.str("tool")
                if (tool.isNullOrBlank()) return ToolResult.error("для call нужен tool")
                val raw = args.str("arguments").orEmpty()
                val payload = if (raw.isBlank()) {
                    JsonObject(emptyMap())
                } else {
                    runCatching { json.parseToJsonElement(raw).jsonObject }.getOrElse { JsonObject(emptyMap()) }
                }
                client.callTool(tool, payload)
            }
            else -> false to "action бывает list или call"
        }

        val (ok, text) = result
        return if (ok) ToolResult.ok(text.take(20_000)) else ToolResult.error(text)
    }

    private fun JsonObject.str(key: String): String? =
        this[key]?.jsonPrimitive?.contentOrNull
}