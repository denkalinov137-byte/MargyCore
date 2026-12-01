package cat.narezany.margycore

import android.app.Application
import android.content.Context
import cat.narezany.margycore.data.AppDatabase
import cat.narezany.margycore.data.AppPrefs
import cat.narezany.margycore.data.Secrets
import cat.narezany.margycore.llm.ProviderFactory
import cat.narezany.margycore.tools.EditFileTool
import cat.narezany.margycore.tools.GlobTool
import cat.narezany.margycore.tools.GrepTool
import cat.narezany.margycore.tools.HttpFetchTool
import cat.narezany.margycore.tools.ListDirTool
import cat.narezany.margycore.tools.ShellTool
import cat.narezany.margycore.core.CheckpointStore
import cat.narezany.margycore.tools.ReadFileTool
import cat.narezany.margycore.tools.ToolRegistry
import cat.narezany.margycore.tools.WriteFileTool
import java.io.File

class AppContainer(private val context: Context) {

    val db: AppDatabase = AppDatabase.get(context)
    val secrets: Secrets = Secrets(context)
    val prefs: AppPrefs = AppPrefs(context)
    val factory: ProviderFactory = ProviderFactory(secrets)

    val checkpoints: CheckpointStore = CheckpointStore(File(context.filesDir, "checkpoints"))

    val registry: ToolRegistry = ToolRegistry(
        listOf(
            ReadFileTool(),
            ListDirTool(),
            GlobTool(),
            GrepTool(),
            WriteFileTool(),
            EditFileTool(),
            HttpFetchTool(),
            ShellTool(),
        ),
    )

    fun defaultWorkspace(): File {
        val fallback = File(context.getExternalFilesDir(null), "workspace")
        return fallback.apply { mkdirs() }
    }
}

class MargyApp : Application() {
    val container: AppContainer by lazy { AppContainer(this) }
}
