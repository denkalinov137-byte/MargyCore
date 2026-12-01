package cat.narezany.margycore.llm

import cat.narezany.margycore.data.ProviderEntity
import cat.narezany.margycore.data.ProviderKind
import cat.narezany.margycore.data.Secrets
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class ProviderFactory(
    private val secrets: Secrets,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(300, TimeUnit.SECONDS)
        .build(),
) {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun create(entity: ProviderEntity): LlmProvider? {
        val key = secrets.get(entity.keyAlias) ?: return null
        val headers = parseHeaders(entity.headersJson)
        return when (ProviderKind.of(entity.kind)) {
            ProviderKind.OPENAI -> OpenAiProvider(client, entity.baseUrl, key, headers)
            ProviderKind.ANTHROPIC -> AnthropicProvider(client, entity.baseUrl, key, headers)
        }
    }

    private fun parseHeaders(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        val obj = runCatching { json.parseToJsonElement(raw) as JsonObject }.getOrNull() ?: return emptyMap()
        return obj.mapNotNull { (name, value) ->
            value.jsonPrimitive.contentOrNull?.let { name to it }
        }.toMap()
    }
}
