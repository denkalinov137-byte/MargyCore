package cat.narezany.margycore.tools

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PermissionRulesTest {

    private val shell = FakeTool("shell", Risk.DANGEROUS)
    private val writer = FakeTool("write_file", Risk.WRITE)

    private fun json(vararg pairs: Pair<String, String>): JsonObject =
        JsonObject(pairs.associate { (key, value) -> key to JsonPrimitive(value) })

    @Test
    fun `rules are parsed with aliases and comments`() {
        val rules = PermissionRules.parse(
            """
            # мои правила
            allow bash(git status*)
            deny shell(rm -rf *)
            """.trimIndent(),
        )
        assertEquals(2, rules.size)
        assertEquals("shell", rules[0].tool)
        assertEquals(Decision.ALLOW, rules[0].decision)
        assertEquals(Decision.DENY, rules[1].decision)
    }

    @Test
    fun `deny wins over allow regardless of order`() {
        val rules = PermissionRules.parse(
            """
            allow shell(git *)
            deny shell(git push*)
            """.trimIndent(),
        )
        val verdict = PermissionRules.decide(rules, shell, "git push origin main")
        assertNotNull(verdict)
        assertEquals(Decision.DENY, verdict?.decision)
    }

    @Test
    fun `ask wins over allow`() {
        val rules = PermissionRules.parse(
            """
            allow shell(npm *)
            ask shell(npm publish*)
            """.trimIndent(),
        )
        assertEquals(Decision.ASK, PermissionRules.decide(rules, shell, "npm publish")?.decision)
    }

    @Test
    fun `rule for another tool does not match`() {
        val rules = PermissionRules.parse("deny write_file(*.env)")
        assertNull(PermissionRules.decide(rules, shell, "ls"))
    }

    @Test
    fun `engine uses rules before its own heuristics`() {
        val engine = PermissionEngine(rules = PermissionRules.parse("allow shell(sudo *)"))
        assertEquals(Decision.ALLOW, engine.decide(shell, json("command" to "sudo reboot")).decision)
    }

    @Test
    fun `rule deny blocks a command the engine would allow`() {
        val engine = PermissionEngine(rules = PermissionRules.parse("deny read_file(*.env)"))
        val reader = FakeTool("read_file", Risk.SAFE)
        assertEquals(Decision.DENY, engine.decide(reader, json("path" to ".env")).decision)
    }

    @Test
    fun `plan mode still blocks writes even with an allow rule`() {
        val engine = PermissionEngine(planMode = true, rules = PermissionRules.parse("allow write_file(*)"))
        assertEquals(Decision.DENY, engine.decide(writer, json("path" to "a.txt")).decision)
    }

    @Test
    fun `trusted command is not asked again`() {
        val engine = PermissionEngine()
        assertEquals(Decision.ASK, engine.decide(shell, json("command" to "gradle build")).decision)
        engine.trustCommand("gradle build")
        assertEquals(Decision.ALLOW, engine.decide(shell, json("command" to "gradle build")).decision)
    }

    @Test
    fun `trusted tool covers all its commands`() {
        val engine = PermissionEngine()
        engine.trustTool("shell")
        assertEquals(Decision.ALLOW, engine.decide(shell, json("command" to "make test")).decision)
    }

    @Test
    fun `rules render back to the same text`() {
        val source = "allow shell(git status*)"
        val rendered = PermissionRules.render(PermissionRules.parse(source))
        assertEquals(source, rendered)
        assertEquals(1, PermissionRules.parse(rendered).size)
    }

    @Test
    fun `bad lines are ignored instead of breaking all rules`() {
        val rules = PermissionRules.parse("не знаю\nallow\nallow shell(ls)\n")
        assertEquals(1, rules.size)
        assertEquals(Decision.ALLOW, rules[0].decision)
    }

    @Test
    fun `git rule works without the git prefix`() {
        val rules = PermissionRules.parse("allow git(status*)")
        val verdict = PermissionRules.decide(rules, shell, "git status -s")
        assertEquals(Decision.ALLOW, verdict?.decision)
    }
}
