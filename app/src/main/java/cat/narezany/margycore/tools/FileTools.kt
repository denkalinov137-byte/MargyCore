package cat.narezany.margycore.tools

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

private const val MAX_READ = 1_000_000
private const val MAX_MATCHES = 200
private const val MAX_SCAN_BYTES = 512_000L
private const val NULL_CHAR = Char(0)

private fun JsonObject.str(key: String): String? =
    this[key]?.jsonPrimitive?.contentOrNull

private fun JsonObject.flag(key: String, default: Boolean = false): Boolean =
    this[key]?.jsonPrimitive?.contentOrNull?.let { it == "true" || it == "1" || it == "yes" } ?: default

/**
 * Правка вслепую — главный способ всё сломать: модель правит то, чего не видела.
 * Поэтому edit_file и перезапись требуют, чтобы файл сначала прочитали.
 */
object ReadBeforeEdit {

    fun refusal(path: String): String =
        "сначала прочитай файл через read_file: " + path

    fun bypass(args: JsonObject): Boolean = args.flag("force")
}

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
        if (!file.exists()) return ToolResult.error("нет такого файла: " + path)
        if (!file.isFile) return ToolResult.error("это не файл: " + path)
        if (file.length() > MAX_READ) return ToolResult.error("файл больше 1 МБ: " + path)

        val lines = file.readLines()
        val offset = args.str("offset")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
        val limit = args.str("limit")?.toIntOrNull()?.coerceIn(1, 2000) ?: 2000
        val slice = lines.drop(offset - 1).take(limit)
        val body = slice.mapIndexed { index, line -> (offset + index).toString() + ": " + line }.joinToString("\n")
        val remaining = lines.size - (offset - 1) - slice.size
        val tail = if (remaining > 0) "\n… ещё " + remaining + " строк" else ""
        ctx.state?.markRead(relative(ctx, path))
        return ToolResult.ok(body + tail, truncated = remaining > 0)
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
        if (!dir.isDirectory) return ToolResult.error("это не папка: " + raw)
        val entries = dir.listFiles()?.sortedBy { it.name.lowercase() } ?: emptyList()
        val body = entries.joinToString("\n") { file ->
            val size = if (file.isDirectory) "-" else file.length().toString() + " Б"
            (if (file.isDirectory) "d " else "f ") + file.name + " (" + size + ")"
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
        val found = mutableListOf<String>()
        ctx.workspace.walkTopDown()
            .onEnter { it.name != ".git" && it.name != "node_modules" && it.name != "build" }
            .filter { it.isFile }
            .take(MAX_MATCHES)
            .forEach { file ->
                val rel = file.relativeTo(ctx.workspace).path
                if (matchesGlob(pattern, rel)) found += rel
            }
        return ToolResult.ok(found.sorted().joinToString("\n").ifEmpty { "(ничего не найдено)" })
    }
}

/**
 * Поиск как в Claude Code: либо сами строки, либо только имена файлов, либо счётчик.
 * Лишний вывод стоит денег из контекста, поэтому режимы разделены.
 */
class GrepTool : Tool {
    override val name = "grep"
    override val description =
        "Ищет строку или регулярное выражение в файлах. Режимы: content (строки), files_with_matches (только имена), count (сколько совпадений)."
    override val risk = Risk.SAFE
    override val parametersJson = """
        {
          "type": "object",
          "properties": {
            "query": { "type": "string", "description": "что искать" },
            "path": { "type": "string", "description": "где искать, по умолчанию вся рабочая папка" },
            "mode": { "type": "string", "enum": ["content", "files_with_matches", "count"], "description": "что возвращать, по умолчанию content" },
            "glob": { "type": "string", "description": "фильтр по имени файла, например *.kt" },
            "case_insensitive": { "type": "boolean", "description": "игнорировать регистр" },
            "head_limit": { "type": "integer", "description": "сколько результатов вернуть, по умолчанию 200" }
          },
          "required": ["query"]
        }
    """.trimIndent()

    override suspend fun execute(ctx: ToolContext, args: JsonObject): ToolResult {
        val query = args.str("query") ?: return ToolResult.error("нужен query")
        val ignoreCase = args.flag("case_insensitive")
        val regex = runCatching {
            if (ignoreCase) Regex(query, RegexOption.IGNORE_CASE) else Regex(query)
        }.getOrElse { if (ignoreCase) Regex(Regex.escape(query), RegexOption.IGNORE_CASE) else Regex(Regex.escape(query)) }

        val mode = (args.str("mode") ?: "content").lowercase()
        val limit = args.str("head_limit")?.toIntOrNull()?.coerceIn(1, 2_000) ?: MAX_MATCHES
        val glob = args.str("glob")

        val root = try {
            PathGuard.resolve(ctx, args.str("path") ?: ".")
        } catch (e: PathOutsideWorkspaceException) {
            return ToolResult.error(e.message ?: "путь вне рабочей папки")
        }

        val lines = mutableListOf<String>()
        val files = LinkedHashSet<String>()
        val counts = LinkedHashMap<String, Int>()
        var truncated = false

        root.walkTopDown()
            .onEnter { it.name != ".git" && it.name != "node_modules" && it.name != "build" }
            .filter { it.isFile && it.length() < MAX_SCAN_BYTES }
            .forEach { file ->
                val rel = file.relativeTo(ctx.workspace).path
                if (glob != null && !matchesGlob(glob, rel)) return@forEach
                val text = runCatching { file.readText() }.getOrNull() ?: return@forEach
                if (text.contains(NULL_CHAR)) return@forEach

                var hits = 0
                text.lineSequence().forEachIndexed { index, line ->
                    if (!regex.containsMatchIn(line)) return@forEachIndexed
                    hits++
                    files.add(rel)
                    if (mode == "content") {
                        if (lines.size < limit) {
                            lines += rel + ":" + (index + 1).toString() + ": " + line.trim().take(200)
                        } else {
                            truncated = true
                        }
                    }
                }
                if (hits > 0) counts[rel] = hits
            }

        return when (mode) {
            "files_with_matches" -> {
                val list = files.take(limit)
                truncated = truncated || files.size > list.size
                ToolResult.ok(list.joinToString("\n").ifEmpty { "(ничего не найдено)" }, truncated)
            }

            "count" -> {
                val list = counts.entries.sortedByDescending { it.value }.take(limit)
                truncated = truncated || counts.size > list.size
                val total = counts.values.sum()
                val body = list.joinToString("\n") { it.key + ": " + it.value.toString() }
                ToolResult.ok(
                    (if (body.isEmpty()) "(ничего не найдено)" else body) +
                        "\nвсего совпадений: " + total.toString() + " в " + counts.size + " файлах",
                    truncated,
                )
            }

            else -> ToolResult.ok(lines.joinToString("\n").ifEmpty { "(ничего не найдено)" }, truncated)
        }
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
            "content": { "type": "string" },
            "force": { "type": "boolean", "description": "перезаписать даже непрочитанный файл" }
          },
          "required": ["path", "content"]
        }
    """.trimIndent()

    override suspend fun execute(ctx: ToolContext, args: JsonObject): ToolResult {
        val path = args.str("path") ?: return ToolResult.error("нужен path")
        val content = args.str("content") ?: return ToolResult.error("нужен content")
        val file = try {
            PathGuard.resolve(ctx, path)
        } catch (e: PathOutsideWorkspaceException) {
            return ToolResult.error(e.message ?: "путь вне рабочей папки")
        }
        val rel = relative(ctx, path)
        val existed = file.isFile
        val state = ctx.state
        if (existed && state != null && !state.hasRead(rel) && !ReadBeforeEdit.bypass(args)) {
            return ToolResult.error(ReadBeforeEdit.refusal(path))
        }

        file.parentFile?.mkdirs()
        ctx.recorder?.capture(file)
        runCatching { file.writeText(content) }
            .onFailure { return ToolResult.error("не удалось записать: " + (it.message ?: it.toString())) }
        state?.markRead(rel)

        val lines = content.count { it == '\n' } + 1
        return ToolResult.ok((if (existed) "перезаписан " else "создан ") + path + ", строк: " + lines)
    }
}

class EditFileTool : Tool {
    override val name = "edit_file"
    override val description =
        "Заменяет точный фрагмент в файле. Без replace_all фрагмент должен встречаться ровно один раз."
    override val risk = Risk.WRITE
    override val parametersJson = """
        {
          "type": "object",
          "properties": {
            "path": { "type": "string" },
            "old": { "type": "string", "description": "точный существующий фрагмент" },
            "new": { "type": "string", "description": "замена" },
            "replace_all": { "type": "boolean", "description": "заменить все вхождения" },
            "force": { "type": "boolean", "description": "править даже непрочитанный файл" }
          },
          "required": ["path", "old", "new"]
        }
    """.trimIndent()

    override suspend fun execute(ctx: ToolContext, args: JsonObject): ToolResult {
        val path = args.str("path") ?: return ToolResult.error("нужен path")
        val old = args.str("old") ?: return ToolResult.error("нужен old")
        val new = args.str("new") ?: return ToolResult.error("нужен new")
        if (old.isEmpty()) return ToolResult.error("old не может быть пустым")
        val replaceAll = args.flag("replace_all")

        val file = try {
            PathGuard.resolve(ctx, path)
        } catch (e: PathOutsideWorkspaceException) {
            return ToolResult.error(e.message ?: "путь вне рабочей папки")
        }
        if (!file.isFile) return ToolResult.error("нет такого файла: " + path)

        val state = ctx.state
        if (state != null && !state.hasRead(relative(ctx, path)) && !ReadBeforeEdit.bypass(args)) {
            return ToolResult.error(ReadBeforeEdit.refusal(path))
        }

        val text = runCatching { file.readText() }
            .getOrElse { return ToolResult.error("не удалось прочитать: " + (it.message ?: it.toString())) }
        val occurrences = countOccurrences(text, old)
        if (occurrences == 0) return ToolResult.error("фрагмент не найден в " + path)
        if (occurrences > 1 && !replaceAll) {
            return ToolResult.error("фрагмент встречается " + occurrences + " раз: уточни old или включи replace_all")
        }

        ctx.recorder?.capture(file)
        val updated = if (replaceAll) text.replace(old, new) else text.replaceFirst(old, new)
        runCatching { file.writeText(updated) }
            .onFailure { return ToolResult.error("не удалось записать: " + (it.message ?: it.toString())) }
        state?.markRead(relative(ctx, path))

        val changed = if (replaceAll) occurrences else 1
        return ToolResult.ok("изменён " + path + ", заменено вхождений: " + changed)
    }
}

private fun countOccurrences(text: String, needle: String): Int {
    var count = 0
    var from = 0
    while (true) {
        val at = text.indexOf(needle, from)
        if (at < 0) return count
        count++
        from = at + needle.length
    }
}

private fun relative(ctx: ToolContext, path: String): String =
    if (path.startsWith(ctx.workspace.absolutePath)) {
        path.removePrefix(ctx.workspace.absolutePath).removePrefix("/")
    } else {
        path
    }

/**
 * Шаблоны путей должны прощать человека: *.kt ищется и в корне, и в глубине,
 * поэтому сравниваем и весь путь, и имя файла, и вариант с любыми папками.
 */
internal fun matchesGlob(pattern: String, path: String): Boolean {
    val rel = path.replace('\\', '/').removePrefix("./").trimStart('/')
    val strict = globToRegex(pattern, crossDirectories = false)
    if (strict.matches(rel)) return true
    val name = rel.substringAfterLast('/')
    if (strict.matches(name)) return true
    return globToRegex(pattern, crossDirectories = true).matches(rel)
}

internal fun globToRegex(pattern: String): Regex = globToRegex(pattern, crossDirectories = false)

private fun globToRegex(pattern: String, crossDirectories: Boolean): Regex {
    val sb = StringBuilder("^")
    var i = 0
    while (i < pattern.length) {
        val c = pattern[i]
        when {
            c == '*' && i + 1 < pattern.length && pattern[i + 1] == '*' -> {
                sb.append(".*")
                i += 2
                if (i < pattern.length && pattern[i] == '/') i++
            }

            c == '*' -> { sb.append(if (crossDirectories) ".*" else "[^/]*"); i++ }
            c == '?' -> { sb.append(if (crossDirectories) "." else "[^/]"); i++ }
            c == '.' -> { sb.append("\\."); i++ }
            else -> { sb.append(Regex.escape(c.toString())); i++ }
        }
    }
    return Regex(sb.toString() + "$", RegexOption.IGNORE_CASE)
}
