package cat.narezany.margycore.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

@Composable
fun ChatScreen(
    viewModel: ChatViewModel,
    onOpenSettings: () -> Unit,
) {
    val messages by viewModel.messages.collectAsState()
    val running by viewModel.running.collectAsState()
    val pending by viewModel.pending.collectAsState()
    val needsSetup by viewModel.needsSetup.collectAsState()
    val plan by viewModel.planMode.collectAsState()
    val status by viewModel.status.collectAsState()

    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size, running) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
    }

    Scaffold(
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(if (plan) "MargyCore: план" else "MargyCore", style = MaterialTheme.typography.titleLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedButton(onClick = viewModel::togglePlan) {
                        Text(if (plan) "План" else "Действие")
                    }
                    TextButton(onClick = onOpenSettings) { Text("Настройки") }
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
        ) {
            if (messages.isEmpty()) {
                EmptyState(needsSetup, onOpenSettings)
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(top = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(messages, key = { it.id }) { message ->
                        MessageBubble(message)
                    }
                }
            }

            status?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(vertical = 6.dp),
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text(if (plan) "Опиши цель, составлю план" else "Задача для агента") },
                    maxLines = 5,
                    enabled = !running,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                )
                Spacer(Modifier.widthIn(min = 8.dp))
                if (running) {
                    OutlinedButton(onClick = viewModel::cancel) { Text("Стоп") }
                } else {
                    Button(
                        onClick = {
                            viewModel.send(input)
                            input = ""
                        },
                    ) { Text("Отправить") }
                }
            }
        }
    }

    pending?.let { request ->
        ApprovalDialog(
            request = request,
            onResolve = { allowed, rememberChoice -> viewModel.resolveApproval(allowed, rememberChoice) },
        )
    }
}

@Composable
private fun ColumnScope.EmptyState(needsSetup: Boolean, onOpenSettings: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .weight(1f),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = if (needsSetup) "Мозг ещё не подключён" else "С чего начнём?"
                ,
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = if (needsSetup) {
                    "Добавь провайдера со своим API, и агент сможет работать."
                } else {
                    "Попроси написать скрипт, починить файл или разобраться в проекте."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (needsSetup) {
                Spacer(Modifier.height(16.dp))
                Button(onClick = onOpenSettings) { Text("Подключить модель") }
            }
        }
    }
}

@Composable
private fun MessageBubble(message: ChatMessage) {
    val align = if (message.fromUser) Alignment.End else Alignment.Start
    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = align) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = if (message.fromUser) MaterialTheme.colorScheme.surfaceVariant
            else MaterialTheme.colorScheme.background,
            modifier = Modifier
                .widthIn(max = 320.dp)
                .padding(vertical = 2.dp),
        ) {
            Text(
                text = message.text.ifEmpty { if (message.streaming) "думаю…" else "" },
                style = MaterialTheme.typography.bodyLarge,
                color = if (message.failed) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(14.dp),
            )
        }

        if (message.tools.isNotEmpty()) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                ),
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    message.tools.forEach { note ->
                        Text(
                            text = (if (note.ok) "· " else "! ") + note.name,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (note.ok) MaterialTheme.colorScheme.onSurfaceVariant
                            else MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ApprovalDialog(
    request: PendingApproval,
    onResolve: (Boolean, Boolean) -> Unit,
) {
    AlertDialog(
        onDismissRequest = { onResolve(false, false) },
        title = { Text("Разрешить") },
        text = {
            Column {
                Text(request.call.name, style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(8.dp))
                Text(request.reason)
                Spacer(Modifier.height(8.dp))
                Text(
                    text = request.call.argumentsJson.take(600),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                )
            }
        },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                Button(onClick = { onResolve(true, false) }) { Text("Разрешить") }
                TextButton(onClick = { onResolve(true, true) }) { Text("И не спрашивать") }
            }
        },
        dismissButton = {
            TextButton(onClick = { onResolve(false, false) }) { Text("Отклонить") }
        },
    )
}
