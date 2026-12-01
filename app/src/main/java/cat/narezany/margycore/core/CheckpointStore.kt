package cat.narezany.margycore.core

import java.io.File

/**
 * Снимает состояние файлов до того, как агент что-то испортит.
 * Каждый ход — отдельный снимок, который можно откатить целиком.
 * Храним только изменённое: копия предыдущего содержимого либо метка
 * того, что файла не было.
 */
class CheckpointStore(private val root: File) {

    private val keepTurns = 20

    class Recorder internal constructor(
        private val dir: File,
        private val workspace: File,
    ) : CheckpointRecorder {

        private val seen = HashSet<String>()
        private val index = File(dir, INDEX)

        override fun capture(file: File) {
            val rel = relative(file) ?: return
            if (!seen.add(rel)) return
            dir.mkdirs()
            if (file.isFile) {
                val copy = File(dir, KEEP + File.separator + rel)
                copy.parentFile?.mkdirs()
                runCatching { file.copyTo(copy, overwrite = true) }.getOrNull() ?: return
                append("M\t" + rel)
            } else {
                val marker = File(dir, NEW + File.separator + rel)
                marker.parentFile?.mkdirs()
                runCatching { marker.createNewFile() }.getOrNull() ?: return
                append("N\t" + rel)
            }
        }

        private fun append(line: String) {
            index.appendText(line + "\n")
        }

        private fun relative(file: File): String? {
            val base = workspace.canonicalFile
            val target = runCatching { file.canonicalFile }.getOrNull() ?: return null
            val prefix = base.path + File.separator
            if (!target.path.startsWith(prefix)) return null
            val rel = target.path.removePrefix(prefix)
            return if (rel.isBlank() || rel.contains('\t')) null else rel
        }
    }

    data class Report(val restored: Int, val deleted: Int, val skipped: Int)

    /**
     * Ход человек видит в списке откатов, поэтому у него должно быть имя:
     * первая фраза запроса или текст, который задал сам агент.
     */
    data class TurnInfo(val turnId: Long, val note: String, val files: Int, val createdAt: Long)

    fun open(sessionId: Long, turnId: Long, workspace: File): Recorder {
        val dir = turnDir(sessionId, turnId)
        dir.mkdirs()
        pruneOld(sessionId)
        return Recorder(dir, workspace)
    }

    fun turns(sessionId: Long): List<Long> {
        val dir = sessionDir(sessionId)
        return dir.listFiles()?.mapNotNull { file ->
            if (!file.isDirectory) return@mapNotNull null
            file.name.removePrefix("t").toLongOrNull()
        }?.sorted() ?: emptyList()
    }

    fun note(sessionId: Long, turnId: Long, text: String) {
        val dir = turnDir(sessionId, turnId)
        dir.mkdirs()
        val clean = text.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ").take(160)
        runCatching { File(dir, META).writeText(clean) }
    }

    fun turnInfos(sessionId: Long): List<TurnInfo> =
        turns(sessionId).map { turn ->
            val dir = turnDir(sessionId, turn)
            val meta = File(dir, META)
            val text = runCatching { if (meta.isFile) meta.readText().trim() else "" }.getOrDefault("")
            TurnInfo(
                turnId = turn,
                note = text.ifBlank { "ход " + turn },
                files = read(dir).size,
                createdAt = if (dir.isDirectory) dir.lastModified() else turn,
            )
        }

    fun diff(sessionId: Long, turnId: Long, workspace: File): String {
        val dir = turnDir(sessionId, turnId)
        if (!dir.isDirectory) return "снимок не найден"
        val entries = read(dir)
        if (entries.isEmpty()) return "в этом ходе файлов не менялось"
        val out = StringBuilder()
        for (entry in entries) {
            val current = safeFile(workspace, entry.rel) ?: continue
            if (entry.created) {
                if (!current.isFile) {
                    out.append("--- /dev/null").append("\n+++ ").append(entry.rel).append("\n(файл уже удалён)\n")
                } else {
                    out.append(Diff.unified("/dev/null", "", entry.rel, current.readText()))
                }
            } else {
                val copy = File(dir, KEEP + File.separator + entry.rel)
                val before = if (copy.isFile) runCatching { copy.readText() }.getOrDefault("") else ""
                val after = if (current.isFile) runCatching { current.readText() }.getOrDefault("") else ""
                out.append(Diff.unified(entry.rel, before, entry.rel, after))
            }
        }
        return out.toString().ifBlank { "в этом ходе файлов не менялось" }
    }

    fun restore(sessionId: Long, turnId: Long, workspace: File): Report? {
        val dir = turnDir(sessionId, turnId)
        if (!dir.isDirectory) return null
        val entries = read(dir)
        var restored = 0
        var deleted = 0
        var skipped = 0
        for (entry in entries) {
            val target = safeFile(workspace, entry.rel)
            if (target == null) {
                skipped++
                continue
            }
            if (entry.created) {
                if (target.isFile) {
                    if (target.delete()) deleted++ else skipped++
                    prune(target.parentFile, workspace)
                } else {
                    skipped++
                }
            } else {
                val copy = File(dir, KEEP + File.separator + entry.rel)
                if (!copy.isFile) {
                    skipped++
                    continue
                }
                target.parentFile?.mkdirs()
                if (runCatching { copy.copyTo(target, overwrite = true) }.isSuccess) restored++ else skipped++
            }
        }
        dir.deleteRecursively()
        return Report(restored, deleted, skipped)
    }

    /**
     * Откатывает все ходы от turnId и новее: так работает rewind в чате.
     * Идём от новых ходов к старым, иначе более поздняя копия перетрёт
     * то состояние, к которому человек и хотел вернуться.
     */
    fun restoreFrom(sessionId: Long, turnId: Long, workspace: File): Report {
        var restored = 0
        var deleted = 0
        var skipped = 0
        for (turn in turns(sessionId).filter { it >= turnId }.sortedDescending()) {
            val report = restore(sessionId, turn, workspace) ?: continue
            restored += report.restored
            deleted += report.deleted
            skipped += report.skipped
        }
        return Report(restored, deleted, skipped)
    }

    fun restoreLatest(sessionId: Long, workspace: File): Report? {
        val turn = turns(sessionId).lastOrNull() ?: return null
        return restore(sessionId, turn, workspace)
    }

    fun latest(sessionId: Long): Long? = turns(sessionId).lastOrNull()

    fun clear(sessionId: Long) {
        sessionDir(sessionId).deleteRecursively()
    }

    private fun prune(dir: File?, workspace: File) {
        var current = dir ?: return
        val base = runCatching { workspace.canonicalFile }.getOrNull() ?: return
        while (true) {
            val canonical = runCatching { current.canonicalFile }.getOrNull() ?: return
            if (canonical.path == base.path) return
            if (!canonical.path.startsWith(base.path + File.separator)) return
            val children = current.listFiles() ?: return
            if (children.isNotEmpty()) return
            if (!current.delete()) return
            current = current.parentFile ?: return
        }
    }

    private fun pruneOld(sessionId: Long) {
        for (turn in turns(sessionId).dropLast(keepTurns)) {
            turnDir(sessionId, turn).deleteRecursively()
        }
    }

    private fun safeFile(workspace: File, rel: String): File? {
        if (rel.isBlank() || rel.contains('\t')) return null
        if (File(rel).isAbsolute) return null
        val file = File(workspace, rel)
        val base = runCatching { workspace.canonicalFile }.getOrNull() ?: return null
        val target = runCatching { file.canonicalFile }.getOrNull() ?: return null
        if (!target.path.startsWith(base.path + File.separator)) return null
        return target
    }

    private class Entry(val rel: String, val created: Boolean)

    private fun read(dir: File): List<Entry> {
        val index = File(dir, INDEX)
        if (!index.isFile) return emptyList()
        val seen = HashSet<String>()
        val result = ArrayList<Entry>()
        index.useLines { lines ->
            lines.forEach { line ->
                val tab = line.indexOf('\t')
                if (tab <= 0) return@forEach
                val kind = line.substring(0, tab)
                val rel = line.substring(tab + 1)
                if (rel.isBlank() || !seen.add(rel)) return@forEach
                result.add(Entry(rel, kind == "N"))
            }
        }
        return result
    }

    private fun sessionDir(sessionId: Long): File = File(root, "s" + sessionId)

    private fun turnDir(sessionId: Long, turnId: Long): File = File(sessionDir(sessionId), "t" + turnId)

    companion object {
        private const val INDEX = "index.txt"
        private const val KEEP = "keep"
        private const val NEW = "new"
        private const val META = "meta.txt"
    }
}

fun interface CheckpointRecorder {
    fun capture(file: File)
}
