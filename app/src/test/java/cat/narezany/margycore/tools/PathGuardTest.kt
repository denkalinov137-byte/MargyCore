package cat.narezany.margycore.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PathGuardTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun context(sandboxed: Boolean = false): ToolContext {
        val root = temp.newFolder("ws")
        return ToolContext(workspace = root, sessionId = 1, sandboxed = sandboxed)
    }

    @Test
    fun relativePathResolvesInsideWorkspace() {
        val ctx = context()
        val file = PathGuard.resolve(ctx, "sub/a.txt")
        assertTrue(PathGuard.isInside(ctx, file))
    }

    @Test
    fun parentTraversalLeavesWorkspace() {
        val ctx = context()
        val file = PathGuard.resolve(ctx, "../outside.txt")
        assertFalse(PathGuard.isInside(ctx, file))
    }

    @Test(expected = PathOutsideWorkspaceException::class)
    fun sandboxBlocksOutside() {
        PathGuard.resolve(context(sandboxed = true), "/sdcard/other.txt")
    }

    @Test
    fun absoluteInsideIsFine() {
        val ctx = context()
        val target = File(ctx.workspace, "x.txt")
        assertEquals(target.canonicalPath, PathGuard.resolve(ctx, target.absolutePath).path)
    }
}
