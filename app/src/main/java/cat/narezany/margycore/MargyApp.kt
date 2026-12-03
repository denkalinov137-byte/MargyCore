package cat.narezany.margycore

import android.app.Application
import android.content.Context
import cat.narezany.margycore.agent.AgentEvent
import cat.narezany.margycore.agent.AgentRuntime
import cat.narezany.margycore.agent.ApprovalGate
import cat.narezany.margycore.agent.TurnRequest
import cat.narezany.margycore.core.CheckpointStore
import cat.narezany.margycore.data.AppDatabase
import cat.narezany.margycore.data.AppPrefs
import cat.narezany.margycore.data.Secrets
import cat.narezany.margycore.llm.LlmMessage
import cat.narezany.margycore.llm.LlmProvider
import cat.narezany.margycore.llm.ProviderFactory
import cat.narezany.margycore.linux.HttpDownloader
import cat.narezany.margycore.linux.ProotInstaller
import cat.narezany.margycore.linux.RootfsManager
import cat.narezany.margycore.tools.AndroidSh
import cat.narezany.margycore.tools.AskUserTool
import cat.narezany.margycore.tools.EditFileTool
import cat.narezany.margycore.tools.GitTool
import cat.narezany.margycore.tools.GlobTool
import cat.narezany.margycore.tools.GrepTool
import cat.narezany.margycore.tools.HttpFetchTool
import cat.narezany.margycore.tools.ListDirTool
import cat.narezany.margycore.tools.McpTool
import cat.narezany.margycore.tools.MemoryTool
import cat.narezany.margycore.tools.PatchTool
import cat.narezany.margycore.tools.PermissionEngine
import cat.narezany.margycore.tools.ReadFileTool
import cat.narezany.margycore.tools.RenderUiTool
import cat.narezany.margycore.tools.Risk
import cat.narezany.margycore.tools.SessionState
import cat.narezany.margycore.tools.ShellBgTool
import cat.narezany.margycore.tools.ShellLauncher
import cat.narezany.margycore.tools.ShellOutputTool
import cat.narezany.margycore.tools.ShellStopTool
import cat.narezany.margycore.tools.ShellTool
import cat.narezany.margycore.tools.TodoTool
import cat.narezany.margycore.tools.Tool
import cat.narezany.margycore.tools.ToolContext
import cat.narezany.margycore.tools.ToolRegistry
import cat.narezany.margycore.tools.WorkerRunner
import cat.narezany.margycore.tools.WorkerTool
import cat.narezany.margycore.tools.WriteFileTool
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

class AppContainer(private val context: Context) {

    val db: AppDatabase = AppDatabase.get(context)
    val secrets: Secrets = Secrets(context)
    val prefs: AppPrefs = AppPrefs(context)
    val factory: ProviderFactory = ProviderFactory(secrets)

    val checkpoints: CheckpointStore = CheckpointStore(File(context.filesDir, "checkpoints"))

    /** Debian живёт в приватной папке; shell идёт через него, только если человек включил Linux. */
    val rootfs: RootfsManager = RootfsManager(File(context.filesDir, "linux"), HttpDownloader())

    /** proot отдельным пакетом Termux: .deb, внутри bin/proot. */
    val proot: ProotInstaller = ProotInstaller(File(context.filesDir, "linux"), HttpDownloader())

    @Volatile var linuxOn: Boolean = false

    private val shellLauncher = object : ShellLauncher {
        override fun argv(command: String): List<String> {
            val launcher = if (linuxOn) rootfs.prootLauncher() else null
            return launcher?.argv(command) ?: AndroidSh.argv(command)
        }
    }

    private val states = ConcurrentHashMap<Long, SessionState>()

    private val workerRunner = WorkerRunner { prompt, role -> runWorker(prompt, role) }

    private val baseTools: List<Tool> = listOf(
        ReadFileTool(),
        ListDirTool(),
        GlobTool(),
        GrepTool(),
        WriteFileTool(),
        EditFileTool(),
        PatchTool(),
        McpTool { prefs.mcpServers().first() },
        MemoryTool(),
        HttpFetchTool(),
        ShellTool(launcher = shellLauncher),
        GitTool(),
        TodoTool(),
        AskUserTool(),
        RenderUiTool(),
        ShellBgTool(),
        ShellOutputTool(),
        ShellStopTool(),
    )

    /** Основной набор: обычный режим. Воркера здесь нет, пока человек не включил рой. */
    val registry: ToolRegistry = ToolRegistry(baseTools)

    fun registryFor(swarm: Boolean): ToolRegistry =
        if (swarm) ToolRegistry(baseTools + WorkerTool(workerRunner)) else registry

    /** Инструменты для воркера: только чтение и git. Песочница всё равно строже. */
    private val workerTools: List<Tool> = listOf(
        ReadFileTool(),
        ListDirTool(),
        GlobTool(),
        GrepTool(),
        McpTool { prefs.mcpServers().first() },
        HttpFetchTool(),
        GitTool(),
        TodoTool(),
    )

    fun sessionState(sessionId: Long): SessionState =
        states.getOrPut(sessionId) { SessionState(sessionId) }

    fun releaseSession(sessionId: Long) {
        states.remove(sessionId)?.processes()?.stopAll()
    }

    fun defaultWorkspace(): File {
        val fallback = File(context.getExternalFilesDir(null), "workspace")
        return fallback.apply { mkdirs() }
    }

    suspend fun workspaceDir(): File {
        val saved = prefs.workspace().first()
        val dir = if (saved.isNullOrBlank()) defaultWorkspace() else File(saved)
        dir.mkdirs()
        return dir
    }

    /** Linux — инструмент по желанию: статус, установка по ссылке человека, удаление. */
    suspend fun linuxStatus(): String = rootfs.statusText()

    /** Копия файла из APK в приватную папку: так Debian ставится без сети. */
    private suspend fun copyAsset(name: String, target: File): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            context.assets.open(name).use { input ->
                target.parentFile?.mkdirs()
                FileOutputStream(target).use { out -> input.copyTo(out) }
            }
            target.isFile && target.length() > 0
        }.getOrDefault(false)
    }

    suspend fun installLinux(): String {
        val archive = File(context.filesDir, "linux/rootfs.tgz")
        if (copyAsset("debian-rootfs.tar.xz", archive)) return rootfs.installFromArchive(archive)
        val url = prefs.linuxUrl().first()
        if (url.isBlank()) return "ссылки на rootfs нет: укажи её в настройках Linux"
        return rootfs.install(url, prefs.linuxSha().first())
    }

    fun uninstallLinux() {
        rootfs.uninstall()
    }

    suspend fun installProot(): String {
        val deb = File(context.filesDir, "linux/proot.deb")
        if (copyAsset("proot.deb", deb)) return proot.installFromDebFile(deb)
        val url = prefs.linuxProotUrl().first()
        if (url.isBlank()) return "ссылки на proot нет: укажи её в настройках Linux"
        return proot.installFromDeb(url)
    }

    fun uninstallProot() {
        proot.uninstall()
    }

    suspend fun setLinuxEnabled(on: Boolean) {
        linuxOn = on
        prefs.setLinuxEnabled(on)
    }

    suspend fun providerFor(slot: AppPrefs.Slot): Pair<LlmProvider, String>? {
        val role = prefs.role(slot).first()
        val providerId = role.providerId ?: return null
        val modelId = role.modelId ?: return null
        val entity = db.providers().byId(providerId) ?: return null
        val provider = factory.create(entity) ?: return null
        return provider to modelId
    }

    /**
     * Воркер живёт в песочнице и в план-режиме: читает, но не может испортить
     * работу основного агента. Спрашивать человека воркеру не разрешено.
     */
    suspend fun runWorker(prompt: String, role: String): String {
        val slot = if (role == "reviewer") AppPrefs.Slot.REVIEWER else AppPrefs.Slot.WORKER
        val resolved = providerFor(slot) ?: providerFor(AppPrefs.Slot.MAIN)
            ?: return "нет настроенной модели для воркера"

        val workspace = workspaceDir()
        val state = SessionState(-System.nanoTime())
        val runtime = AgentRuntime(
            registry = ToolRegistry(workerTools),
            permissions = PermissionEngine(sandboxed = true, planMode = true),
            approval = ApprovalGate { _, _ -> true },
            toolContext = ToolContext(
                workspace = workspace,
                sessionId = state.sessionId,
                sandboxed = true,
                state = state,
            ),
        )

        val answer = StringBuilder()
        var failure: String? = null
        var spent = 0L
        runtime.run(
            TurnRequest(
                provider = resolved.first,
                model = resolved.second,
                system = workerPrompt(workspace, role),
                history = emptyList(),
                userMessage = prompt,
                maxIterations = WORKER_ITERATIONS,
            ),
        ).collect { event ->
            when (event) {
                is AgentEvent.TextDelta -> answer.append(event.text)
                is AgentEvent.Failed -> failure = event.message
                is AgentEvent.Usage -> spent += (event.input + event.output).toLong()
                else -> Unit
            }
        }

        if (spent > 0) prefs.addTokens(slot, spent)
        val text = answer.toString().trim()
        return when {
            text.isNotEmpty() -> text
            failure != null -> "воркер не справился: " + failure
            else -> ""
        }
    }

    private fun workerPrompt(workspace: File, role: String): String = buildString {
        appendLine("Ты MargyCore worker — отдельный агент внутри песочницы.")
        appendLine("Рабочая папка: " + workspace.absolutePath)
        appendLine("Тебе доступно только чтение: исследуй проект и верни плотный вывод без воды.")
        appendLine("Если предлагаешь правку, дай унифицированный дифф: заголовки @@ -a,b +c,d @@, строки с пробелом, минусом и плюсом.")
        if (role == "reviewer") {
            appendLine("Роль проверителя: ищи ошибки, риски и места, где код сломается.")
        }
        appendLine("Не выдумывай: чего не нашёл, о том скажи прямо.")
    }

    private companion object {
        private const val WORKER_ITERATIONS = 12
    }
}

class MargyApp : Application() {
    val container: AppContainer by lazy { AppContainer(this) }
}