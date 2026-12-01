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

data class ToolContext(
    val workspace: java.io.File,
    val sessionId: Long,
    val sandboxed: Boolean = false,
    val recorder: CheckpointRecorder? = null,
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
}
