package cat.narezany.margycore.ui.terminal

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import cat.narezany.margycore.AppContainer
import cat.narezany.margycore.tools.AndroidSh
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Терминал — окно в тот же процессный слой, что видит агент.
 * Человек может проверить команду руками, не дожидаясь агента.
 * Кнопка прерывания убивает запущенный процесс.
 */

private data class TermLine(val text: String, val kind: String)

@Composable
fun TerminalScreen(container: AppContainer, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var input by remember { mutableStateOf("") }
    var lines by remember { mutableStateOf(listOf<TermLine>()) }
    var busy by remember { mutableStateOf(false) }
    var processRef by remember { mutableStateOf<Process?>(null) }
    val listState = rememberLazyListState()

    LaunchedEffect(lines.size) {
        if (lines.isNotEmpty()) listState.animateScrollToItem(lines.lastIndex)
    }

    fun submit() {
        val command = input.trim()
        if (command.isEmpty() || busy) return
        lines = lines + TermLine("$ " + command, "cmd")
        input = ""
        busy = true
        scope.launch {
            val result = runProcess(container, command) { process -> processRef = process }
            processRef = null
            val out = splitLines(result.second)
            val err = splitLines(result.third)
            if (out.isEmpty() && err.isEmpty()) {
                lines = lines + TermLine("(вывода нет)", "code")
            }
            out.forEach { line -> lines = lines + TermLine(line, "out") }
            err.forEach { line -> lines = lines + TermLine(line, "err") }
            lines = lines + TermLine("exit " + result.first, "code")
            busy = false
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Терминал", style = MaterialTheme.typography.titleLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                TextButton(onClick = { lines = emptyList() }) { Text("очистить") }
                TextButton(onClick = onBack) { Text("в чат") }
            }
        }
        Text(
            text = if (container.linuxOn) "среда: Debian (если установлен), папка: рабочая" else "среда: Android shell, папка: рабочая",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (lines.isEmpty()) {
            Text(
                text = "Введи команду и нажми запуск. Долгие команды можно прервать.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 12.dp),
            )
        }
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            state = listState,
        ) {
            items(lines) { line ->
                Text(
                    text = line.text,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = when (line.kind) {
                        "cmd" -> MaterialTheme.colorScheme.primary
                        "err" -> MaterialTheme.colorScheme.error
                        "code" -> MaterialTheme.colorScheme.onSurfaceVariant
                        else -> MaterialTheme.colorScheme.onSurface
                    },
                )
            }
        }
        if (busy) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "выполняется...",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { processRef?.destroy() }) { Text("прервать") }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f),
                maxLines = 3,
                enabled = !busy,
                placeholder = { Text("команда") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            )
            Button(onClick = { submit() }, enabled = !busy && input.isNotBlank()) { Text("запуск") }
        }
    }
}

private fun splitLines(text: String): List<String> =
    text.split(Char(10))
        .map { line -> line.trimEnd(Char(13)) }
        .filter { line -> line.isNotEmpty() }
        .map { line -> line.take(300) }
        .take(2000)

private suspend fun runProcess(
    container: AppContainer,
    command: String,
    register: (Process) -> Unit,
): Triple<Int, String, String> = withContext(Dispatchers.IO) {
    val cwd = container.workspaceDir()
    val launcher = if (container.linuxOn) container.rootfs.prootLauncher() else null
    val argv = (launcher ?: AndroidSh).argv(command)
    runCatching {
        val builder = ProcessBuilder(argv)
        builder.directory(cwd)
        builder.redirectErrorStream(false)
        val temp = File(cwd, ".margycore-tmp").apply { mkdirs() }
        builder.environment()["HOME"] = cwd.absolutePath
        builder.environment()["TMPDIR"] = temp.absolutePath
        builder.environment()["PATH"] = "/system/bin:/system/xbin:/vendor/bin"
        builder.environment()["LANG"] = "C.UTF-8"
        val process = builder.start()
        register(process)
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val outThread = Thread { runCatching { process.inputStream.copyTo(out) } }.apply { isDaemon = true; start() }
        val errThread = Thread { runCatching { process.errorStream.copyTo(err) } }.apply { isDaemon = true; start() }
        val finished = process.waitFor(300, TimeUnit.SECONDS)
        if (!finished) process.destroy()
        outThread.join(1_500)
        errThread.join(1_500)
        val code = if (finished) runCatching { process.exitValue() }.getOrDefault(-1) else -1
        Triple(code, out.toString("UTF-8"), err.toString("UTF-8"))
    }.getOrElse { Triple(-1, it.message ?: it.toString(), "") }
}