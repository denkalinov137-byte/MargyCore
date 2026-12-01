package cat.narezany.margycore.tools

import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

enum class TodoStatus(val mark: String) {
    PENDING(" "),
    IN_PROGRESS("~"),
    DONE("x"),
    CANCELLED("-"),
}

data class Todo(val id: String, val text: String, val status: TodoStatus)

data class QuestionOption(val label: String, val description: String)

data class Question(
    val text: String,
    val header: String,
    val options: List<QuestionOption>,
    val multi: Boolean = false,
)

fun interface QuestionAsker {
    suspend fun ask(questions: List<Question>): String
}

/**
 * Память одной сессии: что агент уже читал, его список задач, фоновые процессы
 * и последняя карточка для интерфейса. Живёт в памяти, на диске её нет.
 */
class SessionState(
    val sessionId: Long,
    spawner: ProcessSpawner = SystemSpawner,
) {

    private val read = java.util.Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    private val lock = Any()
    private val todos = ArrayList<Todo>()
    private val counter = AtomicLong()
    private val background = BackgroundProcesses(spawner)

    @Volatile
    private var card: String? = null

    fun markRead(path: String) {
        read.add(norm(path))
    }

    fun hasRead(path: String): Boolean = read.contains(norm(path))

    fun readPaths(): List<String> = read.toList().sorted()

    fun todos(): List<Todo> = synchronized(lock) { todos.toList() }

    fun replaceTodos(next: List<Todo>) {
        synchronized(lock) {
            todos.clear()
            todos.addAll(next)
        }
    }

    fun addTodo(text: String): Todo {
        val todo = Todo("t" + pad(counter.incrementAndGet()), text, TodoStatus.PENDING)
        synchronized(lock) { todos.add(todo) }
        return todo
    }

    fun setTodoStatus(id: String, status: TodoStatus): Todo? = synchronized(lock) {
        val index = todos.indexOfFirst { it.id == id }
        if (index < 0) return null
        val updated = todos[index].copy(status = status)
        todos[index] = updated
        updated
    }

    fun clearTodos() {
        synchronized(lock) { todos.clear() }
    }

    fun renderTodos(): String {
        val list = todos()
        if (list.isEmpty()) return "(задач нет)"
        return list.joinToString("\n") { "[" + it.status.mark + "] " + it.id + " " + it.text }
    }

    /** Сделано из общего: (готово, всего). */
    fun progress(): Pair<Int, Int> {
        val list = todos()
        val done = list.count { it.status == TodoStatus.DONE || it.status == TodoStatus.CANCELLED }
        return done to list.size
    }

    fun processes(): BackgroundProcesses = background

    fun startProcess(command: String, cwd: File): BackgroundProcesses.Entry = background.start(command, cwd)

    fun setUi(json: String?) {
        card = json
    }

    fun ui(): String? = card

    private fun pad(value: Long): String = String.format("%03d", value)

    private fun norm(path: String): String =
        path.replace('\\', '/').trim().removePrefix("./").trimStart('/')
}

interface BackgroundHandle {
    fun alive(): Boolean
    fun output(): String
    fun exitCode(): Int?
    fun stop()
}

fun interface ProcessSpawner {
    fun spawn(command: String, cwd: File): BackgroundHandle
}

/**
 * Долгие команды (сборка, сервер) не должны держать весь ход: человек видит
 * вывод частями и может остановить процесс.
 */
class BackgroundProcesses(private val spawner: ProcessSpawner = SystemSpawner) {

    data class Entry(
        val id: Long,
        val command: String,
        val startedAt: Long,
        val handle: BackgroundHandle,
    )

    private val ids = AtomicLong()
    private val items = ConcurrentHashMap<Long, Entry>()

    fun start(command: String, cwd: File): Entry {
        val entry = Entry(ids.incrementAndGet(), command, System.currentTimeMillis(), spawner.spawn(command, cwd))
        items[entry.id] = entry
        return entry
    }

    fun get(id: Long): Entry? = items[id]

    fun list(): List<Entry> = items.values.sortedBy { it.id }

    fun stop(id: Long): Boolean {
        val entry = items[id] ?: return false
        entry.handle.stop()
        return true
    }

    fun stopAll() {
        items.values.forEach { runCatching { it.handle.stop() } }
    }

    fun running(): Int = items.values.count { it.handle.alive() }
}

object SystemSpawner : ProcessSpawner {

    override fun spawn(command: String, cwd: File): BackgroundHandle {
        val builder = ProcessBuilder("/system/bin/sh", "-c", command)
        builder.directory(cwd)
        builder.redirectErrorStream(true)
        val process = builder.start()
        val buffer = StringBuffer()
        Thread {
            runCatching {
                process.inputStream.bufferedReader().use { source ->
                    source.lineSequence().forEach { line ->
                        buffer.append(line).append('\n')
                    }
                }
            }
        }.apply { isDaemon = true; start() }

        return object : BackgroundHandle {
            override fun alive(): Boolean = runCatching { process.isAlive }.getOrDefault(false)

            override fun output(): String = synchronized(buffer) { buffer.toString() }

            override fun exitCode(): Int? =
                if (alive()) null else runCatching { process.exitValue() }.getOrNull()

            override fun stop() {
                runCatching { process.destroy() }
            }
        }
    }
}
