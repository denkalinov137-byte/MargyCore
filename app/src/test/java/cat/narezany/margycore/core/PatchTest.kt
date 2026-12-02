package cat.narezany.margycore.core

import org.junit.Assert.assertEquals
import org.junit.Test

class PatchTest {

    private fun text(vararg lines: String): String = lines.joinToString(Char(10).toString()) + Char(10)

    @Test
    fun replacesOneLine() {
        val original = text("line one", "line two", "line three")
        val patch = text("@@ -2,1 +2,1 @@", "-line two", "+line TWO")
        assertEquals(text("line one", "line TWO", "line three"), Patch.apply(original, patch))
    }

    @Test
    fun findsLineWhenHeaderIsSlightlyOff() {
        val original = text("a", "b", "c", "old", "e")
        val patch = text("@@ -2,1 +2,1 @@", "-old", "+new")
        assertEquals(text("a", "b", "c", "new", "e"), Patch.apply(original, patch))
    }

    @Test
    fun usesContextLinesToLocate() {
        val original = text("a", "b", "c", "d")
        val patch = text("@@ -1,3 +1,3 @@", " a", "-b", "+B", " c")
        assertEquals(text("a", "B", "c", "d"), Patch.apply(original, patch))
    }

    @Test(expected = Patch.PatchException::class)
    fun refusesWhenContextDoesNotMatch() {
        val original = text("a", "b")
        val patch = text("@@ -1,1 +1,1 @@", "-zzz", "+new")
        Patch.apply(original, patch)
    }

    @Test
    fun createsFileFromEmpty() {
        val patch = text("@@ -0,0 +1,2 @@", "+first", "+second")
        assertEquals(text("first", "second"), Patch.apply("", patch))
    }

    @Test
    fun keepsMissingTrailingNewline() {
        val original = "a" + Char(10) + "b"
        val patch = text("@@ -2,1 +2,1 @@", "-b", "+B")
        assertEquals("a" + Char(10) + "B", Patch.apply(original, patch))
    }

    @Test
    fun appliesTwoHunksInOrder() {
        val original = text("x", "one", "mid", "two", "y")
        val patch = text(
            "@@ -2,1 +2,1 @@",
            "-one",
            "+ONE",
            "@@ -4,1 +4,2 @@",
            "-two",
            "+TWO",
            "+TWO2",
        )
        assertEquals(text("x", "ONE", "mid", "TWO", "TWO2", "y"), Patch.apply(original, patch))
    }
}