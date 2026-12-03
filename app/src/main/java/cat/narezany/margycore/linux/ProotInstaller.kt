package cat.narezany.margycore.linux

import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Установка proot из пакета Termux (.deb): скачали, сверили sha256,
 * вынули data.tar, распаковали, нашли bin/proot и положили загрузчиком.
 * Никаких внешних программ — всё на чистой Java.
 */
class ProotInstaller(
    private val baseDir: File,
    private val downloader: Downloader,
) {

    val loader: File get() = File(baseDir, "bin/libproot")

    suspend fun installFromDeb(url: String, expectedSha256: String = ""): String {
        baseDir.mkdirs()
        val deb = File(baseDir, "proot.deb")
        val expected = expectedSha256.trim().lowercase()
        val cached = deb.isFile && (expected.isEmpty() || sha256Hex(deb) == expected)
        if (!cached) {
            deb.delete()
            val error = downloader.download(url, deb)
            if (error != null) return "скачать proot не вышло: " + error
            if (expected.isNotEmpty() && sha256Hex(deb) != expected) {
                deb.delete()
                return "контрольная сумма proot не совпала"
            }
        }

        return installFromDebFile(deb)
    }

    /** Установка из уже готового .deb (скачанного или вложенного в APK). */
    suspend fun installFromDebFile(deb: File): String {
        val payload = File(baseDir, "proot-data.tar")
        return withContext(Dispatchers.IO) {
            if (!Deb.extractData(deb, payload)) return@withContext "в .deb нет data.tar: это точно пакет proot?"
            val staging = File(baseDir, "proot.new")
            val report = runCatching { TarGz.unpack(payload, staging) }.getOrElse {
                return@withContext "распаковать proot не вышло: " + (it.message ?: it.toString())
            }
            val binary = staging.walkTopDown().firstOrNull { file ->
                file.isFile && file.name == "proot" && file.parentFile?.name == "bin"
            } ?: return@withContext "в пакете нет bin/proot"
            loader.parentFile?.mkdirs()
            binary.copyTo(loader, overwrite = true)
            loader.setExecutable(true, false)
            val libDir = File(baseDir, "lib").apply { mkdirs() }
            staging.walkTopDown().filter { file -> file.isFile && file.name.endsWith(".so") }.forEach { lib ->
                runCatching { lib.copyTo(File(libDir, lib.name), overwrite = true) }
            }
            deleteRecursively(staging)
            payload.delete()
            deb.delete()
            "proot установлен: " + loader.absolutePath + " (файлов " + report.files + ")"
        }
    }
    fun uninstall() {
        loader.delete()
        File(baseDir, "proot.deb").delete()
        File(baseDir, "proot-data.tar").delete()
        deleteRecursively(File(baseDir, "proot.new"))
    }

    private fun deleteRecursively(dir: File) {
        val children = dir.listFiles() ?: return
        for (child in children) {
            if (child.isDirectory) deleteRecursively(child) else child.delete()
        }
        dir.delete()
    }
}