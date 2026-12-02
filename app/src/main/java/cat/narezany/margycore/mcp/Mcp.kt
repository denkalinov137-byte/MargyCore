package cat.narezany.margycore.mcp

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * MCP — обычный JSON-RPC: отправили запрос, разобрали ответ.
 * Ответ бывает и чистым JSON, и SSE-потоком, поэтому парсер понимает оба.
 */

data class McpServer(val name: String, val url: String, val token: String)

object McpConfig {

    /** Человек пишет серверы построчно: имя | url | токен (токен необязателен). */
    fun parse(text: String): List<McpServer> =
        text.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") && it.contains("|") }
            .mapNotNull { line ->
                val parts = line.split("|").map { it.trim() }
                val name = parts.getOrNull(0).orEmpty()
                val url = parts.getOrNull(1).orEmpty()
                if (name.isEmpty() || url.isEmpty()) null else McpServer(name, url, parts.getOrNull(2).orEmpty())
            }
            .toList()

    fun request(id: Long, method: String, params: JsonObject?): String {
        val body = buildJsonObject {
            put("jsonrpc", JsonPrimitive("2.0"))
            put("id", JsonPrimitive(id))
            put("method", JsonPrimitive(method))
            if (params != null) put("params", params)
        }
        return body.toString()
    }

    /** Последний data: из SSE-потока или сам текст, если это уже JSON. */
    fun payload(body: String): String? {
        val trimmed = body.trim()
        if (trimmed.startsWith("{")) return trimmed
        var last: String? = null
        for (line in trimmed.split(Char(10))) {
            val cut = line.trim()
            if (cut.startsWith("data:")) last = cut.removePrefix("data:").trim()
        }
        return last
    }

    /** Достаём текст результата: content имеет вид [{type: text, text: ...}]. */
    fun textOf(result: String): Pair<Boolean, String> {
        val element = runCatching { Json.parseToJsonElement(result).jsonObject }.getOrNull()
            ?: return false to "ответ сервера не JSON"
        val error = runCatching { element["error"]?.jsonObject }.getOrNull()
        if (error != null) {
            val message = error["message"]?.jsonPrimitive?.contentOrNull ?: "ошибка сервера"
            return false to message
        }
        val payload = runCatching { element["result"]?.jsonObject }.getOrNull()
            ?: return false to "в ответе нет result"
        val failed = payload["isError"]?.jsonPrimitive?.contentOrNull == "true"
        val content = runCatching { payload["content"]?.jsonArray }.getOrNull()
            ?: return !failed to payload.toString()
        val texts = content.mapNotNull { item ->
            val obj = runCatching { item.jsonObject }.getOrNull() ?: return@mapNotNull null
            if (obj["type"]?.jsonPrimitive?.contentOrNull != "text") return@mapNotNull null
            obj["text"]?.jsonPrimitive?.contentOrNull
        }
        return !failed to texts.joinToString(Char(10).toString())
    }
}