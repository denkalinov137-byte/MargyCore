package cat.narezany.margycore.mcp

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/**
 * Клиент одного MCP-сервера. Никакой магии: отправили JSON-RPC, разобрали ответ.
 * Ошибки не прячем: HTTP-код и текст ответа человек видит в карточке инструмента.
 */
class McpClient(private val server: McpServer) {

    private var counter = 0L

    suspend fun listTools(): Pair<Boolean, String> = request("tools/list", null)

    suspend fun callTool(name: String, arguments: JsonObject): Pair<Boolean, String> =
        request("tools/call", buildJsonObject {
            put("name", JsonPrimitive(name))
            put("arguments", arguments)
        })

    private suspend fun request(method: String, params: JsonObject?): Pair<Boolean, String> =
        withContext(Dispatchers.IO) {
            runCatching {
                counter += 1
                val body = McpConfig.request(counter, method, params)
                val connection = java.net.URL(server.url).openConnection() as java.net.HttpURLConnection
                connection.requestMethod = "POST"
                connection.connectTimeout = 15_000
                connection.readTimeout = 60_000
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.setRequestProperty("Accept", "application/json, text/event-stream")
                if (server.token.isNotBlank()) {
                    connection.setRequestProperty("Authorization", "Bearer " + server.token)
                }
                connection.outputStream.use { out -> out.write(body.toByteArray()) }
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val text = stream?.bufferedReader()?.use { reader -> reader.readText() }.orEmpty()
                connection.disconnect()
                if (code !in 200..299) return@runCatching false to ("HTTP " + code + ": " + text.take(300))
                val payload = McpConfig.payload(text) ?: return@runCatching false to "пустой ответ"
                McpConfig.textOf(payload)
            }.getOrElse { false to ("сеть не дала ответа: " + (it.message ?: it.toString())) }
        }
}