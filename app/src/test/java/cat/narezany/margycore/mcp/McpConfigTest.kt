package cat.narezany.margycore.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class McpConfigTest {

    @Test
    fun parsesServerLines() {
        val text = "# комментарий" + Char(10) +
            "docs | https://mcp.example.com/rpc | secret" + Char(10) +
            "plain | https://other.example.com/rpc" + Char(10) +
            "мусор без разделителя"
        val servers = McpConfig.parse(text)
        assertEquals(2, servers.size)
        assertEquals("docs", servers[0].name)
        assertEquals("secret", servers[0].token)
        assertEquals("", servers[1].token)
    }

    @Test
    fun buildsJsonRpcRequest() {
        val body = McpConfig.request(7, "tools/list", null)
        assertTrue(body.contains("\"jsonrpc\""))
        assertTrue(body.contains("\"id\":7"))
        assertTrue(body.contains("tools/list"))
    }

    @Test
    fun readsPlainJsonAndSse() {
        val plain = "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{}}"
        assertEquals(plain, McpConfig.payload(plain))
        val sse = "event: message" + Char(10) + "data: " + plain + Char(10) + Char(10)
        assertEquals(plain, McpConfig.payload(sse))
        assertNull(McpConfig.payload("просто текст"))
    }

    @Test
    fun extractsTextFromContent() {
        val result = "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"content\":[{\"type\":\"text\",\"text\":\"привет\"},{\"type\":\"text\",\"text\":\"мир\"}]}}"
        val answer = McpConfig.textOf(result)
        assertTrue(answer.first)
        assertEquals("привет" + Char(10) + "мир", answer.second)
    }

    @Test
    fun reportsServerError() {
        val result = "{\"jsonrpc\":\"2.0\",\"id\":1,\"error\":{\"code\":-32602,\"message\":\"плохие аргументы\"}}"
        val answer = McpConfig.textOf(result)
        assertFalse(answer.first)
        assertTrue(answer.second.contains("плохие аргументы"))
    }
}