package cat.narezany.margycore.tools

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

class GitPolicyTest {

    private val git = FakeTool("git", Risk.DANGEROUS)

    private fun json(command: String): JsonObject = JsonObject(mapOf("command" to JsonPrimitive(command)))

    @Test
    fun `reading commands are read access`() {
        listOf(
            "status",
            "status -s",
            "diff HEAD",
            "log --oneline -5",
            "show HEAD",
            "branch",
            "branch -a",
            "rev-parse HEAD",
            "ls-files",
            "config user.name",
            "tag",
            "stash list",
            "remote -v",
        ).forEach { command ->
            assertEquals(command, GitAccess.READ, GitPolicy.classify(command))
        }
    }

    @Test
    fun `network commands are network access`() {
        listOf("push", "push origin main", "pull", "fetch --all", "clone url", "ls-remote")
            .forEach { command ->
                assertEquals(command, GitAccess.NETWORK, GitPolicy.classify(command))
            }
    }

    @Test
    fun `writing commands are write access`() {
        listOf(
            "add .",
            "commit -m msg",
            "branch -d old",
            "tag v1",
            "stash",
            "reset --hard",
            "checkout main",
            "clean -fd",
            "remote add origin url",
            "worktree add ../x",
        ).forEach { command ->
            assertEquals(command, GitAccess.WRITE, GitPolicy.classify(command))
        }
    }

    @Test
    fun `unparsable input is unknown, not silently allowed`() {
        assertEquals(GitAccess.UNKNOWN, GitPolicy.classify(""))
        assertEquals(GitAccess.UNKNOWN, GitPolicy.classify("timewarp"))
    }

    @Test
    fun `global options are skipped when looking for the subcommand`() {
        assertEquals(GitAccess.READ, GitPolicy.classify("git -C repo status"))
        assertEquals(GitAccess.READ, GitPolicy.classify("git -c color.ui=never log"))
    }

    @Test
    fun `engine lets reads through and asks about the rest`() {
        val engine = PermissionEngine()
        assertEquals(Decision.ALLOW, engine.decide(git, json("status -s")).decision)
        assertEquals(Decision.ASK, engine.decide(git, json("commit -m msg")).decision)
        assertEquals(Decision.ASK, engine.decide(git, json("push")).decision)
        assertEquals(Decision.ASK, engine.decide(git, json("timewarp")).decision)
    }

    @Test
    fun `plan mode allows only reading git`() {
        val engine = PermissionEngine(planMode = true)
        assertEquals(Decision.ALLOW, engine.decide(git, json("diff")).decision)
        assertEquals(Decision.DENY, engine.decide(git, json("commit -m msg")).decision)
        assertEquals(Decision.DENY, engine.decide(git, json("push")).decision)
    }

    @Test
    fun `worker sandbox cannot push without asking`() {
        val engine = PermissionEngine(sandboxed = true)
        assertEquals(Decision.DENY, engine.decide(git, json("push")).decision)
        assertEquals(Decision.ALLOW, engine.decide(git, json("status")).decision)
    }

    @Test
    fun `rules can forbid pushing entirely`() {
        val engine = PermissionEngine(rules = PermissionRules.parse("deny git(push*)"))
        assertEquals(Decision.DENY, engine.decide(git, json("push origin main")).decision)
        assertEquals(Decision.ALLOW, engine.decide(git, json("status")).decision)
    }
}
