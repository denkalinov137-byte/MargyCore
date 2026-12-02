package cat.narezany.margycore.tools

import cat.narezany.margycore.core.Patch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Патч — язык, на котором воркер предлагает изменения, а основной агент их сливает.
 * Контекст диффа должен совпасть с файлом: не совпало — честный отказ с номером блока,
 * а не испорченный файл.
 */
class PatchTool : Tool {

    override val name = "apply_patch"
    override val description =
        "Применяет унифицированный дифф к одному файлу. Если контекст не совпал, отказывается."
    override val risk = Risk.WRITE
    override val parametersJson = """
        {
          "type": "object",
          "properties": {
            "path": { "type": "string", "description": "файл в рабочей папке" },
            "patch": { "type": "string", "description": "дифф с заголовками @@ -a,b +c,d @@" },
            "force": { "type": "boolean", "description": "править даже непрочитанный файл" }
          },
          "required": ["path", "patch"]
        }
    """.trimIndent()

    override suspend fun execute(ctx: ToolContext, args: JsonObject): ToolResult {
        val path = args.str("path") ?: return ToolResult.error("нужен path")
        val patch = args.str("patch") ?: return ToolResult.error("нужен patch (дифф)")
        if (patch.isBlank()) return ToolResult.error("дифф пустой")

        val file = try {
            PathGuard.resolve(ctx, path)
        } catch (e: PathOutsideWorkspaceException) {
            return ToolResult.error(e.message ?: "путь вне рабочей папки")
        }

        val exists = file.isFile
        val state = ctx.state
        if (exists && state != null && !state.hasRead(relative(ctx, path)) && !args.flag("force")) {
            return ToolResult.error(ReadBeforeEdit.refusal(path))
        }
        if (!exists) file.parentFile?.mkdirs()

        val original = if (exists) {
            runCatching { file.readText() }
                .getOrElse { return ToolResult.error("не удалось прочитать: " + (it.message ?: it.toString())) }
        } else {
            ""
        }

        val updated = try {
            Patch.apply(original, patch)
        } catch (e: Patch.PatchException) {
            return ToolResult.error("дифф не лёг: " + (e.message ?: "контекст не совпал"))
        }

        ctx.recorder?.capture(file)
        val written = runCatching { file.writeText(updated) }
        if (written.isFailure) {
            return ToolResult.error("не удалось записать: " + (written.exceptionOrNull()?.message ?: "ошибка"))
        }
        state?.markRead(relative(ctx, path))

        val verb = if (exists) "изменён " else "создан "
        return ToolResult.ok(verb + path + ", строк теперь " + updated.split(Char(10)).size)
    }

    private fun relative(ctx: ToolContext, path: String): String =
        if (path.startsWith(ctx.workspace.absolutePath)) {
            path.removePrefix(ctx.workspace.absolutePath).removePrefix("/")
        } else {
            path
        }

    private fun JsonObject.str(key: String): String? =
        this[key]?.jsonPrimitive?.contentOrNull

    private fun JsonObject.flag(key: String): Boolean =
        this[key]?.jsonPrimitive?.contentOrNull?.let { it == "true" || it == "1" || it == "yes" } ?: false
}