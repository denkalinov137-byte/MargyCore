package cat.narezany.margycore.tools

import cat.narezany.margycore.core.CheckpointRecorder
import kotlinx.serialization.json.JsonObject

enum class Risk { SAFE, WRITE, DANGEROUS }

data class ToolResult(
    val ok: Boolean,
    val content: String,
    val truncated: Boolean = false,
) {
    companion object {
        fun ok(content: String, truncated: Boolean = false) = ToolResult(true, content, truncated)
        fun error(message: String) = ToolResult(false, message)
    }
}

/**
 * Всё, что нужно инструменту во время работы: рабочая папка, снимки для отката,
 * память сессии (todo, фоновые процессы, что уже читали) и канал к человеку.
 * Последние поля со значениями по умолчанию, поэтому старые вызовы не ломаются.
 */
data class ToolContext(
    val workspace: java.io.File,
    val sessionId: Long,
    val sandboxed: Boolean = false,
    val recorder: CheckpointRecorder? = null,
    val state: SessionState? = null,
    val question: QuestionAsker? = null,
)

interface Tool {
    val name: String
    val description: String
    val parametersJson: String
    val risk: Risk
    suspend fun execute(ctx: ToolContext, args: JsonObject): ToolResult
}

class ToolRegistry(private val tools: List<Tool>) {

    fun all(): List<Tool> = tools

    fun filtered(keep: (Tool) -> Boolean): ToolRegistry = ToolRegistry(tools.filter(keep))

    fun byName(name: String): Tool? = tools.firstOrNull { it.name == name }

    fun schemas(): List<cat.narezany.margycore.llm.ToolSchema> = tools.map {
        cat.narezany.margycore.llm.ToolSchema(
            name = it.name,
            description = it.description,
            parametersJson = it.parametersJson,
        )
    }

    companion object {
        fun of(vararg tools: Tool): ToolRegistry = ToolRegistry(tools.toList())
    }
}
