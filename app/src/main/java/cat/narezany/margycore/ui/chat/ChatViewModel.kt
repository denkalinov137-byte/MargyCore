package cat.narezany.margycore.ui.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cat.narezany.margycore.AppContainer
import cat.narezany.margycore.agent.AgentEvent
import cat.narezany.margycore.agent.AgentRuntime
import cat.narezany.margycore.agent.ApprovalGate
import cat.narezany.margycore.agent.ToolPreview
import cat.narezany.margycore.agent.TurnRequest
import cat.narezany.margycore.data.AppPrefs
import cat.narezany.margycore.data.MessageEntity
import cat.narezany.margycore.data.SessionEntity
import cat.narezany.margycore.llm.LlmMessage
import cat.narezany.margycore.llm.ToolCall
import cat.narezany.margycore.tools.PermissionEngine
import cat.narezany.margycore.tools.PermissionRules
import cat.narezany.margycore.tools.Question
import cat.narezany.margycore.tools.QuestionAsker
import cat.narezany.margycore.tools.Risk
import cat.narezany.margycore.tools.TodoStatus
import cat.narezany.margycore.tools.ToolContext
import cat.narezany.margycore.tools.ToolRegistry
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Состояние экрана чата: очереди, ходы, снимки файлов, задачи и вопросы.
 * Экран только рисует то, что лежит в этих потоках.
 */
class ChatViewModel(private val app: AppContainer) : ViewModel() {
    private val ids = AtomicLong(System.currentTimeMillis())
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()
    private val _status = MutableStateFlow<String?>(null)
    val status: StateFlow<String?> = _status.asStateFlow()
    private val _pending = MutableStateFlow<PendingApproval?>(null)
    val pending: StateFlow<PendingApproval?> = _pending.asStateFlow()
    private val _question = MutableStateFlow<PendingQuestion?>(null)
    val question: StateFlow<PendingQuestion?> = _question.asStateFlow()
    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()
    private val _needsSetup = MutableStateFlow(false)
    val needsSetup: StateFlow<Boolean> = _needsSetup.asStateFlow()
    private val _planMode = MutableStateFlow(false)
    val planMode: StateFlow<Boolean> = _planMode.asStateFlow()
    private val _swarm = MutableStateFlow(false)
    val swarm: StateFlow<Boolean> = _swarm.asStateFlow()
    private val _todos = MutableStateFlow<List<TodoItem>>(emptyList())
    val todos: StateFlow<List<TodoItem>> = _todos.asStateFlow()
    private val _progress = MutableStateFlow(0 to 0)
    val progress: StateFlow<Pair<Int, Int>> = _progress.asStateFlow()
    private val _card = MutableStateFlow<String?>(null)
    val card: StateFlow<String?> = _card.asStateFlow()
    private val _turns = MutableStateFlow<List<TurnRow>>(emptyList())
    val turns: StateFlow<List<TurnRow>> = _turns.asStateFlow()
    private val _sessions = MutableStateFlow<List<SessionRow>>(emptyList())
    val sessions: StateFlow<List<SessionRow>> = _sessions.asStateFlow()
    private val _queue = MutableStateFlow<List<QueuedMessage>>(emptyList())
    val queue: StateFlow<List<QueuedMessage>> = _queue.asStateFlow()
    private val _chips = MutableStateFlow(StatusChips("модель не выбрана", "папка не выбрана", false, false, 25))
    val chips: StateFlow<StatusChips> = _chips.asStateFlow()
    private val _linux = MutableStateFlow(false)
    val linux: StateFlow<Boolean> = _linux.asStateFlow()
    private var linuxBusy = false
    private var sessionId: Long? = null
    private var turnJob: Job? = null
    private val trusted = mutableSetOf<String>()
    private var waiting: CompletableDeferred<Boolean>? = null
    private var askGate: CompletableDeferred<String>? = null
    private var activeEngine: PermissionEngine? = null
    private var activeRegistry: ToolRegistry? = null
    private var contextFromId: Long = 0L
    private var customText: String = ""
    private var tokenTotal = 0L

    init {
        refreshSetup()
        loadSessions()
        resumeLastSession()
        viewModelScope.launch {
            app.db.providers().observeAll().collect { list -> _needsSetup.value = list.isEmpty() }
        }
        viewModelScope.launch {
            _swarm.value = app.prefs.swarmEnabled().first()
            val savedLinux = app.prefs.linuxEnabled().first()
            _linux.value = savedLinux
            app.linuxOn = savedLinux
            refreshChips()
        }
    }

    /** После перезапуска возвращаемся в последний разговор, а не начинаем с нуля. */
    private fun resumeLastSession() {
        viewModelScope.launch {
            val last = app.prefs.lastSession().first()
            if (last != null && app.db.sessions().byId(last) != null) {
                openSession(last)
            }
        }
    }

    /** Список сессий: прошлые разговоры можно открыть и продолжить. */
    fun loadSessions() {
        viewModelScope.launch {
            val rows = app.db.sessions().observeAll().first()
            _sessions.value = rows.map { row ->
                SessionRow(id = row.id, title = row.title, workspace = row.workspacePath, updatedAt = row.updatedAt)
            }
        }
    }

    fun refreshSetup() {
        viewModelScope.launch {
            _needsSetup.value = app.db.providers().observeAll().first().isEmpty()
            customText = app.prefs.customCommands().first()
            refreshChips()
        }
    }

    fun clearStatus() { _status.value = null }

    fun togglePlan() { setPlanMode(!_planMode.value) }

    fun setPlanMode(on: Boolean) {
        _planMode.value = on
        _status.value = if (on) "план-режим: читаю, файлы не трогаю" else null
        refreshChips()
    }

    fun toggleSwarm() { setSwarm(!_swarm.value) }

    /** Рой - дополнительная функция: без него инструмента worker в списке нет. */
    fun setSwarm(on: Boolean) {
        _swarm.value = on
        viewModelScope.launch { app.prefs.setSwarmEnabled(on) }
        _status.value = if (on) "рой включён: могу звать worker и reviewer" else "рой выключен: работаю один"
        refreshChips()
    }

    /** Linux - тоже инструмент по желанию: shell идёт через proot, только если rootfs установлен. */
    fun toggleLinux() { setLinux(!_linux.value) }

    fun setLinux(on: Boolean) {
        _linux.value = on
        viewModelScope.launch { app.setLinuxEnabled(on) }
        _status.value = if (on) "Linux включён: команды идут через Debian" else "Linux выключен: команды идут через Android"
    }

    fun installLinux() {
        if (linuxBusy) {
            _status.value = "Debian уже качается"
            return
        }
        linuxBusy = true
        _status.value = "ставлю Debian: это надолго, распаковка идёт в фоне, не закрывай приложение"
        viewModelScope.launch {
            val message = runCatching { app.installLinux() }
                .getOrElse { "сбой установки: " + (it.message ?: it.toString()) }
            linuxBusy = false
            _status.value = message
        }
    }

    fun uninstallLinux() {
        if (linuxBusy) {
            _status.value = "сначала дождись конца установки"
            return
        }
        app.uninstallLinux()
        _status.value = "Debian удалён"
    }

    fun showLinuxStatus() {
        viewModelScope.launch { _status.value = app.linuxStatus() }
    }

    fun refreshChips() {
        viewModelScope.launch {
            val role = app.prefs.role(AppPrefs.Slot.MAIN).first()
            val workspace = app.prefs.workspace().first() ?: app.defaultWorkspace().absolutePath
            _chips.value = StatusChips(
                model = role.modelId ?: "модель не выбрана",
                workspace = workspace,
                plan = _planMode.value,
                swarm = _swarm.value,
                iterations = app.prefs.maxIterations().first(),
            )
        }
    }

    fun commands(query: String): List<CommandInfo> = Commands.match(query, Commands.all(customText))

    fun send(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        if (_running.value) {
            _queue.update { it + QueuedMessage(ids.incrementAndGet(), trimmed) }
            _status.value = "занято, поставил в очередь"
            return
        }
        if (Commands.isCommand(trimmed)) {
            handleCommand(trimmed)
            return
        }
        turnJob = viewModelScope.launch { runTurn(trimmed) }
    }

    fun dropQueued(id: Long) {
        _queue.update { list -> list.filterNot { it.id == id } }
    }

    fun sendQueuedNow(id: Long) {
        val item = _queue.value.firstOrNull { it.id == id } ?: return
        if (_running.value) {
            _status.value = "сначала остановите текущий ход"
            return
        }
        _queue.update { list -> list.filterNot { it.id == id } }
        turnJob = viewModelScope.launch { runTurn(item.text) }
    }

    fun cancel() {
        turnJob?.cancel()
        turnJob = null
        waiting?.complete(false)
        waiting = null
        askGate?.complete("")
        askGate = null
        _pending.value = null
        _question.value = null
        _running.value = false
        _messages.update { list ->
            list.map {
                if (it.streaming) it.copy(streaming = false, text = if (it.text.isBlank()) "остановлено" else it.text) else it
            }
        }
    }

    fun resolveApproval(allowed: Boolean, remember: Boolean) {
        val current = _pending.value ?: return
        if (allowed && remember) {
            activeEngine?.trustTool(current.call.name)
            commandOf(current.call)?.let { activeEngine?.trustCommand(it) }
            trusted += current.call.name
        }
        waiting?.complete(allowed)
        waiting = null
        _pending.value = null
    }

    fun answerQuestion(text: String) {
        val gate = askGate
        askGate = null
        _question.value = null
        gate?.complete(text)
    }

    fun dismissQuestion() {
        val gate = askGate
        askGate = null
        _question.value = null
        gate?.complete("")
    }

    fun clearCard() {
        val session = sessionId ?: return
        app.sessionState(session).setUi(null)
        _card.value = null
    }

    fun stopBackground() {
        val session = sessionId ?: return
        app.sessionState(session).processes().stopAll()
        _status.value = "остановил фоновые процессы"
    }

    fun setWorkspace(path: String) {
        val target = path.trim()
        if (target.isEmpty()) return
        viewModelScope.launch {
            app.prefs.setWorkspace(target)
            refreshChips()
            _status.value = "рабочая папка: " + target
        }
    }

    fun startNewSession() {
        val previous = sessionId
        if (previous != null) app.releaseSession(previous)
        sessionId = null
        contextFromId = 0L
        trusted.clear()
        _messages.value = emptyList()
        _todos.value = emptyList()
        _progress.value = 0 to 0
        _card.value = null
        _turns.value = emptyList()
        _queue.value = emptyList()
        tokenTotal = 0L
        loadSessions()
    }

    fun openSession(id: Long) {
        viewModelScope.launch {
            val entity = app.db.sessions().byId(id) ?: return@launch
            val previous = sessionId
            if (previous != null && previous != id) app.releaseSession(previous)
            sessionId = id
            contextFromId = 0L
            _messages.value = app.db.messages().list(id).map { row ->
                ChatMessage(
                    id = ids.incrementAndGet(),
                    fromUser = row.role == "user",
                    text = row.content,
                    turnId = row.turnId,
                    tokens = row.tokensIn to row.tokensOut,
                )
            }
            app.prefs.setLastSession(id)
            syncSessionUi(id)
            loadSessions()
            _status.value = "открыл сессию: " + entity.title
        }
    }

    /** Копия сессии: ветвим разговор, не теряя оригинальную историю. */
    fun forkSession() {
        viewModelScope.launch {
            val session = sessionId ?: return@launch
            val entity = app.db.sessions().byId(session) ?: return@launch
            val now = System.currentTimeMillis()
            val created = app.db.sessions().insert(
                SessionEntity(
                    title = "копия: " + entity.title.take(50),
                    workspacePath = entity.workspacePath,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
            app.db.messages().list(session).forEach { row ->
                app.db.messages().insert(row.copy(id = 0L, sessionId = created))
            }
            sessionId = created
            app.prefs.setLastSession(created)
            loadSessions()
            _status.value = "сделал копию сессии и продолжил в ней"
        }
    }

    fun deleteSession(id: Long) {
        viewModelScope.launch {
            if (sessionId == id) startNewSession()
            app.releaseSession(id)
            app.db.sessions().delete(id)
            loadSessions()
            _status.value = "удалил сессию"
        }
    }

    fun exportTranscript() {
        viewModelScope.launch {
            val session = sessionId
            if (session == null) {
                _status.value = "сессия ещё не начата"
                return@launch
            }
            val dir = app.workspaceDir()
            val file = File(dir, "margycore-transcript-" + System.currentTimeMillis() + ".md")
            val result = runCatching {
                val text = buildString {
                    app.db.messages().list(session).forEach { row ->
                        appendLine("## " + row.role)
                        appendLine(row.content)
                        appendLine()
                    }
                }
                file.writeText(text)
                file.absolutePath
            }
            _status.value = if (result.isSuccess) "сохранил: " + result.getOrNull()
            else "не сохранил: " + (result.exceptionOrNull()?.message ?: "ошибка")
        }
    }

    fun rewind(turnId: Long) {
        if (_running.value) {
            _status.value = "сначала остановите текущий ход"
            return
        }
        viewModelScope.launch { _status.value = rewindText(turnId) }
    }

    private suspend fun rewindText(turnId: Long): String {
        val session = sessionId ?: return "ход пока не начинался"
        return runCatching {
            val report = app.checkpoints.restoreFrom(session, turnId, app.workspaceDir())
            app.db.messages().deleteFromTurnOnward(session, turnId)
            _messages.update { list -> list.filter { it.turnId == null || it.turnId < turnId } }
            syncSessionUi(session)
            "откатил к ходу " + turnId + ": восстановлено " + report.restored + ", удалено " + report.deleted + ", пропущено " + report.skipped
        }.getOrElse { "откат не удался: " + (it.message ?: it.toString()) }
    }

    private suspend fun undoLast(): String {
        val session = sessionId ?: return "ход пока не начинался"
        val turn = app.checkpoints.latest(session) ?: return "откатывать нечего"
        return runCatching {
            val report = app.checkpoints.restore(session, turn, app.workspaceDir()) ?: return@runCatching "снимок не найден"
            app.db.messages().deleteFromTurn(session, turn)
            _messages.update { list -> list.filter { it.turnId == null || it.turnId < turn } }
            syncSessionUi(session)
            "откатил ход " + turn + ": восстановлено " + report.restored + ", удалено " + report.deleted + ", пропущено " + report.skipped
        }.getOrElse { "откат не удался: " + (it.message ?: it.toString()) }
    }

    private suspend fun showDiff(turn: Long?): String {
        val session = sessionId ?: return "ход пока не начинался"
        val target = turn ?: app.checkpoints.latest(session) ?: return "снимков нет"
        return runCatching { app.checkpoints.diff(session, target, app.workspaceDir()) }
            .getOrElse { "дифф не получился: " + (it.message ?: it.toString()) }
    }

    private suspend fun runTurn(text: String) {
        if (_running.value) {
            _queue.update { it + QueuedMessage(ids.incrementAndGet(), text) }
            return
        }
        var resolved = app.providerFor(AppPrefs.Slot.MAIN)
        var fallback = false
        if (resolved == null) {
            resolved = app.providerFor(AppPrefs.Slot.WORKER) ?: app.providerFor(AppPrefs.Slot.REVIEWER)
            fallback = resolved != null
        }
        if (resolved == null) {
            _needsSetup.value = true
            _status.value = "Сначала добавь провайдера в настройках"
            return
        }
        val provider = resolved
        val budget = app.prefs.maxTokens().first()
        if (budget > 0 && tokenTotal >= budget) {
            _status.value = "лимит токенов исчерпан: " + tokenTotal + " из " + budget + ". Нужен /reset или больше /budget"
            return
        }
        val workspace = app.workspaceDir()
        val session = ensureSession(text, workspace)
        val turnId = nextTurnId(session)
        val plan = _planMode.value
        app.db.messages().insert(
            MessageEntity(
                sessionId = session,
                role = "user",
                content = text,
                modelId = provider.second,
                createdAt = System.currentTimeMillis(),
                turnId = turnId,
            ),
        )
        val history = historyFor(session, turnId)
        append(ChatMessage(id = ids.incrementAndGet(), fromUser = true, text = text, turnId = turnId))
        val assistantId = ids.incrementAndGet()
        append(ChatMessage(id = assistantId, fromUser = false, text = "", streaming = true, turnId = turnId))
        _running.value = true
        _status.value = if (fallback) "основная модель не настроена: отвечаю запасной" else null
        val state = app.sessionState(session)
        val recorder = app.checkpoints.open(session, turnId, workspace)
        app.checkpoints.note(session, turnId, text)
        val registry = app.registryFor(_swarm.value).filtered { tool ->
            !plan || tool.risk == Risk.SAFE || tool.name == "shell"
        }
        val engine = PermissionEngine(
            trustedPatterns = trusted.toSet(),
            planMode = plan,
            rules = PermissionRules.parse(app.prefs.permissionRules().first()),
        )
        activeEngine = engine
        activeRegistry = registry
        val runtime = AgentRuntime(
            registry = registry,
            permissions = engine,
            approval = ApprovalGate { call, reason -> ask(call, reason) },
            toolContext = ToolContext(
                workspace = workspace,
                sessionId = session,
                recorder = recorder,
                state = state,
                question = QuestionAsker { questions -> askUser(questions) },
            ),
        )
        val builder = StringBuilder()
        val reasoning = StringBuilder()
        val notes = mutableListOf<ToolNote>()
        val started = HashMap<String, Long>()
        var tokens = 0 to 0
        var failure: String? = null
        try {
            runtime.run(
                TurnRequest(
                    provider = provider.first,
                    model = resolved.second,
                    system = systemPrompt(workspace),
                    history = history,
                    userMessage = text,
                    maxIterations = app.prefs.maxIterations().first(),
                ),
            ).collect { event ->
                when (event) {
                    is AgentEvent.TextDelta -> {
                        builder.append(event.text)
                        update(assistantId) { it.copy(text = builder.toString()) }
                    }
                    is AgentEvent.ReasoningDelta -> {
                        reasoning.append(event.text)
                        update(assistantId) { it.copy(reasoning = reasoning.toString()) }
                    }
                    is AgentEvent.ToolStarted -> {
                        started[event.call.id] = System.currentTimeMillis()
                        notes += ToolNote(name = event.call.name, detail = "выполняется", ok = true, preview = previewOf(event.call), state = ToolState.RUNNING)
                        update(assistantId) { it.copy(tools = notes.toList()) }
                    }
                    is AgentEvent.ToolFinished -> {
                        val index = notes.indexOfLast { note -> note.name == event.call.name && note.state == ToolState.RUNNING }
                        if (index >= 0) {
                            val begin = started[event.call.id] ?: System.currentTimeMillis()
                            notes[index] = notes[index].copy(
                                detail = event.result.content.take(700),
                                ok = event.result.ok,
                                state = if (event.result.ok) ToolState.OK else ToolState.FAILED,
                                durationMs = System.currentTimeMillis() - begin,
                            )
                            update(assistantId) { it.copy(tools = notes.toList()) }
                        }
                    }
                    is AgentEvent.NeedsApproval -> Unit
                    is AgentEvent.Usage -> {
                        tokenTotal += (event.input + event.output)
                        tokens = (tokens.first + event.input) to (tokens.second + event.output)
                        update(assistantId) { it.copy(tokens = tokens) }
                    }
                    is AgentEvent.Done -> Unit
                    is AgentEvent.Failed -> failure = event.message
                }
            }
        } finally {
            activeEngine = null
            activeRegistry = null
            _running.value = false
            _pending.value = null
            _question.value = null
        }
        val answer = builder.toString()
        val finalText = if (answer.isBlank() && failure != null) "Не получилось: " + failure else answer
        update(assistantId) {
            it.copy(
                streaming = false,
                text = finalText,
                failed = failure != null,
                tokens = tokens,
                uiJson = state.ui(),
            )
        }
        if (finalText.isNotBlank()) {
            app.db.messages().insert(
                MessageEntity(
                    sessionId = session,
                    role = "assistant",
                    content = finalText,
                    modelId = resolved.second,
                    tokensIn = tokens.first,
                    tokensOut = tokens.second,
                    createdAt = System.currentTimeMillis(),
                    turnId = turnId,
                ),
            )
            app.db.sessions().touch(session, System.currentTimeMillis())
            app.prefs.addTokens(AppPrefs.Slot.MAIN, (tokens.first + tokens.second).toLong())
        }
        syncSessionUi(session)
        drainQueue()
    }

    private fun drainQueue() {
        val next = _queue.value.firstOrNull() ?: return
        _queue.update { it.drop(1) }
        turnJob = viewModelScope.launch { runTurn(next.text) }
    }

    private fun handleCommand(input: String) {
        viewModelScope.launch {
            val parsed = Commands.parse(input) ?: return@launch
            val builtIn = Commands.builtIn.map { it.name }.toSet()
            if (parsed.name !in builtIn) {
                val custom = Commands.custom(customText).firstOrNull { it.name == parsed.name }
                if (custom != null) {
                    val template = custom.template.orEmpty()
                    if (template.isBlank()) {
                        say("у команды /" + custom.name + " нет текста-подстановки")
                        return@launch
                    }
                    append(ChatMessage(id = ids.incrementAndGet(), fromUser = true, text = input))
                    runTurn(Commands.expand(template, parsed.args))
                    return@launch
                }
            }
            _status.value = null
            say(dispatch(parsed))
        }
    }

    private fun say(text: String) {
        append(ChatMessage(id = ids.incrementAndGet(), fromUser = false, text = text))
    }

    private suspend fun dispatch(parsed: ParsedCommand): String = when (parsed.name) {
        "help" -> ChatText.helpText()
        "plan" -> {
            setPlanMode(wanted(_planMode.value, parsed.args.firstOrNull()))
            if (_planMode.value) "План-режим включён: читаю, но ничего не меняю." else "План-режим выключен: работаю с файлами и командами."
        }
        "swarm" -> {
            setSwarm(wanted(_swarm.value, parsed.args.firstOrNull()))
            if (_swarm.value) "Рой включён: могу звать worker и reviewer." else "Рой выключен: работаю один."
        }
        "linux" -> {
            setLinux(wanted(_linux.value, parsed.args.firstOrNull()))
            if (_linux.value) "Linux включён: команды идут через Debian." else "Linux выключен: команды идут через Android."
        }
        "budget" -> {
            val value = parsed.args.firstOrNull()?.toLongOrNull() ?: 0L
            app.prefs.setMaxTokens(value.toInt())
            val main = app.prefs.tokens(AppPrefs.Slot.MAIN).first()
            val worker = app.prefs.tokens(AppPrefs.Slot.WORKER).first()
            val reviewer = app.prefs.tokens(AppPrefs.Slot.REVIEWER).first()
            val spent = "израсходовано: основная " + main + ", воркер " + worker + ", ревьюер " + reviewer
            if (value <= 0L) "лимит токенов снят. " + spent else "лимит токенов: " + value + " за сессию. " + spent
        }
        "status", "model" -> statusText()
        "reset", "new" -> {
            startNewSession()
            "новая сессия: история чистая"
        }
        "undo" -> undoLast()
        "diff" -> showDiff(parsed.args.firstOrNull()?.toLongOrNull())
        "rewind" -> {
            val target = parsed.args.firstOrNull()?.toLongOrNull()
            if (target == null) "нужен номер хода, например /rewind 12. Список ходов - /turns" else rewindText(target)
        }
        "turns" -> turnsText()
        "rules" -> ChatText.rulesText(PermissionRules.parse(app.prefs.permissionRules().first()))
        "trust" -> trustText(parsed)
        "memory" -> memoryText(parsed)
        "init" -> initAgents()
        "compact" -> compactHistory()
        else -> "не знаю команду /" + parsed.name + ". Напиши /help"
    }

    private fun wanted(current: Boolean, arg: String?): Boolean {
        val text = arg?.lowercase()?.trim()
        return when {
            text == null -> !current
            text == "on" || text == "вкл" || text == "включить" -> true
            text == "off" || text == "выкл" || text == "выключить" -> false
            else -> !current
        }
    }

    private suspend fun statusText(): String {
        val role = app.prefs.role(AppPrefs.Slot.MAIN).first()
        val workspace = app.prefs.workspace().first() ?: app.defaultWorkspace().absolutePath
        return ChatText.statusText(
            model = role.modelId ?: "не выбрана",
            provider = role.providerId ?: "не выбран",
            plan = _planMode.value,
            swarm = _swarm.value,
            iterations = app.prefs.maxIterations().first(),
            workspace = workspace,
            done = _progress.value.first,
            total = _progress.value.second,
            queued = _queue.value.size,
        )
    }

    private suspend fun turnsText(): String {
        val session = sessionId ?: return "ход пока не начинался"
        syncSessionUi(session)
        return ChatText.turnsText(_turns.value)
    }

    private fun trustText(parsed: ParsedCommand): String {
        val prefix = parsed.args.joinToString(" ").trim()
        if (prefix.isEmpty()) return ChatText.trustedText(trusted.sorted())
        activeEngine?.trustCommand(prefix)
        trusted += prefix
        return "больше не спрошу про: " + prefix
    }

    private suspend fun memoryText(parsed: ParsedCommand): String {
        val file = File(app.workspaceDir(), "AGENTS.md")
        val addition = parsed.args.joinToString(" ").trim()
        return runCatching {
            if (addition.isEmpty()) {
                if (!file.isFile) "правил проекта нет: напиши /init, и я создам AGENTS.md" else ChatText.memoryView(file.readText().take(4000))
            } else {
                val current = if (file.isFile) file.readText() else ""
                file.writeText(current.trimEnd() + Char(10) + "- " + addition + Char(10))
                "записал в правила проекта: " + addition
            }
        }.getOrElse { "не вышло с AGENTS.md: " + (it.message ?: it.toString()) }
    }

    private suspend fun initAgents(): String {
        val file = File(app.workspaceDir(), "AGENTS.md")
        if (file.isFile) return "AGENTS.md уже есть: " + file.absolutePath
        return runCatching {
            file.writeText(ChatText.agentsTemplate())
            "создал " + file.absolutePath + ": впиши туда свои правила, я читаю их каждый ход"
        }.getOrElse { "не создал: " + (it.message ?: it.toString()) }
    }

    private suspend fun compactHistory(): String {
        val session = sessionId ?: return "сессия ещё не начата"
        val rows = app.db.messages().list(session).filter { it.role == "user" || it.role == "assistant" }
        if (rows.size <= 12) return "сжимать пока нечего"
        val keep = rows.takeLast(8)
        val dropped = rows.dropLast(8)
        val first = keep.firstOrNull() ?: return "история пустая"
        val digest = ChatText.digest(dropped.map { row -> row.role to row.content })
        app.db.messages().insert(
            MessageEntity(
                sessionId = session,
                role = "assistant",
                content = digest,
                createdAt = System.currentTimeMillis(),
            ),
        )
        contextFromId = first.id
        append(ChatMessage(id = ids.incrementAndGet(), fromUser = false, text = digest))
        return "сжал историю: " + dropped.size + " сообщений убрано из контекста"
    }

    private suspend fun ask(call: ToolCall, reason: String): Boolean {
        val gate = CompletableDeferred<Boolean>()
        waiting = gate
        _pending.value = PendingApproval(
            call = call,
            reason = reason,
            preview = previewOf(call),
            risk = activeRegistry?.byName(call.name)?.risk?.name ?: "",
        )
        return gate.await()
    }

    private suspend fun askUser(questions: List<Question>): String {
        val item = questions.firstOrNull() ?: return ""
        val gate = CompletableDeferred<String>()
        askGate = gate
        _question.value = PendingQuestion(
            id = ids.incrementAndGet(),
            header = item.header,
            text = item.text,
            options = item.options.map { option -> option.label },
            multi = item.multi,
        )
        return gate.await()
    }

    private fun argsOf(call: ToolCall): JsonObject =
        runCatching { json.parseToJsonElement(call.argumentsJson).jsonObject }.getOrElse { JsonObject(emptyMap()) }

    private fun previewOf(call: ToolCall): String = ToolPreview.of(call.name, argsOf(call))

    private fun commandOf(call: ToolCall): String? {
        val args = argsOf(call)
        for (key in listOf("command", "cmd", "script", "path", "file_path", "url")) {
            val value = args[key]?.jsonPrimitive?.contentOrNull
            if (!value.isNullOrBlank()) return value
        }
        return null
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
        app.prefs.setLastSession(created)
        return created
    }

    private suspend fun nextTurnId(session: Long): Long {
        val last = app.db.messages().list(session).mapNotNull { it.turnId }.maxOrNull() ?: 0L
        return last + 1L
    }

    private suspend fun historyFor(session: Long, turnId: Long): List<LlmMessage> {
        val floor = contextFromId
        return app.db.messages().list(session)
            .filter { it.role == "user" || it.role == "assistant" }
            .filter { it.turnId == null || it.turnId != turnId }
            .filter { it.id >= floor }
            .map { LlmMessage(role = it.role, content = it.content, toolCallId = it.toolCallId) }
    }

    private suspend fun syncSessionUi(session: Long) {
        val state = app.sessionState(session)
        _todos.value = state.todos().map { todo ->
            TodoItem(
                id = todo.id,
                text = todo.text,
                mark = todo.status.mark,
                done = todo.status == TodoStatus.DONE || todo.status == TodoStatus.CANCELLED,
            )
        }
        _progress.value = state.progress()
        _card.value = state.ui()
        _turns.value = app.checkpoints.turnInfos(session).map { info ->
            TurnRow(turnId = info.turnId, note = info.note, files = info.files, createdAt = info.createdAt)
        }
    }

    private fun append(message: ChatMessage) {
        _messages.update { it + message }
    }

    private fun update(id: Long, transform: (ChatMessage) -> ChatMessage) {
        _messages.update { list -> list.map { if (it.id == id) transform(it) else it } }
    }

    private suspend fun systemPrompt(workspace: File): String {
        val agents = File(workspace, "AGENTS.md")
        val rules = runCatching { if (agents.isFile) agents.readText().take(4000) else "" }.getOrDefault("")
        val memory = File(workspace, ".margycore/memory.md")
        val notes = runCatching { if (memory.isFile) memory.readText().takeLast(4000) else "" }.getOrDefault("")
        val combined = if (notes.isBlank()) rules else rules + Char(10) + Char(10) + "Заметки проекта:" + Char(10) + notes
        return ChatText.systemPrompt(workspace, combined, _planMode.value, _swarm.value)
    }
}