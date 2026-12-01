package cat.narezany.margycore.llm

import org.junit.Assert.assertEquals
import org.junit.Test

class ToolCallAccumulatorTest {

    @Test
    fun joinsArgumentFragments() {
        val accumulator = ToolCallAccumulator()

        accumulator.accept(Chunk.ToolCallDelta(0, "call_1", "read_file", "{\"path\":"))
        accumulator.accept(Chunk.ToolCallDelta(0, null, null, " \"a.txt\"}"))

        val calls = accumulator.drain()

        assertEquals(1, calls.size)
        assertEquals("call_1", calls[0].id)
        assertEquals("read_file", calls[0].name)
        assertEquals("{\"path\": \"a.txt\"}", calls[0].argumentsJson)
    }

    @Test
    fun keepsParallelCallsInOrder() {
        val accumulator = ToolCallAccumulator()

        accumulator.accept(Chunk.ToolCallDelta(1, "call_2", "list_dir", "{}"))
        accumulator.accept(Chunk.ToolCallDelta(0, "call_1", "read_file", "{}"))

        assertEquals(listOf("call_1", "call_2"), accumulator.drain().map { it.id })
    }

    @Test
    fun defaultsToEmptyObject() {
        val accumulator = ToolCallAccumulator()

        accumulator.accept(Chunk.ToolCallDelta(0, "call_3", "list_dir", null))

        assertEquals("{}", accumulator.drain().single().argumentsJson)
    }

    @Test
    fun drainClearsState() {
        val accumulator = ToolCallAccumulator()

        accumulator.accept(Chunk.ToolCallDelta(0, "call_1", "read_file", "{}"))

        assertEquals(1, accumulator.drain().size)
        assertEquals(0, accumulator.drain().size)
    }
}
