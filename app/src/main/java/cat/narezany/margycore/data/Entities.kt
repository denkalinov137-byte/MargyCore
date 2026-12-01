package cat.narezany.margycore.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "sessions")
data class SessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val workspacePath: String,
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(
    tableName = "messages",
    indices = [Index("sessionId"), Index("turnId")],
)
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val role: String,
    val content: String,
    val toolCallsJson: String? = null,
    val toolCallId: String? = null,
    val providerId: String? = null,
    val modelId: String? = null,
    val tokensIn: Int = 0,
    val tokensOut: Int = 0,
    val createdAt: Long,
    /**
     * Сообщения одного хода помечены одним номером: так работает откат к ходу
     * — убираем и сообщения, и снимок файлов целиком.
     */
    val turnId: Long? = null,
)

@Entity(tableName = "providers")
data class ProviderEntity(
    @PrimaryKey val id: String,
    val name: String,
    val kind: String,
    val baseUrl: String,
    val keyAlias: String,
    val headersJson: String? = null,
    val enabled: Boolean = true,
)

@Entity(tableName = "models", indices = [Index("providerId")])
data class ModelEntity(
    @PrimaryKey val id: String,
    val providerId: String,
    val modelId: String,
    val contextLimit: Int = 128_000,
    val outputLimit: Int = 8_192,
    val supportsTools: Boolean = true,
)

enum class Role(val wire: String) {
    SYSTEM("system"),
    USER("user"),
    ASSISTANT("assistant"),
    TOOL("tool"),
}

enum class ProviderKind(val wire: String) {
    OPENAI("openai"),
    ANTHROPIC("anthropic");

    companion object {
        fun of(wire: String): ProviderKind =
            entries.firstOrNull { it.wire == wire } ?: OPENAI
    }
}
