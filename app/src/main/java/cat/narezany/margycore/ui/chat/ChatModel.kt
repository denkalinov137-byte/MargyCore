package cat.narezany.margycore.ui.chat

import cat.narezany.margycore.llm.ToolCall

data class ToolNote(
    val name: String,
    val detail: String,
    val ok: Boolean,
)

data class ChatMessage(
    val id: Long,
    val fromUser: Boolean,
    val text: String,
    val streaming: Boolean = false,
    val tools: List<ToolNote> = emptyList(),
    val failed: Boolean = false,
)

data class PendingApproval(
    val call: ToolCall,
    val reason: String,
)
