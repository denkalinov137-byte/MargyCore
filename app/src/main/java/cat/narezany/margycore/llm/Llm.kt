package cat.narezany.margycore.llm

import cat.narezany.margycore.data.ProviderKind
import kotlinx.coroutines.flow.Flow

data class ToolCall(
    val id: String,
    val name: String,
    val argumentsJson: String,
)

data class ToolSchema(
    val name: String,
    val description: String,
    val parametersJson: String,
)

data class LlmMessage(
    val role: String,
    val content: String,
    val toolCalls: List<ToolCall> = emptyList(),
    val toolCallId: String? = null,
)

data class CompletionRequest(
    val model: String,
    val messages: List<LlmMessage>,
    val system: String? = null,
    val tools: List<ToolSchema> = emptyList(),
    val maxTokens: Int = 4096,
    val temperature: Double? = null,
)

sealed interface Chunk {
    data class Text(val value: String) : Chunk
    data class Reasoning(val value: String) : Chunk
    data class ToolCallDelta(
        val index: Int,
        val id: String?,
        val name: String?,
        val args: String?,
    ) : Chunk

    data class Usage(val input: Int, val output: Int) : Chunk
    data class Finish(val reason: String?) : Chunk
    data class Failure(val code: Int, val body: String) : Chunk
}

interface LlmProvider {
    val kind: ProviderKind
    fun stream(request: CompletionRequest): Flow<Chunk>
    suspend fun listModels(): List<String> = emptyList()
}

/**
 * Собирает поток дельт инструментов в готовые вызовы:
 * модель присылает имя один раз, а аргументы — кусками.
 */
class ToolCallAccumulator {
    private class Partial(
        var id: String? = null,
        var name: String? = null,
        val args: StringBuilder = StringBuilder(),
    )

    private val parts = mutableMapOf<Int, Partial>()

    fun accept(delta: Chunk.ToolCallDelta) {
        val part = parts.getOrPut(delta.index) { Partial() }
        delta.id?.let { part.id = it }
        delta.name?.let { part.name = it }
        delta.args?.let { part.args.append(it) }
    }

    fun drain(): List<ToolCall> = parts.entries
        .sortedBy { it.key }
        .mapNotNull { (_, part) ->
            val name = part.name ?: return@mapNotNull null
            ToolCall(
                id = part.id ?: "call_${name}_${part.args.length}",
                name = name,
                argumentsJson = part.args.toString().ifBlank { "{}" },
            )
        }
        .also { parts.clear() }
}
