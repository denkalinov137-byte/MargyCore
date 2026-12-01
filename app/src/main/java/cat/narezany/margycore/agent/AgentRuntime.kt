package cat.narezany.margycore.agent

import cat.narezany.margycore.llm.Chunk
import cat.narezany.margycore.llm.CompletionRequest
import cat.narezany.margycore.llm.LlmMessage
import cat.narezany.margycore.llm.LlmProvider
import cat.narezany.margycore.llm.ToolCall
import cat.narezany.margycore.llm.ToolCallAccumulator
import cat.narezany.margycore.tools.Decision
import cat.narezany.margycore.tools.PermissionEngine
import cat.narezany.margycore.tools.PermissionVerdict
import cat.narezany.margycore.tools.ToolContext
import cat.narezany.margycore.tools.ToolRegistry
import cat.narezany.margycore.tools.ToolResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

data class TurnRequest(
    val provider: LlmProvider,
    val model: String,
    val system: String?,
    val history: List<LlmMessage>,
    val userMessage: String,
    val maxIterations: Int = 25,
)

/**
 * Один ход: модель → инструменты → модель.
 * Цикл останавливается сам: по финальному ответу, по лимиту итераций,
 * по отказу в правах или по пяти ошибкам инструментов подряд.
 */
class AgentRuntime(
    private val registry: ToolRegistry,
    private val permissions: PermissionEngine,
    private val approval: ApprovalGate,
    private val toolContext: ToolContext,
) {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun run(request: TurnRequest): Flow<AgentEvent> = flow {
        val messages = buildList {
            addAll(request.history)
            add(LlmMessage(role = "user", content = request.userMessage))
        }.toMutableList()

        var totalIn = 0
        var totalOut = 0
        var consecutiveFailures = 0

        repeat(request.maxIterations) { iteration ->
            val accumulator = ToolCallAccumulator()
            val text = StringBuilder()
            var failure: Chunk.Failure? = null

            request.provider.stream(
                CompletionRequest(
                    model = request.model,
                    messages = messages,
                    system = request.system,
                    tools = registry.schemas(),
                ),
            ).collect { chunk ->
                when (chunk) {
                    is Chunk.Text -> {
                        text.append(chunk.value)
                        emit(AgentEvent.TextDelta(chunk.value))
                    }

                    is Chunk.Reasoning -> emit(AgentEvent.ReasoningDelta(chunk.value))
                    is Chunk.ToolCallDelta -> accumulator.accept(chunk)
                    is Chunk.Usage -> {
                        totalIn += chunk.input
                        totalOut += chunk.output
                        emit(AgentEvent.Usage(chunk.input, chunk.output))
                    }

                    is Chunk.Failure -> failure = chunk
                    is Chunk.Finish -> Unit
                }
            }

            failure?.let {
                emit(AgentEvent.Failed("провайдер: ${it.code} ${it.body.take(600)}"))
                return@flow
            }

            val calls = accumulator.drain()
            val assistantText = text.toString()

            messages += LlmMessage(
                role = "assistant",
                content = assistantText,
                toolCalls = calls,
            )

            if (calls.isEmpty()) {
                emit(AgentEvent.Done)
                return@flow
            }

            for (call in calls) {
                val tool = registry.byName(call.name)
                if (tool == null) {
                    messages += LlmMessage(
                        role = "tool",
                        content = "нет такого инструмента: ${call.name}",
                        toolCallId = call.id,
                    )
                    consecutiveFailures++
                    continue
                }

                emit(AgentEvent.ToolStarted(call, tool.risk))

                val verdict: PermissionVerdict = permissions.decide(tool, parse(call.argumentsJson))
                val allowed = when (verdict.decision) {
                    Decision.ALLOW -> true
                    Decision.DENY -> {
                        emit(AgentEvent.ToolFinished(call, ToolResult.error("запрещено: ${verdict.reason}")))
                        false
                    }

                    Decision.ASK -> {
                        emit(AgentEvent.NeedsApproval(call, verdict.reason))
                        approval.ask(call, verdict.reason)
                    }
                }

                val result = if (!allowed) {
                    ToolResult.error("действие не разрешено: ${verdict.reason}")
                } else {
                    runCatching { tool.execute(toolContext, parse(call.argumentsJson)) }
                        .getOrElse { ToolResult.error("ошибка инструмента: ${it.message}") }
                }

                if (result.ok) consecutiveFailures = 0 else consecutiveFailures++

                emit(AgentEvent.ToolFinished(call, result))
                messages += LlmMessage(
                    role = "tool",
                    content = result.content,
                    toolCallId = call.id,
                )

                if (consecutiveFailures >= 5) {
                    emit(AgentEvent.Failed("пять ошибок инструментов подряд, останавливаюсь"))
                    return@flow
                }
            }
        }

        emit(AgentEvent.Failed("лимит итераций исчерпан (${request.maxIterations})"))
    }

    private fun parse(raw: String): JsonObject =
        runCatching { json.parseToJsonElement(raw).jsonObject }.getOrElse { JsonObject(emptyMap()) }
}
