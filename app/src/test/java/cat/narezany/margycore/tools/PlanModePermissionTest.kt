package cat.narezany.margycore.tools

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

class PlanModePermissionTest {

    private val readTool = FakeTool("read_file", Risk.SAFE)
    private val writeTool = FakeTool("write_file", Risk.WRITE)
    private val shell = FakeTool("shell", Risk.DANGEROUS)
    private val empty = JsonObject(emptyMap())

    private fun json(key: String, value: String): JsonObject = JsonObject(mapOf(key to JsonPrimitive(value)))

    @Test
    fun `plan mode allows reading and read-only commands`() {
        val engine = PermissionEngine(planMode = true)
        assertEquals(Decision.ALLOW, engine.decide(readTool, empty).decision)
        assertEquals(Decision.ALLOW, engine.decide(shell, json("command", "ls -la")).decision)
    }

    @Test
    fun `plan mode denies writes and mutating commands`() {
        val engine = PermissionEngine(planMode = true)
        assertEquals(Decision.DENY, engine.decide(writeTool, json("path", "a.txt")).decision)
        assertEquals(Decision.DENY, engine.decide(shell, json("command", "rm file")).decision)
    }

    @Test
    fun `outside plan mode writes ask instead of deny`() {
        val engine = PermissionEngine()
        assertEquals(Decision.ASK, engine.decide(writeTool, json("path", "a.txt")).decision)
        assertEquals(Decision.ASK, engine.decide(shell, json("command", "rm file")).decision)
    }

    @Test
    fun `worker sandbox turns every question into a denial`() {
        val engine = PermissionEngine(sandboxed = true)
        assertEquals(Decision.DENY, engine.decide(writeTool, json("path", "a.txt")).decision)
        assertEquals(Decision.ALLOW, engine.decide(readTool, empty).decision)
    }
}
