package cat.narezany.margycore.llm

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Test

class SseTest {

    @Test
    fun readsOnlyDataLines() = runTest {
        val source = Buffer().writeUtf8(
            "event: message\n" +
                "data: {\"a\":1}\n" +
                "\n" +
                "data: [DONE]\n",
        )

        val data = source.sseData().toList()

        assertEquals(listOf("{\"a\":1}", "[DONE]"), data)
    }

    @Test
    fun skipsEmptyAndBlankData() = runTest {
        val source = Buffer().writeUtf8("data:\n\ndata:   {\"b\":2}\n\n")

        val data = source.sseData().toList()

        assertEquals(listOf("{\"b\":2}"), data)
    }
}
