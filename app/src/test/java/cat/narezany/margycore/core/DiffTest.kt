package cat.narezany.margycore.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiffTest {

    @Test
    fun `identical text produces no diff`() {
        assertEquals("", Diff.unified("a.txt", "one\ntwo", "a.txt", "one\ntwo"))
    }

    @Test
    fun `changed line is shown as removal and addition`() {
        val patch = Diff.unified("a.txt", "one\ntwo\nthree", "a.txt", "one\nTWO\nthree")
        assertTrue(patch, patch.contains("@@ -1,3 +1,3 @@"))
        assertTrue(patch, patch.contains("-two"))
        assertTrue(patch, patch.contains("+TWO"))
    }

    @Test
    fun `added file diff has no old side`() {
        val patch = Diff.unified("/dev/null", "", "new.txt", "hello")
        assertTrue(patch, patch.contains("--- /dev/null"))
        assertTrue(patch, patch.contains("+hello"))
    }

    @Test
    fun `stats counts added and removed lines`() {
        assertEquals("+2 -1", Diff.stats("a\nb\nc", "a\nX\nY\nZ"))
        assertEquals("+0 -0", Diff.stats("a", "a"))
    }

    @Test
    fun `huge files fall back to a note instead of hanging`() {
        val left = (1..4000).joinToString("\n") { "left " + it }
        val right = (1..4000).joinToString("\n") { "right " + it }
        val patch = Diff.unified("big", left, "big", right)
        assertTrue(patch, patch.contains("слишком большой"))
    }
}
