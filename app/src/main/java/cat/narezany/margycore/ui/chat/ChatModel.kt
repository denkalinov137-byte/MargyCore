package cat.narezany.margycore.ui.chat

import cat.narezany.margycore.llm.ToolCall

/**
 * Состояние инструментов интерфейсу показывает, что агент делает прямо сейчас:
 * читает, пишет, ждёт ответа. Человек видит процесс, а не молчаливый кружок.
 */
enum class ToolState { RUNNING, OK, FAILED }

data class ToolNote(
    val name: String,
    val detail: String,
    val ok: Boolean,
    val preview: String = "",
    val state: ToolState = ToolState.RUNNING,
    val durationMs: Long = 0L,
)

data class ChatMessage(
    val id: Long,
    val fromUser: Boolean,
    val text: String,
    val streaming: Boolean = false,
    val tools: List<ToolNote> = emptyList(),
    val failed: Boolean = false,
    val reasoning: String = "",
    val uiJson: String? = null,
    val turnId: Long? = null,
    val tokens: Pair<Int, Int> = 0 to 0,
)

/**
 * Подтверждение показывается со смыслом действия: preview — это команда или путь,
 * а не сырой JSON, который человек должен разбирать глазами.
 */
data class PendingApproval(
    val call: ToolCall,
    val reason: String,
    val preview: String = "",
    val risk: String = "",
)

data class PendingQuestion(
    val id: Long,
    val header: String,
    val text: String,
    val options: List<String>,
    val multi: Boolean,
)

data class TodoItem(val id: String, val text: String, val mark: String, val done: Boolean)

data class TurnRow(val turnId: Long, val note: String, val files: Int, val createdAt: Long)

data class QueuedMessage(val id: Long, val text: String)

/** Строка списка сессий: прошлые разговоры можно открыть и продолжить. */
data class SessionRow(val id: Long, val title: String, val workspace: String, val updatedAt: Long)

data class StatusChips(
    val model: String,
    val workspace: String,
    val plan: Boolean,
    val swarm: Boolean,
    val iterations: Int,
)
