package cat.narezany.margycore.tools

import kotlinx.serialization.json.JsonObject

internal class FakeTool(
    override val name: String,
    override val risk: Risk,
) : Tool {
    override val description = "fake tool for tests"
    override val parametersJson = "{}"
    override suspend fun execute(ctx: ToolContext, args: JsonObject): ToolResult = ToolResult.ok("done")
}
