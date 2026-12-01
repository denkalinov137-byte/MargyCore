package cat.narezany.margycore.core

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CheckpointMetaTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val nl = Char(10).toString()

    private fun dirs(): Pair<File, File> = temp.newFolder("cp") to temp.newFolder("ws")

    @Test
    fun `turn gets a readable name from the agent`() {
        val (root, ws) = dirs()
        val store = CheckpointStore(root)
        File(ws, "a.txt").writeText("старое" + nl)
        val recorder = store.open(7L, 1L, ws)
        recorder.capture(File(ws, "a.txt"))
        recorder.capture(File(ws, "new.txt"))
        File(ws, "a.txt").writeText("новое" + nl)
        File(ws, "new.txt").writeText("создан" + nl)
        store.note(7L, 1L, "починить    вход" + nl + "и выход")

        val infos = store.turnInfos(7L)
        assertEquals(1, infos.size)
        assertEquals("починить вход и выход", infos.first().note)
        assertEquals(2, infos.first().files)
        assertTrue(store.diff(7L, 1L, ws).contains("a.txt"))
    }

    @Test
    fun `turn without a note is still listed safely`() {
        val (root, ws) = dirs()
        val store = CheckpointStore(root)
        store.open(7L, 3L, ws).capture(File(ws, "missing.txt"))
        val info = store.turnInfos(7L).first()
        assertEquals("ход 3", info.note)
        assertEquals(3L, info.turnId)
    }

    @Test
    fun `long notes are flattened so the list stays readable`() {
        val (root, ws) = dirs()
        val store = CheckpointStore(root)
        store.open(7L, 1L, ws)
        store.note(7L, 1L, ("д" + nl + "л").repeat(200))
        val note = store.turnInfos(7L).first().note
        assertTrue(note, note.length <= 160)
        assertTrue(note, note.contains(nl).not())
    }

    @Test
    fun `restore rolls back changes and deletes created files`() {
        val (root, ws) = dirs()
        val store = CheckpointStore(root)
        File(ws, "a.txt").writeText("старое" + nl)
        val recorder = store.open(7L, 1L, ws)
        recorder.capture(File(ws, "a.txt"))
        recorder.capture(File(ws, "sub" + File.separator + "new.txt"))
        File(ws, "a.txt").writeText("новое" + nl)
        File(ws, "sub").mkdirs()
        File(ws, "sub" + File.separator + "new.txt").writeText("мусор" + nl)

        val report = store.restore(7L, 1L, ws)
        assertNotNull(report)
        assertEquals(1, report?.restored)
        assertEquals(1, report?.deleted)
        assertEquals("старое" + nl, File(ws, "a.txt").readText())
        assertFalse(File(ws, "sub" + File.separator + "new.txt").exists())
        assertTrue(store.turns(7L).isEmpty())
    }

    @Test
    fun `rewind to a turn returns the state before that turn`() {
        val (root, ws) = dirs()
        val store = CheckpointStore(root)
        val target = File(ws, "a.txt")
        target.writeText("v0" + nl)

        store.open(7L, 1L, ws).capture(target)
        target.writeText("v1" + nl)
        store.note(7L, 1L, "первый")
        store.open(7L, 2L, ws).capture(target)
        target.writeText("v2" + nl)
        store.note(7L, 2L, "второй")
        store.open(7L, 3L, ws).capture(target)
        target.writeText("v3" + nl)
        store.note(7L, 3L, "третий")

        assertEquals(listOf(1L, 2L, 3L), store.turns(7L))
        store.restoreFrom(7L, 2L, ws)
        assertEquals("v1" + nl, target.readText())
        assertEquals(listOf(1L), store.turns(7L))
    }

    @Test
    fun `only the last turns are kept`() {
        val (root, ws) = dirs()
        val store = CheckpointStore(root)
        val target = File(ws, "a.txt")
        target.writeText("данные" + nl)
        for (turn in 1L..25L) {
            store.open(7L, turn, ws).capture(target)
        }
        val turns = store.turns(7L)
        assertEquals(20, turns.size)
        assertEquals(6L, turns.first())
        assertEquals(25L, turns.last())
    }

    @Test
    fun `missing snapshots are reported without crashing`() {
        val (root, ws) = dirs()
        val store = CheckpointStore(root)
        assertNull(store.restore(7L, 99L, ws))
        assertNull(store.restoreLatest(7L, ws))
        assertTrue(store.diff(7L, 99L, ws).contains("не найден"))

        store.open(7L, 5L, ws)
        assertEquals("в этом ходе файлов не менялось", store.diff(7L, 5L, ws))
    }

    @Test
    fun `clear removes all snapshots of a session`() {
        val (root, ws) = dirs()
        val store = CheckpointStore(root)
        File(ws, "a.txt").writeText("раз" + nl)
        store.open(7L, 1L, ws).capture(File(ws, "a.txt"))
        store.open(8L, 1L, ws).capture(File(ws, "a.txt"))
        store.clear(7L)
        assertTrue(store.turns(7L).isEmpty())
        assertEquals(1, store.turns(8L).size)
    }
}
