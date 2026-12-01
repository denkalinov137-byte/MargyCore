package cat.narezany.margycore.ui.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cat.narezany.margycore.AppContainer
import cat.narezany.margycore.agent.AgentEvent
import cat.narezany.margycore.agent.AgentRuntime
import cat.narezany.margycore.agent.ApprovalGate
import cat.narezany.margycore.agent.TurnRequest
import cat.narezany.margycore.data.AppPrefs
import cat.narezany.margycore.data.MessageEntity
import cat.narezany.margycore.data.SessionEntity
import cat.narezany.margycore.llm.LlmMessage
import cat.narezany.margycore.llm.LlmProvider
import cat.narezany.margycore.llm.ToolCall
import cat.narezany.margycore.tools.PermissionEngine
import cat.narezany.margycore.tools.Risk
import cat.narezany.margycore.tools.ToolContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicLong

class ChatViewModel(private val app: AppContainer) : ViewModel() {

    private val ids = AtomicLong(System.currentTimeMillis())

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _status = MutableStateFlow<String?>(null)
    val status: StateFlow<String?> = _status.asStateFlow()

    private val _pending = MutableStateFlow<PendingApproval?>(null)
    val pending: StateFlow<PendingApproval?> = _pending.asStateFlow()

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    private val _needsSetup = MutableStateFlow(false)
    val needsSetup: StateFlow<Boolean> = _needsSetup.asStateFlow()

    private val _planMode = MutableStateFlow(false)
    val planMode: StateFlow<Boolean> = _planMode.asStateFlow()

    private var sessionId: Long? = null
    private var job: Job? = null
    private val trusted = mutableSetOf<String>()
    private var waiting: CompletableDeferred<Boolean>? = null

    init {
        refreshSetup()
    }

    fun togglePlan() {
        _planMode.value = !_planMode.value
        _status.value = if (_planMode.value) {
            "план-режим: агент читает и предлагает, файлы не трогает"
        } else {
            null
        }
    }

    fun refreshSetup() {
        viewModelScope.launch {
            _needsSetup.value = app.db.providers().observeAll().first().isEmpty()
        }
    }

    fun send(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || _running.value) return
        if (trimmed.startsWith("/")) {
            handleCommand(trimmed)
            return
        }

        viewModelScope.launch {
            val provider = resolveProvider()
            if (provider == null) {
                _needsSetup.value = true
                _status.value = "Сначала настройте провайдера"
                return@launch
            }

            val workspace = workspaceDir()
            val session = ensureSession(trimmed, workspace)

            app.db.messages().insert(
                MessageEntity(
                    sessionId = session,
                    role = "user",
                    content = trimmed,
                    createdAt = System.currentTimeMillis(),
                ),
            )

            val history = app.db.messages().list(session)
                .dropLast(1)
                .map { record ->
                    LlmMessage(
                        role = record.role,
                        content = record.content,
                        toolCallId = record.toolCallId,
                    )
                }

            append(ChatMessage(id = ids.incrementAndGet(), fromUser = true, text = trimmed))
            val assistantId = ids.incrementAndGet()
            append(ChatMessage(id = assistantId, fromUser = false, text = "", streaming = true))

            _running.value = true
            _status.value = null

            val plan = _planMode.value
            val recorder = app.checkpoints.open(session, System.currentTimeMillis(), workspace)
            val runtime = AgentRuntime(
                registry = app.registry.filtered { tool -> !plan || tool.risk == Risk.SAFE || tool.name == "shell" },
                permissions = PermissionEngine(
                    trustedPatterns = trusted.toSet(),
                    planMode = plan,
                ),
                approval = ApprovalGate { call, reason -> ask(call, reason) },
                toolContext = ToolContext(
                    workspace = workspace,
                    sessionId = session,
                    recorder = recorder,
                ),
            )

            val builder = StringBuilder()
            val notes = mutableListOf<ToolNote>()
            var failure: String? = null

            job = viewModelScope.launch {
                runtime.run(
                    TurnRequest(
                        provider = provider.first,
                        model = provider.second,
                        system = systemPrompt(workspace, plan),
                        history = history,
                        userMessage = trimmed,
                        maxIterations = app.prefs.maxIterations().first(),
                    ),
                ).collect { event ->
                    when (event) {
                        is AgentEvent.TextDelta -> {
                            builder.append(event.text)
                            update(assistantId) { it.copy(text = builder.toString()) }
                        }

                        is AgentEvent.ReasoningDelta -> Unit

                        is AgentEvent.ToolStarted -> {
                            notes += ToolNote(event.call.name, event.call.argumentsJson.take(160), true)
                            update(assistantId) { it.copy(tools = notes.toList()) }
                        }

                        is AgentEvent.ToolFinished -> {
                            if (notes.isNotEmpty()) {
                                val last = notes.last()
                                notes[notes.lastIndex] = last.copy(
                                    detail = last.detail + "\n→ " + event.result.content.take(300),
                                    ok = event.result.ok,
                                )
                                update(assistantId) { it.copy(tools = notes.toList()) }
                            }
                        }

                        is AgentEvent.NeedsApproval -> Unit
                        is AgentEvent.Usage -> Unit
                        is AgentEvent.Done -> Unit
                        is AgentEvent.Failed -> failure = event.message
                    }
                }

                val text = builder.toString()
                update(assistantId) {
                    it.copy(
                        streaming = false,
                        text = if (text.isBlank() && failure != null) "Не получилось: $failure" else text,
                        failed = failure != null,
                    )
                }

                if (text.isNotBlank()) {
                    app.db.messages().insert(
                        MessageEntity(
                            sessionId = session,
                            role = "assistant",
                            content = text,
                            createdAt = System.currentTimeMillis(),
                        ),
                    )
                    app.db.sessions().touch(session, System.currentTimeMillis())
                }

                _running.value = false
                _pending.value = null
            }
        }
    }

    fun cancel() {
        job?.cancel()
        waiting?.complete(false)
        waiting = null
        _pending.value = null
        _running.value = false
        _messages.update { list ->
            list.map {
                if (it.streaming) it.copy(streaming = false, text = it.text.ifBlank { "остановлено" }) else it
            }
        }
    }

    fun resolveApproval(allowed: Boolean, remember: Boolean) {
        val current = _pending.value
        if (remember && allowed && current != null) {
            trusted += current.call.name + " " + current.call.argumentsJson.take(40)
        }
        waiting?.complete(allowed)
        waiting = null
        _pending.value = null
    }

    private suspend fun ask(call: ToolCall, reason: String): Boolean {
        val gate = CompletableDeferred<Boolean>()
        waiting = gate
        _pending.value = PendingApproval(call, reason)
        return gate.await()
    }

    private suspend fun resolveProvider(): Pair<LlmProvider, String>? {
        val role = app.prefs.role(AppPrefs.Slot.MAIN).first()
        val providerId = role.providerId ?: return null
        val modelId = role.modelId ?: return null
        val entity = app.db.providers().byId(providerId) ?: return null
        val provider = app.factory.create(entity) ?: return null
        return provider to modelId
    }

    private suspend fun workspaceDir(): File {
        val saved = app.prefs.workspace().first()
        val dir = if (saved.isNullOrBlank()) app.defaultWorkspace() else File(saved)
        dir.mkdirs()
        return dir
    }

    private suspend fun ensureSession(title: String, workspace: File): Long {
        sessionId?.let { return it }
        val now = System.currentTimeMillis()
        val created = app.db.sessions().insert(
            SessionEntity(
                title = title.take(60),
                workspacePath = workspace.absolutePath,
                createdAt = now,
                updatedAt = now,
            ),
        )
        sessionId = created
        return created
    }

    private suspend fun statusText(): String {
        val role = app.prefs.role(AppPrefs.Slot.MAIN).first()
        val workspace = app.prefs.workspace().first() ?: app.defaultWorkspace().absolutePath
        return buildString {
            appendLine("модель: " + (role.modelId ?: "не выбрана"))
            appendLine("провайдер: " + (role.providerId ?: "не выбран"))
            appendLine("режим: " + if (_planMode.value) "план (только чтение)" else "действие")
            append("рабочая папка: " + workspace)
        }
    }

    private fun helpText(): String = buildString {
        appendLine("Команды:")
        appendLine("/plan [on|off] - только читать и предлагать")
        appendLine("/diff - что агент менял в последнем ходе")
        appendLine("/undo - откатить последний ход")
        appendLine("/status - модель, режим, рабочая папка")
        appendLine("/reset - новая сессия")
        append("/help - эта справка")
    }

    private fun handleCommand(input: String) {
        val parts = input.removePrefix("/").split(Regex("\\s+"))
        val answer: String
        var resetSession = false

        when (parts.firstOrNull()?.lowercase()) {
            "help", "?" -> answer = helpText()

            "plan" -> {
                val wanted = parts.getOrNull(1)?.lowercase()
                _planMode.value = when (wanted) {
                    "on", "вкл", "включить" -> true
                    "off", "выкл", "выключить" -> false
                    else -> !_planMode.value
                }
                answer = if (_planMode.value) {
                    "План-режим включён: читаю, но ничего не меняю."
                } else {
                    "План-режим выключен: работаю с файлами и командами."
                }
            }

            "undo" -> answer = runCatching {
                val session = sessionId ?: return@runCatching "ход пока не начинался"
                val report = app.checkpoints.restoreLatest(session, workspaceBlocking())
                if (report == null) "откатывать нечего" else {
                    "откатил: восстановлено " + report.restored + ", удалено " + report.deleted +
                        ", пропущено " + report.skipped
                }
            }.getOrElse { "откат не удался: " + (it.message ?: it.toString()) }

            "diff" -> answer = runCatching {
                val session = sessionId ?: return@runCatching "ход пока не начинался"
                val turn = app.checkpoints.latest(session) ?: return@runCatching "снимков нет"
                app.checkpoints.diff(session, turn, workspaceBlocking())
            }.getOrElse { "дифф не получился: " + (it.message ?: it.toString()) }

            "reset", "new" -> {
                sessionId = null
                resetSession = true
                answer = "новая сессия: история чистая"
            }

            "status" -> answer = runBlocking { statusText() }

            else -> answer = "не знаю команду " + input + ". Напиши /help"
        }

        _status.value = null
        if (resetSession) _messages.value = emptyList()
        append(ChatMessage(id = ids.incrementAndGet(), fromUser = false, text = answer))
    }

    private fun workspaceBlocking(): File {
        val saved = runBlocking { app.prefs.workspace().first() }
        val dir = if (saved.isNullOrBlank()) app.defaultWorkspace() else File(saved)
        dir.mkdirs()
        return dir
    }

    private fun systemPrompt(workspace: File, plan: Boolean): String {
        val agents = File(workspace, "AGENTS.md")
        val projectRules = if (agents.isFile) agents.readText().take(4000) else ""
        return buildString {
            appendLine("Ты MargyCore — агент для работы с кодом прямо на телефоне.")
            appendLine("Рабочая папка: ${workspace.absolutePath}")
            appendLine("Действуй, а не рассуждай: читай файлы, правь точечно, проверяй результат.")
            appendLine("Правки делай через edit_file, чтобы не терять остальной файл.")
            appendLine("Проверяй результат командами: то, что не проверено, считается не сделанным.")
            if (plan) {
                appendLine("Сейчас план-режим: файлы менять нельзя, команды на запись тоже.")
                appendLine("Исследуй проект и верни план: что менять, в каких файлах, чем проверить.")
            }
            if (projectRules.isNotBlank()) {
                appendLine()
                appendLine("Правила проекта из AGENTS.md:")
                appendLine(projectRules)
            }
        }
    }

    private fun append(message: ChatMessage) {
        _messages.update { it + message }
    }

    private fun update(id: Long, transform: (ChatMessage) -> ChatMessage) {
        _messages.update { list -> list.map { if (it.id == id) transform(it) else it } }
    }
}

