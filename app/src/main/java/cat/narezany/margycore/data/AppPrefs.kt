package cat.narezany.margycore.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.settingsStore: DataStore<Preferences> by preferencesDataStore("settings")

class AppPrefs(private val context: Context) {

    private object Keys {
        val MAIN_PROVIDER = stringPreferencesKey("main_provider")
        val MAIN_MODEL = stringPreferencesKey("main_model")
        val WORKER_PROVIDER = stringPreferencesKey("worker_provider")
        val WORKER_MODEL = stringPreferencesKey("worker_model")
        val REVIEWER_PROVIDER = stringPreferencesKey("reviewer_provider")
        val REVIEWER_MODEL = stringPreferencesKey("reviewer_model")
        val WORKSPACE = stringPreferencesKey("workspace")
        val MAX_ITERATIONS = intPreferencesKey("max_iterations")
        val SWARM = booleanPreferencesKey("swarm_enabled")
        val PERMISSION_RULES = stringPreferencesKey("permission_rules")
        val CUSTOM_COMMANDS = stringPreferencesKey("custom_commands")
        val LAST_SESSION = longPreferencesKey("last_session")
        val LINUX = booleanPreferencesKey("linux_enabled")
        val LINUX_URL = stringPreferencesKey("linux_url")
        val LINUX_SHA = stringPreferencesKey("linux_sha")
        val LINUX_PROOT_URL = stringPreferencesKey("linux_proot_url")
        val MAX_TOKENS = intPreferencesKey("max_tokens")
        val MCP_SERVERS = stringPreferencesKey("mcp_servers")
        val TOKENS_MAIN = longPreferencesKey("tokens_main")
        val TOKENS_WORKER = longPreferencesKey("tokens_worker")
        val TOKENS_REVIEWER = longPreferencesKey("tokens_reviewer")
    }

    data class Role(val providerId: String?, val modelId: String?)

    enum class Slot(val providerKey: Preferences.Key<String>, val modelKey: Preferences.Key<String>) {
        MAIN(Keys.MAIN_PROVIDER, Keys.MAIN_MODEL),
        WORKER(Keys.WORKER_PROVIDER, Keys.WORKER_MODEL),
        REVIEWER(Keys.REVIEWER_PROVIDER, Keys.REVIEWER_MODEL),
    }

    fun role(slot: Slot): Flow<Role> = context.settingsStore.data.map { prefs ->
        Role(prefs[slot.providerKey], prefs[slot.modelKey])
    }

    fun workspace(): Flow<String?> = context.settingsStore.data.map { it[Keys.WORKSPACE] }

    fun maxIterations(): Flow<Int> = context.settingsStore.data.map { it[Keys.MAX_ITERATIONS] ?: 25 }

    /** Рой — дополнительная функция: без него воркера в списке инструментов нет. */
    fun swarmEnabled(): Flow<Boolean> = context.settingsStore.data.map { it[Keys.SWARM] ?: false }

    fun permissionRules(): Flow<String> =
        context.settingsStore.data.map { it[Keys.PERMISSION_RULES].orEmpty() }

    fun customCommands(): Flow<String> =
        context.settingsStore.data.map { it[Keys.CUSTOM_COMMANDS].orEmpty() }

    fun lastSession(): Flow<Long?> = context.settingsStore.data.map { it[Keys.LAST_SESSION] }

    /** Linux — инструмент по желанию: Debian поверх proot, выключен по умолчанию. */
    fun linuxEnabled(): Flow<Boolean> = context.settingsStore.data.map { it[Keys.LINUX] ?: false }

    fun linuxUrl(): Flow<String> = context.settingsStore.data.map { it[Keys.LINUX_URL].orEmpty() }

    fun linuxSha(): Flow<String> = context.settingsStore.data.map { it[Keys.LINUX_SHA].orEmpty() }

    /** Ссылка на .deb с proot (пакет Termux). */
    fun linuxProotUrl(): Flow<String> = context.settingsStore.data.map { it[Keys.LINUX_PROOT_URL].orEmpty() }

    /** Лимит токенов на одну сессию: 0 значит без лимита. */
    fun maxTokens(): Flow<Int> = context.settingsStore.data.map { it[Keys.MAX_TOKENS] ?: 0 }

    /** MCP-серверы: строки вида имя | url | токен. */
    fun mcpServers(): Flow<String> = context.settingsStore.data.map { it[Keys.MCP_SERVERS].orEmpty() }

    suspend fun setRole(slot: Slot, providerId: String, modelId: String) {
        context.settingsStore.edit {
            it[slot.providerKey] = providerId
            it[slot.modelKey] = modelId
        }
    }

    suspend fun setWorkspace(path: String) {
        context.settingsStore.edit { it[Keys.WORKSPACE] = path }
    }

    suspend fun setMaxIterations(value: Int) {
        context.settingsStore.edit { it[Keys.MAX_ITERATIONS] = value.coerceIn(1, 100) }
    }

    suspend fun setSwarmEnabled(value: Boolean) {
        context.settingsStore.edit { it[Keys.SWARM] = value }
    }

    suspend fun setPermissionRules(text: String) {
        context.settingsStore.edit { it[Keys.PERMISSION_RULES] = text }
    }

    suspend fun setCustomCommands(text: String) {
        context.settingsStore.edit { it[Keys.CUSTOM_COMMANDS] = text }
    }

    suspend fun setLastSession(id: Long) {
        context.settingsStore.edit { it[Keys.LAST_SESSION] = id }
    }

    suspend fun setLinuxEnabled(value: Boolean) {
        context.settingsStore.edit { it[Keys.LINUX] = value }
    }

    suspend fun setLinuxUrl(value: String) {
        context.settingsStore.edit { it[Keys.LINUX_URL] = value.trim() }
    }

    suspend fun setLinuxSha(value: String) {
        context.settingsStore.edit { it[Keys.LINUX_SHA] = value.trim().lowercase() }
    }

    suspend fun setLinuxProotUrl(value: String) {
        context.settingsStore.edit { it[Keys.LINUX_PROOT_URL] = value.trim() }
    }

    suspend fun setMaxTokens(value: Int) {
        context.settingsStore.edit { it[Keys.MAX_TOKENS] = value.coerceIn(0, 10_000_000) }
    }

    suspend fun setMcpServers(text: String) {
        context.settingsStore.edit { it[Keys.MCP_SERVERS] = text }
    }

    /** Счёт токенов по ролям: человеку нужен факт, а не ощущение. */
    fun tokens(slot: Slot): Flow<Long> = context.settingsStore.data.map { it[tokensKey(slot)] ?: 0L }

    suspend fun addTokens(slot: Slot, value: Long) {
        if (value <= 0) return
        context.settingsStore.edit { prefs ->
            val key = tokensKey(slot)
            prefs[key] = (prefs[key] ?: 0L) + value
        }
    }

    private fun tokensKey(slot: Slot): Preferences.Key<Long> = when (slot) {
        Slot.MAIN -> Keys.TOKENS_MAIN
        Slot.WORKER -> Keys.TOKENS_WORKER
        Slot.REVIEWER -> Keys.TOKENS_REVIEWER
    }
}