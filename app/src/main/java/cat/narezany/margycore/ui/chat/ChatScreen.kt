package cat.narezany.margycore.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/**
 * Экран чата. Всё состояние лежит в ChatViewModel, здесь только рисунок.
 * Человек видит, что агент делает: команды, диффы, задачи, вопросы и очереди.
 */
@Composable
fun ChatScreen(
    viewModel: ChatViewModel,
    onOpenSettings: () -> Unit,
    onOpenTerminal: () -> Unit,
) {
    val messages by viewModel.messages.collectAsState()
    val running by viewModel.running.collectAsState()
    val pending by viewModel.pending.collectAsState()
    val needsSetup by viewModel.needsSetup.collectAsState()
    val plan by viewModel.planMode.collectAsState()
    val swarm by viewModel.swarm.collectAsState()
    val status by viewModel.status.collectAsState()
    val todos by viewModel.todos.collectAsState()
    val progress by viewModel.progress.collectAsState()
    val card by viewModel.card.collectAsState()
    val turns by viewModel.turns.collectAsState()
    val queue by viewModel.queue.collectAsState()
    val chips by viewModel.chips.collectAsState()
    val question by viewModel.question.collectAsState()
    val sessions by viewModel.sessions.collectAsState()

    var input by remember { mutableStateOf("") }
    var showTurns by remember { mutableStateOf(false) }
    var showSessions by remember { mutableStateOf(false) }
    var showMore by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    LaunchedEffect(messages.size, running) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            Header(
                chips = chips,
                plan = plan,
                swarm = swarm,
                onTogglePlan = viewModel::togglePlan,
                onToggleSwarm = viewModel::toggleSwarm,
                onTerminal = onOpenTerminal,
                onMenu = { showMore = true },
                onSettings = onOpenSettings,
            )
        },
        bottomBar = {
            InputBar(
                value = input,
                onChange = { input = it },
                running = running,
                enabled = !needsSetup,
                suggestions = if (input.startsWith(Char(47))) viewModel.commands(input) else emptyList(),
                onPick = { item -> input = Char(47) + item.name + " " },
                onSend = {
                    viewModel.send(input)
                    input = ""
                },
                onStop = viewModel::cancel,
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 12.dp),
        ) {
            status?.let { text ->
                StatusBanner(text = text, onDismiss = viewModel::clearStatus)
            }
            if (todos.isNotEmpty()) {
                TodoStrip(todos = todos, done = progress.first, total = progress.second)
            }
            if (queue.isNotEmpty()) {
                QueueStrip(
                    queue = queue,
                    onRun = viewModel::sendQueuedNow,
                    onDrop = viewModel::dropQueued,
                )
            }
            if (messages.isEmpty() && !running) {
                Box(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    EmptyState(needsSetup = needsSetup, onOpenSettings = onOpenSettings)
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 8.dp),
                ) {
                    items(messages, key = { it.id }) { message ->
                        MessageRow(message = message, onRewind = viewModel::rewind)
                    }
                }
            }
            card?.let { json ->
                JsonCard(text = json, onClose = viewModel::clearCard)
            }
        }
    }

    pending?.let { request ->
        ApprovalDialog(request = request, onResolve = viewModel::resolveApproval)
    }
    question?.let { item ->
        QuestionDialog(question = item, onAnswer = viewModel::answerQuestion, onDismiss = viewModel::dismissQuestion)
    }
    if (showTurns) {
        TurnsDialog(turns = turns, onRewind = { id -> viewModel.rewind(id) }, onDismiss = { showTurns = false })
    }
    if (showSessions) {
        SessionsDialog(
            sessions = sessions,
            onOpen = { id ->
                viewModel.openSession(id)
                showSessions = false
            },
            onDelete = { id -> viewModel.deleteSession(id) },
            onDismiss = { showSessions = false },
        )
    }
    if (showMore) {
        MoreDialog(
            workspace = chips.workspace,
            onDismiss = { showMore = false },
            onAction = { action ->
                when (action) {
                    "turns" -> showTurns = true
                    "new" -> viewModel.startNewSession()
                    "fork" -> viewModel.forkSession()
                    "export" -> viewModel.exportTranscript()
                    "compact" -> viewModel.send("/compact")
                    "memory" -> viewModel.send("/memory")
                    "rules" -> viewModel.send("/rules")
                    "help" -> viewModel.send("/help")
                    "stop" -> viewModel.stopBackground()
                    "sessions" -> showSessions = true
                    "linux-toggle" -> viewModel.toggleLinux()
                    "linux-install" -> viewModel.installLinux()
                    "linux-uninstall" -> viewModel.uninstallLinux()
                    "linux-status" -> viewModel.showLinuxStatus()
                }
            },
            onWorkspace = { path -> viewModel.setWorkspace(path) },
        )
    }
}

@Composable
private fun Header(
    chips: StatusChips,
    plan: Boolean,
    swarm: Boolean,
    onTogglePlan: () -> Unit,
    onToggleSwarm: () -> Unit,
    onTerminal: () -> Unit,
    onMenu: () -> Unit,
    onSettings: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = if (plan) "MargyCore · план" else "MargyCore",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onMenu) { Text("ещё") }
            TextButton(onClick = onSettings) { Text("настройки") }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Pill(if (plan) "план" else "действие", onClick = onTogglePlan)
            Pill(if (swarm) "рой" else "одиночка", onClick = onToggleSwarm)
            Pill("терминал", onClick = onTerminal)
            Pill(chips.model)
            Pill("итераций " + chips.iterations)
            Pill(shortPath(chips.workspace))
        }
    }
}

@Composable
private fun Pill(text: String, onClick: (() -> Unit)? = null) {
    val modifier = if (onClick == null) Modifier else Modifier.clickable { onClick() }
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = modifier) {
        Text(text = text, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
    }
}

@Composable
private fun StatusBanner(text: String, onDismiss: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(text = text, modifier = Modifier.weight(1f).padding(10.dp), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = onDismiss) { Text("ок") }
        }
    }
}

@Composable
private fun TodoStrip(todos: List<TodoItem>, done: Int, total: Int) {
    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(text = "задачи: " + done + " из " + total, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            todos.take(6).forEach { item ->
                Text(text = "[" + item.mark + "] " + item.text, style = MaterialTheme.typography.bodySmall, maxLines = 1)
            }
            if (todos.size > 6) {
                Text(text = "и ещё " + (todos.size - 6), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun QueueStrip(queue: List<QueuedMessage>, onRun: (Long) -> Unit, onDrop: (Long) -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(text = "очередь: " + queue.size, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            queue.forEach { item ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(text = item.text, maxLines = 1, modifier = Modifier.weight(1f).padding(vertical = 2.dp), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { onRun(item.id) }) { Text("сейчас") }
                    TextButton(onClick = { onDrop(item.id) }) { Text("убрать") }
                }
            }
        }
    }
}

@Composable
private fun EmptyState(needsSetup: Boolean, onOpenSettings: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
        Text(text = if (needsSetup) "Мозг ещё не подключён" else "С чего начнём?", style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(
            text = if (needsSetup) "Добавь провайдера со своим API, и агент сможет работать." else "Попроси написать скрипт, починить файл или разобраться в проекте.",
            style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(12.dp))
        if (needsSetup) {
            Button(onClick = onOpenSettings) { Text("Открыть настройки") }
        } else {
            Text(text = "Команды начинаются со слэша: /help", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun MessageRow(message: ChatMessage, onRewind: (Long) -> Unit) {
    if (message.fromUser) {
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            Surface(shape = RoundedCornerShape(14.dp, 14.dp, 4.dp, 14.dp), color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.widthIn(max = 320.dp)) {
                Text(text = message.text, modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
            }
        }
        return
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        message.tools.forEach { note -> ToolCard(note = note) }
        if (message.reasoning.isNotBlank()) {
            Text(
                text = "думал: " + message.reasoning.take(400),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 2.dp),
            )
        }
        if (message.text.isNotBlank() || message.streaming) {
            Card(colors = CardDefaults.cardColors(containerColor = if (message.failed) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surface)) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = if (message.text.isBlank() && message.streaming) Char(8230).toString() else message.text,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
        if (message.tokens.first + message.tokens.second > 0 || message.turnId != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = tokenText(message),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f).padding(vertical = 2.dp),
                )
                message.turnId?.let { turn ->
                    TextButton(onClick = { onRewind(turn) }) { Text("откатить к ходу " + turn) }
                }
            }
        }
    }
}

@Composable
private fun ToolCard(note: ToolNote) {
    val color = when (note.state) {
        ToolState.RUNNING -> MaterialTheme.colorScheme.secondaryContainer
        ToolState.OK -> MaterialTheme.colorScheme.surfaceVariant
        ToolState.FAILED -> MaterialTheme.colorScheme.errorContainer
    }
    var open by remember { mutableStateOf(false) }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = color,
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp).clickable { open = !open },
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(text = note.name + stateMark(note), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            if (note.preview.isNotBlank()) {
                Text(text = note.preview, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, maxLines = if (open) 12 else 2)
            }
            if (open) {
                Text(text = note.detail, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

@Composable
private fun JsonCard(text: String, onClose: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(text = "карточка от агента", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = onClose) { Text("скрыть") }
            }
            Text(text = text, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, maxLines = 14)
        }
    }
}

@Composable
private fun ApprovalDialog(request: PendingApproval, onResolve: (Boolean, Boolean) -> Unit) {
    AlertDialog(
        onDismissRequest = { onResolve(false, false) },
        title = { Text("Разрешить?") },
        text = {
            Column {
                if (request.preview.isNotBlank()) {
                    Text(text = request.preview, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
                    Spacer(Modifier.height(6.dp))
                }
                Text(text = request.reason, style = MaterialTheme.typography.bodySmall)
                if (request.risk.isNotBlank()) {
                    Text(text = "риск: " + request.risk, style = MaterialTheme.typography.labelSmall)
                }
            }
        },
        confirmButton = { Button(onClick = { onResolve(true, false) }) { Text("Разрешить") } },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { onResolve(true, true) }) { Text("всегда") }
                TextButton(onClick = { onResolve(false, false) }) { Text("нет") }
            }
        },
    )
}

@Composable
private fun QuestionDialog(question: PendingQuestion, onAnswer: (String) -> Unit, onDismiss: () -> Unit) {
    var answer by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (question.header.isBlank()) "Вопрос" else question.header) },
        text = {
            Column {
                Text(text = question.text, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))
                question.options.forEach { option ->
                    OutlinedButton(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp), onClick = { onAnswer(option) }) { Text(option) }
                }
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = answer,
                    onValueChange = { answer = it },
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 3,
                    placeholder = { Text("своими словами") },
                )
            }
        },
        confirmButton = { Button(onClick = { onAnswer(answer) }) { Text("Ответить") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
private fun TurnsDialog(turns: List<TurnRow>, onRewind: (Long) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Ходы") },
        text = {
            if (turns.isEmpty()) {
                Text("снимков хода пока нет")
            } else {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    turns.forEach { row ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "#" + row.turnId + " " + row.note + " - файлов " + row.files,
                                maxLines = 2,
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            TextButton(onClick = { onRewind(row.turnId) }) { Text("откатить") }
                        }
                    }
                }
            }
        },
        confirmButton = { Button(onClick = onDismiss) { Text("Закрыть") } },
    )
}

@Composable
private fun SessionsDialog(
    sessions: List<SessionRow>,
    onOpen: (Long) -> Unit,
    onDelete: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    var filter by remember { mutableStateOf("") }
    val shown = if (filter.isBlank()) sessions else sessions.filter { row -> row.title.contains(filter, ignoreCase = true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Сессии") },
        text = {
            Column {
                OutlinedTextField(
                    value = filter,
                    onValueChange = { filter = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("поиск по названию") },
                )
            if (shown.isEmpty()) {
                Text("ничего не нашлось")
            } else {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    shown.forEach { row ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = row.title,
                                maxLines = 2,
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            TextButton(onClick = { onOpen(row.id) }) { Text("открыть") }
                            TextButton(onClick = { onDelete(row.id) }) { Text("убрать") }
                        }
                    }
                }
            }
            }
        },
        confirmButton = { Button(onClick = onDismiss) { Text("Закрыть") } },
    )
}

@Composable
private fun MoreDialog(
    workspace: String,
    onDismiss: () -> Unit,
    onAction: (String) -> Unit,
    onWorkspace: (String) -> Unit,
) {
    var path by remember { mutableStateOf(workspace) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Ещё") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                MenuRow("ходы и откат", onAction = { onAction("turns") })
                MenuRow("сессии", onAction = { onAction("sessions") })
                MenuRow("новый чат", onAction = { onAction("new") })
                MenuRow("копия этого чата", onAction = { onAction("fork") })
                MenuRow("сохранить разговор в файл", onAction = { onAction("export") })
                MenuRow("сжать историю", onAction = { onAction("compact") })
                MenuRow("правила проекта", onAction = { onAction("memory") })
                MenuRow("карточки прав", onAction = { onAction("rules") })
                MenuRow("список команд", onAction = { onAction("help") })
                MenuRow("остановить фоновые процессы", onAction = { onAction("stop") })
                Spacer(Modifier.height(6.dp))
                MenuRow("Linux: переключить Android/Debian", onAction = { onAction("linux-toggle") })
                MenuRow("скачать Debian", onAction = { onAction("linux-install") })
                MenuRow("удалить Debian", onAction = { onAction("linux-uninstall") })
                MenuRow("состояние Linux", onAction = { onAction("linux-status") })
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = path,
                    onValueChange = { path = it },
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 2,
                    label = { Text("рабочая папка") },
                )
                TextButton(onClick = { onWorkspace(path) }) { Text("задать папку") }
            }
        },
        confirmButton = { Button(onClick = onDismiss) { Text("Готово") } },
    )
}

@Composable
private fun MenuRow(text: String, onAction: () -> Unit) {
    TextButton(modifier = Modifier.fillMaxWidth(), onClick = onAction) { Text(text) }
}

@Composable
private fun InputBar(
    value: String,
    onChange: (String) -> Unit,
    running: Boolean,
    enabled: Boolean,
    suggestions: List<CommandInfo>,
    onPick: (CommandInfo) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 12.dp, vertical = 6.dp)) {
        if (suggestions.isNotEmpty()) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(6.dp)) {
                    suggestions.take(6).forEach { item ->
                        Row(modifier = Modifier.fillMaxWidth().clickable { onPick(item) }, verticalAlignment = Alignment.CenterVertically) {
                            Text(text = Char(47) + item.name, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                            Text(text = "  -  " + item.description, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                        }
                    }
                }
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(
                value = value,
                onValueChange = onChange,
                modifier = Modifier.weight(1f),
                maxLines = 4,
                enabled = enabled,
                placeholder = { Text(if (enabled) "задача или /команда" else "сначала настройки") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            )
            if (running) {
                OutlinedButton(onClick = onStop) { Text("стоп") }
            } else {
                Button(onClick = onSend, enabled = enabled && value.isNotBlank()) { Text("вперёд") }
            }
        }
    }
}

private fun stateMark(note: ToolNote): String = when (note.state) {
    ToolState.RUNNING -> " - работает"
    ToolState.OK -> if (note.durationMs > 0) " - готово (" + note.durationMs + " мс)" else " - готово"
    ToolState.FAILED -> " - ошибка"
}

private fun tokenText(message: ChatMessage): String {
    if (message.tokens.first + message.tokens.second == 0) return if (message.turnId != null) "ход " + message.turnId else ""
    return "токены " + message.tokens.first + " на вход, " + message.tokens.second + " на выход"
}

private fun shortPath(path: String): String {
    val parts = path.split("/")
    return if (parts.size <= 2) path else Char(46).toString() + Char(46) + Char(46) + Char(47) + parts.takeLast(2).joinToString("/")
}