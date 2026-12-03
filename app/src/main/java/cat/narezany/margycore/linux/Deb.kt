package cat.narezany.margycore.linux

import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile

/**
 * .deb — это ar-архив: debian-binary, control.tar.* и data.tar.*.
 * Нам нужен только data.tar: внутри лежит сам proot.
 * Разбираем руками, без внешних программ: ar — самый простой формат.
 */
object Deb {

    private const val MAGIC = "!<arch>"

    /** Смещение и длина члена data.tar.* (или null, если такого нет). */
    fun dataMember(deb: File): Pair<Long, Long>? {
        RandomAccessFile(deb, "r").use { file ->
            val magic = ByteArray(8)
            if (file.read(magic) != 8) return null
            if (!String(magic, 0, 7).startsWith(MAGIC)) return null
            var pos = 8L
            val header = ByteArray(60)
            while (pos + 60 <= file.length()) {
                file.seek(pos)
                if (file.read(header) != 60) return null
                val name = String(header, 0, 16).trim().trimEnd(Char(47))
                val size = String(header, 48, 10).trim().toLongOrNull() ?: return null
                val start = pos + 60
                if (name.startsWith("data.tar")) return start to size
                pos = start + size + (size % 2)
            }
        }
        return null
    }

    /** Вынимает data.tar.* в отдельный файл: дальше его читает TarGz. */
    fun extractData(deb: File, target: File): Boolean {
        val member = dataMember(deb) ?: return false
        RandomAccessFile(deb, "r").use { file ->
            file.seek(member.first)
            target.parentFile?.mkdirs()
            FileOutputStream(target).use { out ->
                var left = member.second
                val buffer = ByteArray(64 * 1024)
                while (left > 0) {
                    val chunk = if (left < buffer.size) left.toInt() else buffer.size
                    val read = file.read(buffer, 0, chunk)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                    left -= read
                }
            }
        }
        return target.isFile && target.length() > 0
    }
}