package cat.narezany.margycore.llm

import cat.narezany.margycore.data.ProviderKind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

class OpenAiProvider(
    private val client: OkHttpClient,
    baseUrl: String,
    private val apiKey: String,
    private val extraHeaders: Map<String, String> = emptyMap(),
) : LlmProvider {

    override val kind: ProviderKind = ProviderKind.OPENAI

    private val root = baseUrl.trimEnd('/')
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    override fun stream(request: CompletionRequest): Flow<Chunk> = flow {
        val http = Request.Builder()
            .url("$root/chat/completions")
            .post(encode(request).toRequestBody(JSON_MEDIA))
            .header("Authorization", "Bearer $apiKey")
            .header("Accept", "text/event-stream")
            .apply { extraHeaders.forEach { (name, value) -> header(name, value) } }
            .build()

        var finished = false
        try {
            client.newCall(http).execute().use { response ->
                if (!response.isSuccessful) {
                    emit(Chunk.Failure(response.code, response.body?.string().orEmpty()))
                    return@use
                }
                val source = response.body?.source()
                if (source == null) {
                    emit(Chunk.Failure(0, "пустое тело ответа"))
                    return@use
                }
                while (true) {
                    val line = source.readUtf8Line() ?: break
                    if (!line.startsWith("data:")) continue
                    val data = line.substring(5).trim()
                    if (data.isEmpty()) continue
                    if (data == "[DONE]") break
                    parse(data).forEach { chunk ->
                        if (chunk is Chunk.Finish) finished = true
                        emit(chunk)
                    }
                }
            }
        } catch (t: Throwable) {
            emit(Chunk.Failure(0, t.message ?: t.toString()))
        }
        if (!finished) emit(Chunk.Finish(null))
    }

    override suspend fun listModels(): List<String> {
        val http = Request.Builder()
            .url("$root/models")
            .header("Authorization", "Bearer $apiKey")
            .apply { extraHeaders.forEach { (name, value) -> header(name, value) } }
            .build()
        return runCatching {
            client.newCall(http).execute().use { response ->
                if (!response.isSuccessful) return emptyList()
                val body = response.body?.string() ?: return emptyList()
                val array = runCatching { json.parseToJsonElement(body).jsonObject["data"].asArr() }
                    .getOrNull() ?: return emptyList()
                array.mapNotNull { it.asObj()?.get("id").asStr() }
            }
        }.getOrDefault(emptyList())
    }

    private fun encode(request: CompletionRequest): String = buildJsonObject {
        put("model", request.model)
        put("stream", true)
        put("stream_options", buildJsonObject { put("include_usage", true) })
        put("max_tokens", request.maxTokens)
        request.temperature?.let { put("temperature", it) }

        putJsonArray("messages") {
            request.system?.let { text ->
                add(buildJsonObject {
                    put("role", "system")
                    put("content", text)
                })
            }
            request.messages.forEach { message ->
                add(buildJsonObject {
                    put("role", message.role)
                    put("content", message.content)
                    if (message.role == "tool") {
                        message.toolCallId?.let { put("tool_call_id", it) }
                    }
                    if (message.toolCalls.isNotEmpty()) {
                        putJsonArray("tool_calls") {
                            message.toolCalls.forEach { call ->
                                add(buildJsonObject {
                                    put("id", call.id)
                                    put("type", "function")
                                    put("function", buildJsonObject {
                                        put("name", call.name)
                                        put("arguments", call.argumentsJson)
                                    })
                                })
                            }
                        }
                    }
                })
            }
        }

        if (request.tools.isNotEmpty()) {
            putJsonArray("tools") {
                request.tools.forEach { tool ->
                    add(buildJsonObject {
                        put("type", "function")
                        put("function", buildJsonObject {
                            put("name", tool.name)
                            put("description", tool.description)
                            put("parameters", json.parseToJsonElement(tool.parametersJson))
                        })
                    })
                })
            }
        }
    }.toString()

    private fun parse(data: String): List<Chunk> {
        val root = runCatching { json.parseToJsonElement(data).asObj() }.getOrNull()
            ?: return emptyList()
        val out = mutableListOf<Chunk>()

        root["error"]?.let { error ->
            out += Chunk.Failure(0, error.toString())
            return out
        }

        root["usage"].asObj()?.let { usage ->
            val input = usage["prompt_tokens"].asInt() ?: 0
            val output = usage["completion_tokens"].asInt() ?: 0
            if (input > 0 || output > 0) out += Chunk.Usage(input, output)
        }

        val choice = root["choices"].asArr()?.firstOrNull().asObj() ?: return out

        choice["delta"].asObj()?.let { delta ->
            delta["content"].asStr()
                ?.takeIf { it.isNotEmpty() }
                ?.let { out += Chunk.Text(it) }

            (delta["reasoning_content"] ?: delta["reasoning"]).asStr()
                ?.takeIf { it.isNotEmpty() }
                ?.let { out += Chunk.Reasoning(it) }

            delta["tool_calls"].asArr()?.forEachIndexed { position, element ->
                val call = element.asObj() ?: return@forEachIndexed
                val index = call["index"].asInt() ?: position
                val function = call["function"].asObj()
                out += Chunk.ToolCallDelta(
                    index = index,
                    id = call["id"].asStr(),
                    name = function?.get("name").asStr(),
                    args = function?.get("arguments").asStr(),
                )
            }
        }

        choice["finish_reason"].asStr()?.let { out += Chunk.Finish(it) }
        return out
    }

    private companion object {
        val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }
}
