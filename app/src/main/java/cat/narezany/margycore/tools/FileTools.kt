package cat.narezany.margycore.tools

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

private const val MAX_READ = 1_000_000
private const val MAX_MATCHES = 200

private fun JsonObject.str(key: String): String? =
    this[key]?.jsonPrimitive?.contentOrNull

class ReadFileTool : Tool {
    override val name = "read_file"
    override val description = "Читает текстовый файл из рабочей папки. Возвращает содержимое с номерами строк."
    override val risk = Risk.SAFE
    override val parametersJson = """
        {
          "type": "object",
          "properties": {
            "path": { "type": "string", "description": "путь относительно рабочей папки" },
            "offset": { "type": "integer", "description": "с какой строки начать" },
            "limit": { "type": "integer", "description": "сколько строк прочитать" }
          },
          "required": ["path"]
        }
    """.trimIndent()

    override suspend fun execute(ctx: ToolContext, args: JsonObject): ToolResult {
        val path = args.str("path") ?: return ToolResult.error("нужен path")
        val file = try { PathGuard.resolve(ctx, path) } catch (e: PathOutsideWorkspaceException) {
            return ToolResult.error(e.message ?: "путь вне рабочей папки")
        }
        if (!file.exists()) return ToolResult.error("нет такого файла: $path")
        if (!file.isFile) return ToolResult.error("это не файл: $path")
        if (file.length() > MAX_READ) return ToolResult.error("файл больше 1 МБ: $path")

        val lines = file.readLines()
        val offset = args.str("offset")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
        val limit = args.str("limit")?.toIntOrNull()?.coerceIn(1, 2000) ?: 2000
        val slice = lines.drop(offset - 1).take(limit)
        val body = slice.mapIndexed { index, line -> "${offset + index}: $line" }.joinToString("\n")
        val tail = if (lines.size > offset - 1 + limit) "\n… ещё ${lines.size - (offset - 1 + limit)} строк" else ""
        return ToolResult.ok(body + tail, truncated = tail.isNotEmpty())
    }
}

class ListDirTool : Tool {
    override val name = "list_dir"
    override val description = "Показывает содержимое папки в рабочей директории."
    override val risk = Risk.SAFE
    override val parametersJson = """
        {
          "type": "object",
          "properties": {
            "path": { "type": "string", "description": "папка, по умолчанию корень рабочей папки" }
          }
        }
    """.trimIndent()

    override suspend fun execute(ctx: ToolContext, args: JsonObject): ToolResult {
        val raw = args.str("path") ?: "."
        val dir = try { PathGuard.resolve(ctx, raw) } catch (e: PathOutsideWorkspaceException) {
            return ToolResult.error(e.message ?: "путь вне рабочей папки")
        }
        if (!dir.isDirectory) return ToolResult.error("это не папка: $raw")
        val entries = dir.listFiles()?.sortedBy { it.name.lowercase() } ?: emptyList()
        val body = entries.joinToString("\n") { file ->
            val size = if (file.isDirectory) "-" else "${file.length()} Б"
            "${if (file.isDirectory) "d" else "f"} ${file.name} ($size)"
        }.ifEmpty { "(пусто)" }
        return ToolResult.ok(body)
    }
}

class GlobTool : Tool {
    override val name = "glob"
    override val description = "Ищет файлы по шаблону имени, например *.kt или **/*.md."
    override val risk = Risk.SAFE
    override val parametersJson = """
        {
          "type": "object",
          "properties": {
            "pattern": { "type": "string", "description": "шаблон имени файла" }
          },
          "required": ["pattern"]
        }
    """.trimIndent()

    override suspend fun execute(ctx: ToolContext, args: JsonObject): ToolResult {
        val pattern = args.str("pattern") ?: return ToolResult.error("нужен pattern")
        val regex = globToRegex(pattern)
        val found = mutableListOf<String>()
        ctx.workspace.walkTopDown()
            .onEnter { it.name != ".git" && it.name != "node_modules" }
            .filter { it.isFile && regex.matches(it.relativeTo(ctx.workspace).path) }
            .take(MAX_MATCHES)
            .forEach { found += it.relativeTo(ctx.workspace).path }
        return ToolResult.ok(found.joinToString("\n").ifEmpty { "(ничего не найдено)" })
    }

    private fun globToRegex(pattern: String): Regex {
        val sb = StringBuilder()
        var i = 0
        while (i < pattern.length) {
            val c = pattern[i]
            when {
                c == '*' && i + 1 < pattern.length && pattern[i + 1] == '*' -> {
                    sb.append(".*")
                    i += 2
                    if (i < pattern.length && pattern[i] == '/') i++
                }
                c == '*' -> { sb.append("[^/]*"); i++ }
                c == '?' -> { sb.append("[^/]"); i++ }
                c == '.' -> { sb.append("\\."); i++ }
                else -> { sb.append(Regex.escape(c.toString())); i++ }
            }
        }
        return Regex("^" + sb + "$")
    }
}

class GrepTool : Tool {
    override val name = "grep"
    override val description = "Ищет строку или регулярное выражение в файлах рабочей папки."
    override val risk = Risk.SAFE
    override val parametersJson = """
        {
          "type": "object",
          "properties": {
            "query": { "type": "string", "description": "что искать" },
            "path": { "type": "string", "description": "где искать, по умолчанию вся рабочая папка" }
          },
          "required": ["query"]
        }
    """.trimIndent()

    override suspend fun execute(ctx: ToolContext, args: JsonObject): ToolResult {
        val query = args.str("query") ?: return ToolResult.error("нужен query")
        val regex = runCatching { Regex(query) }.getOrElse { Regex(Regex.escape(query)) }
        val root = try { PathGuard.resolve(ctx, args.str("path") ?: ".") } catch (e: PathOutsideWorkspaceException) {
            return ToolResult.error(e.message ?: "путь вне рабочей папки")
        }
        val hits = mutableListOf<String>()
        root.walkTopDown()
            .onEnter { it.name != ".git" && it.name != "node_modules" && it.name != "build" }
            .filter { it.isFile && it.length() < 512_000 }
            .forEach { file ->
                if (hits.size >= MAX_MATCHES) return@forEach
                val text = runCatching { file.readText() }.getOrNull() ?: return@forEach
                if (text.indexOf('\u0000') >= 0) return@forEach
                text.lineSequence().forEachIndexed { index, line ->
                    if (hits.size < MAX_MATCHES && regex.containsMatchIn(line)) {
                        hits += "${file.relativeTo(ctx.workspace).path}:${index + 1}: ${line.trim().take(200)}"
                    }
                }
            }
        return ToolResult.ok(hits.joinToString("\n").ifEmpty { "(ничего не найдено)" })
    }
}

class WriteFileTool : Tool {
    override val name = "write_file"
    override val description = "Создаёт или перезаписывает файл целиком."
    override val risk = Risk.WRITE
    override val parametersJson = """
        {
          "type": "object",
          "properties": {
            "path": { "type": "string" },
            "content": { "type": "string" }
          },
          "required": ["path", "content"]
        }
    """.trimIndent()

    override suspend fun execute(ctx: ToolContext, args: JsonObject): ToolResult {
        val path = args.str("path") ?: return ToolResult.error("нужен path")
        val content = args.str("content") ?: return ToolResult.error("нужен content")
        val file = try { PathGuard.resolve(ctx, path) } catch (e: PathOutsideWorkspaceException) {
            return ToolResult.error(e.message ?: "путь вне рабочей папки")
        }
        file.parentFile?.mkdirs()
        val existed = file.exists()
        ctx.recorder?.capture(file)
        file.writeText(content)
        val lines = content.count { it == '\n' } + 1
        return ToolResult.ok("${if (existed) "перезаписан" else "создан"} $path, строк: $lines")
    }
}

class EditFileTool : Tool {
    override val name = "edit_file"
    override val description = "Заменяет точный фрагмент в файле. Требует, чтобы фрагмент встречался ровно один раз."
    override val risk = Risk.WRITE
    override val parametersJson = """
        {
          "type": "object",
          "properties": {
            "path": { "type": "string" },
            "old": { "type": "string", "description": "точный существующий фрагмент" },
            "new": { "type": "string", "description": "замена" }
          },
          "required": ["path", "old", "new"]
        }
    """.trimIndent()

    override suspend fun execute(ctx: ToolContext, args: JsonObject): ToolResult {
        val path = args.str("path") ?: return ToolResult.error("нужен path")
        val old = args.str("old") ?: return ToolResult.error("нужен old")
        val new = args.str("new") ?: return ToolResult.error("нужен new")
        if (old.isEmpty()) return ToolResult.error("old не может быть пустым")
        val file = try { PathGuard.resolve(ctx, path) } catch (e: PathOutsideWorkspaceException) {
            return ToolResult.error(e.message ?: "путь вне рабочей папки")
        }
        if (!file.isFile) return ToolResult.error("нет такого файла: $path")
        val text = file.readText()
        val occurrences = Regex(Regex.escape(old)).findAll(text).count()
        if (occurrences == 0) return ToolResult.error("фрагмент не найден в $path")
        if (occurrences > 1) return ToolResult.error("фрагмент встречается $occurrences раз, нужен уникальный")
        ctx.recorder?.capture(file)
        file.writeText(text.replace(old, new))
        return ToolResult.ok("изменён $path")
    }
}
