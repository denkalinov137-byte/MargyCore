package cat.narezany.margycore.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import cat.narezany.margycore.AppContainer
import cat.narezany.margycore.BuildConfig
import cat.narezany.margycore.data.AppPrefs
import cat.narezany.margycore.data.ModelEntity
import cat.narezany.margycore.data.ProviderEntity
import cat.narezany.margycore.data.ProviderKind
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(container: AppContainer, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val providers by container.db.providers().observeAll().collectAsState(initial = emptyList())
    val role by container.prefs.role(AppPrefs.Slot.MAIN).collectAsState(initial = AppPrefs.Role(null, null))

    var name by remember { mutableStateOf("") }
    var baseUrl by remember { mutableStateOf("") }
    var model by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf(ProviderKind.OPENAI.wire) }
    var workspace by remember { mutableStateOf(container.defaultWorkspace().absolutePath) }
    var message by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }

    val linuxEnabled by container.prefs.linuxEnabled().collectAsState(initial = container.linuxOn)
    val linuxUrlSaved by container.prefs.linuxUrl().collectAsState(initial = "")
    val linuxShaSaved by container.prefs.linuxSha().collectAsState(initial = "")
    var linuxUrl by remember(linuxUrlSaved) { mutableStateOf(linuxUrlSaved) }
    var linuxSha by remember(linuxShaSaved) { mutableStateOf(linuxShaSaved) }
    var linuxBusy by remember { mutableStateOf(false) }
    val prootSaved by container.prefs.linuxProotUrl().collectAsState(initial = "")
    var prootUrl by remember(prootSaved) { mutableStateOf(prootSaved) }
    val maxTokens by container.prefs.maxTokens().collectAsState(initial = 0)
    var budgetInput by remember(maxTokens) { mutableStateOf(if (maxTokens > 0) maxTokens.toString() else "") }
    val mcpSaved by container.prefs.mcpServers().collectAsState(initial = "")
    var mcpInput by remember(mcpSaved) { mutableStateOf(mcpSaved) }
    val spentMain by container.prefs.tokens(AppPrefs.Slot.MAIN).collectAsState(initial = 0L)
    val spentWorker by container.prefs.tokens(AppPrefs.Slot.WORKER).collectAsState(initial = 0L)
    val models by container.db.models().observeAll().collectAsState(initial = emptyList())
    val roleWorker by container.prefs.role(AppPrefs.Slot.WORKER).collectAsState(initial = AppPrefs.Role(null, null))
    val roleReviewer by container.prefs.role(AppPrefs.Slot.REVIEWER).collectAsState(initial = AppPrefs.Role(null, null))
    var showRoles by remember { mutableStateOf(false) }
    val rulesSaved by container.prefs.permissionRules().collectAsState(initial = "")
    val commandsSaved by container.prefs.customCommands().collectAsState(initial = "")
    val iterationsSaved by container.prefs.maxIterations().collectAsState(initial = 25)
    var rulesInput by remember(rulesSaved) { mutableStateOf(rulesSaved) }
    var commandsInput by remember(commandsSaved) { mutableStateOf(commandsSaved) }
    var iterationsInput by remember(iterationsSaved) { mutableStateOf(iterationsSaved.toString()) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text("Настройки", style = MaterialTheme.typography.titleLarge)
                Text(
                    text = "сборка " + BuildConfig.BUILD_STAMP,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = onBack) { Text("Готово") }
        }

        if (providers.isEmpty()) {
            Text(
                text = "Провайдеров пока нет. Заполни форму ниже — и агент заработает.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        providers.forEach { provider ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                ),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(provider.name, style = MaterialTheme.typography.titleLarge)
                        Text(
                            text = provider.kind + "  " + provider.baseUrl,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                        )
                        if (provider.id == role.providerId) {
                            Text("основная модель", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    TextButton(onClick = {
                        scope.launch {
                            container.db.providers().delete(provider.id)
                            container.secrets.remove(provider.keyAlias)
                            container.db.models().deleteByProvider(provider.id)
                            message = "удалён: " + provider.name
                        }
                    }) { Text("Удалить") }
                }
            }
        }

        Text("Новый провайдер", style = MaterialTheme.typography.titleLarge)

        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text("Название") },
            placeholder = { Text("например, OpenRouter") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ProviderKind.entries.forEach { option ->
                val selected = option.wire == kind
                if (selected) {
                    Button(onClick = { kind = option.wire }) { Text(option.wire) }
                } else {
                    OutlinedButton(onClick = { kind = option.wire }) { Text(option.wire) }
                }
            }
        }
        OutlinedTextField(
            value = baseUrl,
            onValueChange = { baseUrl = it },
            label = { Text("Base URL") },
            placeholder = { Text("https://api.example.com/v1") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        OutlinedTextField(
            value = model,
            onValueChange = { model = it },
            label = { Text("Модель") },
            placeholder = { Text("название модели у провайдера") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        OutlinedTextField(
            value = key,
            onValueChange = { key = it },
            label = { Text("Ключ API") },
            placeholder = { Text("хранится в Keystore") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                scope.launch {
                    if (name.isBlank() || baseUrl.isBlank() || model.isBlank() || key.isBlank()) {
                        message = "заполни все поля"
                        return@launch
                    }
                    val id = slug(name)
                    val alias = "provider::" + id
                    container.secrets.put(alias, key)
                    container.db.providers().upsert(
                        ProviderEntity(
                            id = id,
                            name = name,
                            kind = kind,
                            baseUrl = baseUrl.trimEnd(Char(47)),
                            keyAlias = alias,
                        ),
                    )
                    container.db.models().upsertAll(
                        listOf(ModelEntity(id = id + Char(47) + model, providerId = id, modelId = model)),
                    )
                    container.prefs.setRole(AppPrefs.Slot.MAIN, id, model)
                    message = "сохранено и выбрано как основная модель"
                }
            }) { Text("Сохранить") }

            OutlinedButton(onClick = {
                scope.launch {
                    val id = role.providerId
                    if (id == null) {
                        message = "сначала сохрани провайдера"
                        return@launch
                    }
                    checking = true
                    val entity = container.db.providers().byId(id)
                    val provider = entity?.let { container.factory.create(it) }
                    val models = provider?.listModels()
                    message = when {
                        provider == null -> "нет ключа или провайдера"
                        models.isNullOrEmpty() -> "список моделей пуст или недоступен"
                        else -> "доступно моделей: " + models.size
                    }
                    checking = false
                }
            }) { Text(if (checking) "проверяю…" else "Проверить доступ") }
        }

        Text("Рабочая папка", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(
            value = workspace,
            onValueChange = { workspace = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        OutlinedButton(onClick = {
            scope.launch {
                container.prefs.setWorkspace(workspace)
                message = "рабочая папка сохранена"
            }
        }) { Text("Сохранить папку") }

        Text("Модели по ролям", style = MaterialTheme.typography.titleLarge)
        Text(
            text = "основная: " + (role.modelId ?: "не выбрана") + "; воркер: " + (roleWorker.modelId ?: "как основная") + "; ревьюер: " + (roleReviewer.modelId ?: "как воркер"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton(onClick = { showRoles = true }) { Text("Выбрать модели ролей") }

        Text("Лимит итераций", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(
            value = iterationsInput,
            onValueChange = { iterationsInput = it },
            label = { Text("итераций на ход (1-100)") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        OutlinedButton(onClick = {
            scope.launch {
                val value = iterationsInput.trim().toIntOrNull() ?: 25
                container.prefs.setMaxIterations(value)
                message = "лимит итераций: " + value
            }
        }) { Text("Сохранить итерации") }

        Text("Правила прав", style = MaterialTheme.typography.titleLarge)
        Text(
            text = "построчно, например: allow shell(git status), ask shell(npm run *), deny shell(rm -rf *)",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = rulesInput,
            onValueChange = { rulesInput = it },
            modifier = Modifier.fillMaxWidth(),
            maxLines = 6,
        )
        OutlinedButton(onClick = {
            scope.launch {
                container.prefs.setPermissionRules(rulesInput)
                message = "правила прав сохранены"
            }
        }) { Text("Сохранить правила") }

        Text("Свои команды", style = MaterialTheme.typography.titleLarge)
        Text(
            text = "построчно: имя | описание | текст с плейсхолдером ARGUMENTS",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = commandsInput,
            onValueChange = { commandsInput = it },
            modifier = Modifier.fillMaxWidth(),
            maxLines = 6,
        )
        OutlinedButton(onClick = {
            scope.launch {
                container.prefs.setCustomCommands(commandsInput)
                message = "свои команды сохранены"
            }
        }) { Text("Сохранить команды") }

        Text("Лимит токенов", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(
            value = budgetInput,
            onValueChange = { budgetInput = it },
            label = { Text("токенов на сессию (0 — без лимита)") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        OutlinedButton(onClick = {
            scope.launch {
                val value = budgetInput.trim().toIntOrNull() ?: 0
                container.prefs.setMaxTokens(value)
                message = if (value > 0) "лимит токенов: " + value else "лимит токенов снят"
            }
        }) { Text("Сохранить лимит") }
        Text(
            text = "израсходовано: основная " + spentMain + ", воркер " + spentWorker,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Text("MCP-серверы", style = MaterialTheme.typography.titleLarge)
        Text(
            text = "построчно: имя | url | токен",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = mcpInput,
            onValueChange = { mcpInput = it },
            modifier = Modifier.fillMaxWidth(),
            maxLines = 6,
            placeholder = { Text("docs | https://mcp.example.com/rpc") },
        )
        OutlinedButton(onClick = {
            scope.launch {
                container.prefs.setMcpServers(mcpInput)
                message = "серверы MCP сохранены"
            }
        }) { Text("Сохранить MCP") }

        Text("Linux (Debian)", style = MaterialTheme.typography.titleLarge)
        Text(
            text = if (linuxEnabled) "команды идут через Debian, если он установлен" else "команды идут через Android",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (linuxEnabled) {
                Button(onClick = { scope.launch { container.setLinuxEnabled(false); message = "Linux выключен" } }) { Text("выключить") }
            } else {
                Button(onClick = { scope.launch { container.setLinuxEnabled(true); message = "Linux включён" } }) { Text("включить") }
            }
            OutlinedButton(onClick = { scope.launch { message = container.linuxStatus() } }) { Text("статус") }
        }
        OutlinedTextField(
            value = linuxUrl,
            onValueChange = { linuxUrl = it },
            label = { Text("ссылка на rootfs (.tar.gz или .tar.xz)") },
            placeholder = { Text("https://…/debian-rootfs.tgz") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        OutlinedTextField(
            value = linuxSha,
            onValueChange = { linuxSha = it },
            label = { Text("sha256 (можно пусто)") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        OutlinedTextField(
            value = prootUrl,
            onValueChange = { prootUrl = it },
            label = { Text("ссылка на proot (.deb)") },
            placeholder = { Text("https://…/proot_aarch64.deb") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                scope.launch {
                    container.prefs.setLinuxProotUrl(prootUrl)
                    message = "ссылка на proot сохранена"
                }
            }) { Text("Сохранить proot-ссылку") }
            OutlinedButton(onClick = {
                scope.launch {
                    message = "ставлю proot..."
                    message = container.installProot()
                }
            }) { Text("установить proot") }
            OutlinedButton(onClick = {
                scope.launch {
                    container.uninstallProot()
                    message = "proot удалён"
                }
            }) { Text("удалить proot") }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                scope.launch {
                    container.prefs.setLinuxUrl(linuxUrl)
                    container.prefs.setLinuxSha(linuxSha)
                    message = "ссылка на rootfs сохранена"
                }
            }) { Text("Сохранить ссылку") }
            OutlinedButton(onClick = {
                if (linuxBusy) {
                    message = "Debian уже качается"
                    return@OutlinedButton
                }
                linuxBusy = true
                message = "качаю Debian: это надолго"
                scope.launch {
                    message = container.installLinux()
                    linuxBusy = false
                }
            }) { Text(if (linuxBusy) "качаю…" else "скачать Debian") }
            OutlinedButton(onClick = {
                scope.launch {
                    container.uninstallLinux()
                    message = "Debian удалён"
                }
            }) { Text("удалить") }
        }

        message?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Spacer(Modifier.height(24.dp))
    }

    if (showRoles) {
        RoleDialog(
            models = models,
            onPick = { slot, providerId, modelId ->
                scope.launch {
                    container.prefs.setRole(slot, providerId, modelId)
                    message = "роль " + slot.name + ": " + modelId
                }
            },
            onDismiss = { showRoles = false },
        )
    }
}

private fun slug(value: String): String =
    value.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim(Char(45)).ifBlank { "provider" }

@Composable
private fun RoleDialog(
    models: List<ModelEntity>,
    onPick: (AppPrefs.Slot, String, String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Модели по ролям") },
        text = {
            if (models.isEmpty()) {
                Text("сначала добавь провайдера и модель")
            } else {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    models.forEach { model ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = model.modelId,
                                maxLines = 1,
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            TextButton(onClick = { onPick(AppPrefs.Slot.MAIN, model.providerId, model.modelId) }) { Text("осн") }
                            TextButton(onClick = { onPick(AppPrefs.Slot.WORKER, model.providerId, model.modelId) }) { Text("ворк") }
                            TextButton(onClick = { onPick(AppPrefs.Slot.REVIEWER, model.providerId, model.modelId) }) { Text("рев") }
                        }
                    }
                }
            }
        },
        confirmButton = { Button(onClick = onDismiss) { Text("Готово") } },
    )
}