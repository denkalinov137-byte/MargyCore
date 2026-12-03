package cat.narezany.margycore.linux

import cat.narezany.margycore.tools.ProotLauncher
import java.io.File
import java.io.BufferedInputStream
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import org.tukaani.xz.XZInputStream
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Debian живёт в приватной папке приложения: rootfs это обычный tar.gz,
 * который мы сами распаковываем. Никакого root и никаких внешних программ
 * для распаковки не нужно — только GZIP и разбор tar-заголовков.
 */

fun sha256Hex(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    FileInputStream(file).use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { byte -> ((byte.toInt() and 255) + 256).toString(16).substring(1) }
}

data class UnpackReport(val files: Int, val dirs: Int, val skipped: Int)

/**
 * Минимальный читатель tar.gz: обычные файлы, каталоги и симлинки.
 * Пути вида ../evil и /absolute выкидываем: архиву нельзя верить на слово.
 */
object TarGz {

    private const val BLOCK = 512

    fun unpack(archive: File, target: File): UnpackReport {
        deleteRecursively(target)
        target.mkdirs()
        var files = 0
        var dirs = 0
        var skipped = 0
        val pendingLinks = mutableListOf<Pair<File, File>>()
        val input = openArchive(archive)
        input.use { stream ->
            val header = ByteArray(BLOCK)
            var pendingName: String? = null
            while (true) {
                if (!readFully(stream, header)) break
                if (header.all { byte -> byte == 0.toByte() }) break
                val rawName = pendingName ?: text(header, 0, 100)
                pendingName = null
                val size = octal(header, 124, 12)
                val mode = octal(header, 100, 8)
                val type = header[156].toInt().toChar()
                if (type == 'L') {
                    val payload = ByteArray(size.toInt())
                    if (!readFully(stream, payload)) break
                    skip(stream, pad(size) - size)
                    pendingName = String(payload).trim('\u0000')
                    continue
                }
                if (type == 'x' || type == 'g' || type == 'K') {
                    val payload = ByteArray(size.toInt().coerceAtMost(64 * 1024))
                    if (!readFully(stream, payload)) break
                    skip(stream, pad(size) - size)
                    if (type == 'x') {
                        val path = paxPath(payload)
                        if (path != null) pendingName = path
                    }
                    continue
                }
                val relative = safePath(rawName)
                if (relative == null) {
                    skip(stream, pad(size))
                    skipped += 1
                    continue
                }
                val output = File(target, relative)
                when (type) {
                    '5' -> {
                        output.mkdirs()
                        if (mode and 0b001000000L != 0L) output.setExecutable(true, false)
                        dirs += 1
                    }
                    '1' -> {
                        val linkRel = safePath(text(header, 157, 100))
                        if (linkRel == null) {
                            skipped += 1
                        } else {
                            val origin = File(target, linkRel)
                            if (linkOnce(output, origin)) files += 1 else pendingLinks += output to origin
                        }
                    }
                    '3', '4', '6' -> {
                        skip(stream, pad(size))
                        skipped += 1
                    }
                    '2' -> {
                        val payload = ByteArray(size.toInt().coerceAtMost(4096))
                        if (!readFully(stream, payload)) break
                        skip(stream, pad(size) - size)
                        val link = String(payload).trim('\u0000')
                        val made = runCatching {
                            output.parentFile?.mkdirs()
                            java.nio.file.Files.createSymbolicLink(output.toPath(), java.nio.file.Paths.get(link))
                        }.isSuccess
                        if (made) files += 1 else skipped += 1
                    }
                    else -> {
                        output.parentFile?.mkdirs()
                        FileOutputStream(output).use { out ->
                            val buffer = ByteArray(64 * 1024)
                            var left = size
                            while (left > 0) {
                                val chunk = if (left < buffer.size) left.toInt() else buffer.size
                                val read = stream.read(buffer, 0, chunk)
                                if (read < 0) break
                                out.write(buffer, 0, read)
                                left -= read
                            }
                        }
                        skip(stream, pad(size) - size)
                        applyMode(output, mode)
                        files += 1
                    }
                }
            }
        }
        for ((link, origin) in pendingLinks) {
            if (linkOnce(link, origin)) {
                files += 1
            } else if (origin.isFile && runCatching {
                    link.parentFile?.mkdirs()
                    origin.copyTo(link, overwrite = true)
                }.isSuccess) {
                files += 1
            } else {
                skipped += 1
            }
        }
        return UnpackReport(files, dirs, skipped)
    }

    /** Жёсткая ссылка может идти в архиве раньше своей цели — доставляем в конце. */
    private fun linkOnce(link: File, origin: File): Boolean = runCatching {
        link.parentFile?.mkdirs()
        if (link.exists()) link.delete()
        java.nio.file.Files.createLink(link.toPath(), origin.toPath())
    }.isSuccess

    /** PAX-заголовок хранит длинные пути строкой с префиксом длины. */
    private fun paxPath(payload: ByteArray): String? {
        val body = String(payload)
        for (line in body.split(Char(10))) {
            val marker = " path="
            val at = line.indexOf(marker)
            if (at >= 0) return line.substring(at + marker.length).trim()
        }
        return null
    }

    /** Догадываемся по магии файла: gzip, xz или уже готовый tar. */
    private fun openArchive(archive: File): InputStream {
        val base = BufferedInputStream(FileInputStream(archive))
        base.mark(6)
        val head = ByteArray(6)
        val read = base.read(head)
        base.reset()
        val gzip = read >= 2 && head[0] == 0x1f.toByte() && head[1] == 0x8b.toByte()
        val xz = read >= 6 && head[0] == 0xfd.toByte() && head[1] == 0x37.toByte() && head[2] == 0x7a.toByte() && head[3] == 0x58.toByte() && head[4] == 0x5a.toByte() && head[5] == 0.toByte()
        return when {
            gzip -> GZIPInputStream(base)
            xz -> XZInputStream(base)
            else -> base
        }
    }

    /** Права из tar: без них бинарники Debian не запустятся. */
    private fun applyMode(file: File, mode: Long) {
        val writable = mode and 0b010000000L != 0L
        val executable = mode and 0b001000000L != 0L || mode and 0b000001000L != 0L || mode and 0b000000001L != 0L
        runCatching {
            file.setReadable(true, true)
            file.setWritable(writable, true)
            if (executable) file.setExecutable(true, false)
        }
    }

    private fun readFully(stream: InputStream, buffer: ByteArray): Boolean {
        var offset = 0
        while (offset < buffer.size) {
            val read = stream.read(buffer, offset, buffer.size - offset)
            if (read < 0) return offset > 0
            offset += read
        }
        return true
    }

    private fun skip(stream: InputStream, bytes: Long) {
        var left = bytes
        val buffer = ByteArray(8 * 1024)
        while (left > 0) {
            val chunk = if (left < buffer.size) left.toInt() else buffer.size
            val read = stream.read(buffer, 0, chunk)
            if (read < 0) return
            left -= read
        }
    }

    private fun pad(size: Long): Long {
        val rest = size % BLOCK
        return if (rest == 0L) size else size + (BLOCK - rest)
    }

    private fun text(header: ByteArray, from: Int, length: Int): String {
        var end = from
        val limit = from + length
        while (end < limit && header[end] != 0.toByte()) end += 1
        return String(header, from, end - from, Charsets.UTF_8).trim()
    }

    private fun octal(header: ByteArray, from: Int, length: Int): Long {
        val digits = text(header, from, length).filter { char -> char in '0'..'7' }
        if (digits.isEmpty()) return 0L
        return digits.toLong(8)
    }

    private fun safePath(raw: String): String? {
        val name = raw.trim().replace('\\', '/').removePrefix("./")
        if (name.isEmpty()) return null
        if (name.startsWith("/")) return null
        val segments = name.split("/").filter { part -> part.isNotEmpty() }
        if (segments.isEmpty()) return null
        if (segments.any { part -> part == ".." }) return null
        return segments.joinToString("/")
    }

    private fun deleteRecursively(dir: File) {
        val children = dir.listFiles() ?: return
        for (child in children) {
            if (child.isDirectory) deleteRecursively(child) else child.delete()
        }
        dir.delete()
    }
}

interface Downloader {
    /** null — файл сохранён; иначе текст ошибки, который человеку можно показать. */
    suspend fun download(url: String, target: File): String?
}

/**
 * Скачивание с ручным разбором редиректов: GitHub отдаёт большие файлы
 * через несколько прыжков, а мобильный интернет любит рваться.
 */
class HttpDownloader(private val io: CoroutineDispatcher = Dispatchers.IO) : Downloader {

    override suspend fun download(url: String, target: File): String? = withContext(io) {
        runCatching {
            var current = url
            var hops = 0
            while (hops < 6) {
                hops += 1
                val connection = java.net.URL(current).openConnection() as java.net.HttpURLConnection
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 20_000
                connection.readTimeout = 600_000
                connection.setRequestProperty("User-Agent", "MargyCore/0.1 (Android)")
                connection.setRequestProperty("Accept", "*/*")
                val code = connection.responseCode
                if (code in 300..399) {
                    val location = connection.getHeaderField("Location")
                    connection.disconnect()
                    if (location.isNullOrBlank()) return@runCatching "сервер не сказал, куда вести (HTTP " + code + ")"
                    current = if (location.startsWith("http")) location else java.net.URL(java.net.URL(current), location).toString()
                    continue
                }
                if (code !in 200..299) {
                    connection.disconnect()
                    target.delete()
                    return@runCatching "сервер ответил HTTP " + code
                }
                target.parentFile?.mkdirs()
                val expected = connection.contentLengthLong
                connection.inputStream.use { source ->
                    FileOutputStream(target).use { out ->
                        val buffer = ByteArray(128 * 1024)
                        while (true) {
                            val read = source.read(buffer)
                            if (read < 0) break
                            out.write(buffer, 0, read)
                        }
                    }
                }
                connection.disconnect()
                if (!target.isFile || target.length() == 0L) return@runCatching "файл не сохранился"
                if (expected > 0 && target.length() != expected) {
                    return@runCatching "пришло " + target.length() + " из " + expected + " байт: скачивание оборвалось"
                }
                return@runCatching null
            }
            "слишком много перенаправлений: " + url
        }.getOrElse {
            target.delete()
            "сеть не дала ответа: " + (it.message ?: it.toString())
        }
    }
}
/**
 * Установка Debian-rootfs: скачать, проверить sha256, распаковать в чистую папку.
 * Провалившийся вариант не оставляет половин: распаковка идёт в staging и
 * только потом становится rootfs. Если в архиве лежит статический proot
 * (bin/libproot), installer выкладывает его как загрузчик — отдельно скачивать
 * ничего не нужно.
 */
class RootfsManager(
    private val baseDir: File,
    private val downloader: Downloader,
) {

    val rootfs: File get() = File(baseDir, "rootfs")
    val loader: File get() = File(baseDir, "bin/libproot")

    fun isInstalled(): Boolean = File(rootfs, "bin/sh").isFile

    fun statusText(): String {
        if (!isInstalled()) return "Debian ещё не скачан" + Char(40) + "вес около 90 МБ" + Char(41)
        val proot = if (prootCandidate() != null) "proot на месте" else "proot не найден: команды пойдут через Android"
        return "Debian установлен: " + rootfs.absolutePath + ", " + proot
    }

    /** Загрузчик: свой файл в baseDir или bin/libproot внутри rootfs. */
    private fun prootCandidate(): File? {
        if (loader.isFile) return loader
        val inside = File(rootfs, "bin/libproot")
        return if (inside.isFile) inside else null
    }

    fun prootLauncher(): ProotLauncher? {
        if (!isInstalled()) return null
        val candidate = prootCandidate() ?: return null
        return ProotLauncher(candidate, rootfs)
    }

    suspend fun install(url: String, expectedSha256: String = ""): String {
        baseDir.mkdirs()
        val archive = File(baseDir, "rootfs.tgz")
        val expected = expectedSha256.trim().lowercase()
        val cached = withContext(Dispatchers.IO) {
            archive.isFile && (expected.isEmpty() || sha256Hex(archive) == expected)
        }
        if (!cached) {
            archive.delete()
            val error = downloader.download(url, archive)
            if (error != null) return "скачать не вышло: " + error
            val matches = withContext(Dispatchers.IO) { expected.isEmpty() || sha256Hex(archive) == expected }
            if (!matches) {
                archive.delete()
                return "контрольная сумма не совпала: архив повреждён или подменён"
            }
        }
        return installFromArchive(archive, expected)
    }

    /**
     * Распаковка уже готового архива (скачанного или вложенного в APK).
     * Тяжёлая часть всегда на IO: 78 МБ нельзя жевать в главном потоке,
     * иначе Android покажет «приложение не отвечает».
     */
    suspend fun installFromArchive(archive: File, expectedSha256: String = ""): String {
        val expected = expectedSha256.trim().lowercase()
        if (expected.isNotEmpty()) {
            val actual = withContext(Dispatchers.IO) { sha256Hex(archive) }
            if (actual != expected) return "контрольная сумма не совпала: архив повреждён или подменён"
        }
        return withContext(Dispatchers.IO) {
            val staging = File(baseDir, "rootfs.new")
            val report = runCatching { TarGz.unpack(archive, staging) }
                .getOrElse { return@withContext "распаковка не удалась: " + (it.message ?: it.toString()) }
            deleteRecursively(rootfs)
            if (!staging.renameTo(rootfs)) return@withContext "не удалось подготовить папку rootfs"
            archive.delete()
            val bundled = File(rootfs, "bin/libproot")
            if (bundled.isFile) {
                runCatching {
                    loader.parentFile?.mkdirs()
                    bundled.copyTo(loader, overwrite = true)
                }
            }
            "Debian установлен: файлов " + report.files + ", папок " + report.dirs + ", пропущено " + report.skipped
        }
    }
    fun uninstall() {
        deleteRecursively(rootfs)
        File(baseDir, "rootfs.tgz").delete()
        File(baseDir, "rootfs.new").let { deleteRecursively(it) }
    }

    private fun deleteRecursively(dir: File) {
        val children = dir.listFiles() ?: return
        for (child in children) {
            if (child.isDirectory) deleteRecursively(child) else child.delete()
        }
        dir.delete()
    }
}