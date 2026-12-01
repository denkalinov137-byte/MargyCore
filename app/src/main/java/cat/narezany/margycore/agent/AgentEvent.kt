package cat.narezany.margycore.agent

import cat.narezany.margycore.llm.ToolCall
import cat.narezany.margycore.tools.Risk
import cat.narezany.margycore.tools.ToolResult

sealed interface AgentEvent {
    data class TextDelta(val text: String) : AgentEvent
    data class ReasoningDelta(val text: String) : AgentEvent
    data class ToolStarted(val call: ToolCall, val risk: Risk) : AgentEvent
    data class ToolFinished(val call: ToolCall, val result: ToolResult) : AgentEvent

    /**
     * preview — это читаемая суть действия (команда или путь), а не сырой JSON:
     * человек должен понимать, что именно он разрешает.
     */
    data class NeedsApproval(
        val call: ToolCall,
        val reason: String,
        val preview: String = "",
    ) : AgentEvent

    data class Usage(val input: Int, val output: Int) : AgentEvent
    data object Done : AgentEvent
    data class Failed(val message: String) : AgentEvent
}

fun interface ApprovalGate {
    suspend fun ask(call: ToolCall, reason: String): Boolean
}
