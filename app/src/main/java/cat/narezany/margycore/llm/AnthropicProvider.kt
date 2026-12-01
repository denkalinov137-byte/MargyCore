package cat.narezany.margycore.llm

import cat.narezany.margycore.data.ProviderKind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

class AnthropicProvider(
    private val client: OkHttpClient,
    baseUrl: String,
    private val apiKey: String,
    private val extraHeaders: Map<String, String> = emptyMap(),
) : LlmProvider {

    override val kind: ProviderKind = ProviderKind.ANTHROPIC

    private val root = baseUrl.trimEnd('/')
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    override fun stream(request: CompletionRequest): Flow<Chunk> = flow {
        val http = Request.Builder()
            .url("$root/v1/messages")
            .post(encode(request).toRequestBody(JSON_MEDIA))
            .header("x-api-key", apiKey)
            .header("anthropic-version", API_VERSION)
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

    private fun encode(request: CompletionRequest): String = buildJsonObject {
        put("model", request.model)
        put("max_tokens", request.maxTokens)
        put("stream", true)
        request.temperature?.let { put("temperature", it) }
        request.system?.let { put("system", it) }

        putJsonArray("messages") {
            request.messages.forEach { message ->
                when {
                    message.role == "tool" -> add(buildJsonObject {
                        put("role", "user")
                        putJsonArray("content") {
                            add(buildJsonObject {
                                put("type", "tool_result")
                                put("tool_use_id", message.toolCallId ?: "")
                                put("content", message.content)
                            })
                        }
                    })

                    message.toolCalls.isNotEmpty() -> add(buildJsonObject {
                        put("role", "assistant")
                        putJsonArray("content") {
                            if (message.content.isNotBlank()) {
                                add(buildJsonObject {
                                    put("type", "text")
                                    put("text", message.content)
                                })
                            }
                            message.toolCalls.forEach { call ->
                                add(buildJsonObject {
                                    put("type", "tool_use")
                                    put("id", call.id)
                                    put("name", call.name)
                                    put("input", parseObject(call.argumentsJson))
                                })
                            }
                        }
                    })

                    else -> add(buildJsonObject {
                        put("role", message.role)
                        putJsonArray("content") {
                            add(buildJsonObject {
                                put("type", "text")
                                put("text", message.content)
                            })
                        }
                    })
                }
            }
        }

        if (request.tools.isNotEmpty()) {
            putJsonArray("tools") {
                request.tools.forEach { tool ->
                    add(buildJsonObject {
                        put("name", tool.name)
                        put("description", tool.description)
                        put("input_schema", parseObject(tool.parametersJson))
                    })
                }
            }
        }
    }.toString()

    private fun parseObject(raw: String): JsonObject =
        runCatching { json.parseToJsonElement(raw).asObj() }.getOrNull() ?: JsonObject(emptyMap())

    private fun parse(data: String): List<Chunk> {
        val root = runCatching { json.parseToJsonElement(data).asObj() }.getOrNull()
            ?: return emptyList()
        val out = mutableListOf<Chunk>()

        when (root["type"].asStr()) {
            "message_start" -> {
                val usage = root["message"].asObj()?.get("usage").asObj()
                val input = usage?.get("input_tokens").asInt() ?: 0
                if (input > 0) out += Chunk.Usage(input, 0)
            }

            "content_block_start" -> {
                val index = root["index"].asInt() ?: 0
                val block = root["content_block"].asObj()
                if (block?.get("type").asStr() == "tool_use") {
                    out += Chunk.ToolCallDelta(
                        index = index,
                        id = block?.get("id").asStr(),
                        name = block?.get("name").asStr(),
                        args = null,
                    )
                }
            }

            "content_block_delta" -> {
                val index = root["index"].asInt() ?: 0
                val delta = root["delta"].asObj()
                when (delta?.get("type").asStr()) {
                    "text_delta" -> delta?.get("text").asStr()
                        ?.takeIf { it.isNotEmpty() }
                        ?.let { out += Chunk.Text(it) }

                    "thinking_delta" -> delta?.get("thinking").asStr()
                        ?.takeIf { it.isNotEmpty() }
                        ?.let { out += Chunk.Reasoning(it) }

                    "input_json_delta" -> out += Chunk.ToolCallDelta(
                        index = index,
                        id = null,
                        name = null,
                        args = delta?.get("partial_json").asStr(),
                    )
                }
            }

            "message_delta" -> {
                val output = root["usage"].asObj()?.get("output_tokens").asInt() ?: 0
                if (output > 0) out += Chunk.Usage(0, output)
                root["delta"].asObj()?.get("stop_reason").asStr()
                    ?.let { out += Chunk.Finish(it) }
            }

            "message_stop" -> out += Chunk.Finish(null)

            "error" -> out += Chunk.Failure(0, root["error"]?.toString() ?: data)
        }

        return out
    }

    private companion object {
        const val API_VERSION = "2023-06-01"
        val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }
}
