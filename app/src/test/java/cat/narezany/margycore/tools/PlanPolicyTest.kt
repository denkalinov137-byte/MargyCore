package cat.narezany.margycore.tools

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlanPolicyTest {

    private val readTool = FakeTool("read_file", Risk.SAFE)
    private val writeTool = FakeTool("write_file", Risk.WRITE)
    private val shell = FakeTool("shell", Risk.DANGEROUS)

    @Test
    fun `safe tools are allowed in plan mode regardless of arguments`() {
        assertTrue(PlanPolicy.allows(readTool, "whatever"))
    }

    @Test
    fun `write tools are not allowed in plan mode`() {
        assertFalse(PlanPolicy.allows(writeTool, ""))
    }

    @Test
    fun `read only commands pass`() {
        listOf(
            "ls -la",
            "cat a.txt",
            "git status",
            "git diff HEAD",
            "ls 2>&1",
            "ls | wc -l",
            "du -sh .",
            "sed -n '1,2p' f",
        ).forEach { command ->
            assertTrue(command, PlanPolicy.isReadOnlyCommand(command))
        }
    }

    @Test
    fun `mutating commands fail the plan check`() {
        listOf(
            "rm -rf build",
            "touch a.txt",
            "mkdir out",
            "git commit -m msg",
            "echo hi > f",
            "cat a && rm b",
            "sed -i s/a/b/ f",
            "cp a b",
            "",
        ).forEach { command ->
            assertFalse(command, PlanPolicy.isReadOnlyCommand(command))
        }
    }

    @Test
    fun `shell passes only when its command is read only`() {
        assertTrue(PlanPolicy.allows(shell, "ls"))
        assertFalse(PlanPolicy.allows(shell, "rm x"))
    }
}
