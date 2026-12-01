package cat.narezany.margycore.core

import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CheckpointStoreTest {

    private lateinit var root: File
    private lateinit var workspace: File

    @Before
    fun setUp() {
        root = tempDir("margy-checkpoints")
        workspace = tempDir("margy-workspace")
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
        workspace.deleteRecursively()
    }

    @Test
    fun `restore returns modified file to its previous content`() {
        val file = File(workspace, "src/App.kt").apply {
            parentFile.mkdirs()
            writeText("one\ntwo\n")
        }
        val store = CheckpointStore(root)
        val recorder = store.open(1L, 100L, workspace)

        recorder.capture(file)
        file.writeText("one\nCHANGED\n")

        val report = store.restore(1L, 100L, workspace)
        assertEquals(1, report?.restored)
        assertEquals(0, report?.deleted)
        assertEquals("one\ntwo\n", file.readText())
    }

    @Test
    fun `restore deletes files that the turn created`() {
        val store = CheckpointStore(root)
        val recorder = store.open(7L, 200L, workspace)
        val created = File(workspace, "docs/new.md")

        recorder.capture(created)
        created.parentFile.mkdirs()
        created.writeText("текст")
        assertTrue(created.isFile)

        val report = store.restore(7L, 200L, workspace)
        assertEquals(1, report?.deleted)
        assertFalse(created.exists())
    }

    @Test
    fun `diff shows what the turn changed`() {
        val store = CheckpointStore(root)
        val file = File(workspace, "readme.md").apply { writeText("a\nb\n") }
        val recorder = store.open(3L, 300L, workspace)

        recorder.capture(file)
        file.writeText("a\nB\n")

        val patch = store.diff(3L, 300L, workspace)
        assertTrue(patch, patch.contains("readme.md"))
        assertTrue(patch, patch.contains("-b"))
        assertTrue(patch, patch.contains("+B"))
    }

    @Test
    fun `capturing the same file twice keeps the original state`() {
        val store = CheckpointStore(root)
        val file = File(workspace, "twice.txt").apply { writeText("v1") }
        val recorder = store.open(4L, 400L, workspace)

        recorder.capture(file)
        file.writeText("v2")
        recorder.capture(file)
        file.writeText("v3")

        store.restore(4L, 400L, workspace)
        assertEquals("v1", file.readText())
    }

    @Test
    fun `restoreLatest reverts only the newest turn`() {
        val store = CheckpointStore(root)
        val file = File(workspace, "turns.txt").apply { writeText("first") }

        store.open(5L, 500L, workspace).capture(file)
        file.writeText("second")
        store.open(5L, 600L, workspace).capture(file)
        file.writeText("third")

        val report = store.restoreLatest(5L, workspace)
        assertEquals(1, report?.restored)
        assertEquals("second", file.readText())
        assertEquals(listOf(500L), store.turns(5L))
    }

    @Test
    fun `paths outside workspace are ignored`() {
        val store = CheckpointStore(root)
        val outside = tempDir("margy-outside")
        try {
            val file = File(outside, "escape.txt").apply { writeText("keep") }
            val recorder = store.open(9L, 900L, workspace)
            recorder.capture(file)
            file.writeText("clobbered")

            store.restore(9L, 900L, workspace)
            assertEquals("clobbered", file.readText())
        } finally {
            outside.deleteRecursively()
        }
    }

    private fun tempDir(prefix: String): File =
        File(System.getProperty("java.io.tmpdir"), prefix + "-" + System.nanoTime()).apply { mkdirs() }
}
