package cat.narezany.margycore.agent

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Человек должен понимать, что именно он разрешает: показываем команду или путь,
 * а не сырой JSON аргументов.
 */
object ToolPreview {

    private val commandKeys = listOf("command", "cmd", "script", "prompt", "url", "query", "pattern", "path")

    fun of(toolName: String, args: JsonObject): String {
        val explicit = firstString(args, keysFor(toolName))
        val text = explicit ?: firstString(args, commandKeys) ?: args.toString()
        return text.replace('\n', ' ').trim().take(400)
    }

    private fun keysFor(toolName: String): List<String> = when (toolName) {
        "write_file", "edit_file", "read_file", "list_dir" -> listOf("path", "content", "old", "new")
        "shell", "shell_bg", "git" -> listOf("command")
        "http_fetch" -> listOf("url")
        "grep", "glob" -> listOf("query", "pattern")
        else -> emptyList()
    }

    private fun firstString(args: JsonObject, keys: List<String>): String? {
        for (key in keys) {
            val element = args[key] ?: continue
            if (element !is JsonPrimitive) continue
            val value = element.contentOrNull
            if (!value.isNullOrBlank()) return value
        }
        return null
    }
}
