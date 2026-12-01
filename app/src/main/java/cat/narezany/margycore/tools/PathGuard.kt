package cat.narezany.margycore.tools

import java.io.File

class PathOutsideWorkspaceException(val requested: String) :
    Exception("путь вне рабочей папки: $requested")

/**
 * Всё, что делает агент, ограничено рабочей папкой.
 * Обход через .. и симлинки отсекается канонизацией.
 */
object PathGuard {

    fun resolve(ctx: ToolContext, raw: String): File {
        val candidate = if (File(raw).isAbsolute) File(raw) else File(ctx.workspace, raw)
        val canonical = candidate.canonicalFile
        val root = ctx.workspace.canonicalFile
        val inside = canonical.path == root.path || canonical.path.startsWith(root.path + File.separator)
        if (!inside && ctx.sandboxed) throw PathOutsideWorkspaceException(raw)
        return canonical
    }

    fun isInside(ctx: ToolContext, file: File): Boolean {
        val root = ctx.workspace.canonicalFile
        val canonical = file.canonicalFile
        return canonical.path == root.path || canonical.path.startsWith(root.path + File.separator)
    }
}
