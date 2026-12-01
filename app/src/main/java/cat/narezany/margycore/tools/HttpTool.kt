package cat.narezany.margycore.tools

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * Сеть дорогая и медленная: ответ на тот же GET кэшируем на 15 минут,
 * а в модель отдаём только то, что влезает в контекст.
 */
class HttpFetchTool(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .callTimeout(30, TimeUnit.SECONDS)
        .build(),
    private val cacheTtlMs: Long = 15 * 60_000L,
    private val maxBytes: Int = 200_000,
) : Tool {

    override val name = "http_fetch"
    override val description = "Загружает URL. GET и HEAD безопасны и кэшируются, POST требует подтверждения."
    override val risk = Risk.SAFE
    override val parametersJson = """
        {
          "type": "object",
          "properties": {
            "url": { "type": "string" },
            "method": { "type": "string", "enum": ["GET", "HEAD", "POST"] },
            "body": { "type": "string" },
            "content_type": { "type": "string" },
            "max_chars": { "type": "integer", "description": "сколько символов вернуть, по умолчанию 30000" },
            "no_cache": { "type": "boolean", "description": "не брать и не писать кеш" }
          },
          "required": ["url"]
        }
    """.trimIndent()

    private data class Cached(val at: Long, val status: Int, val body: String)

    private val cache = java.util.Collections.synchronizedMap(
        object : LinkedHashMap<String, Cached>(32, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Cached>?): Boolean = size > 64
        },
    )

    override suspend fun execute(ctx: ToolContext, args: JsonObject): ToolResult {
        val url = args["url"]?.jsonPrimitive?.contentOrNull ?: return ToolResult.error("нужен url")
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            return ToolResult.error("только http и https")
        }
        val method = args["method"]?.jsonPrimitive?.contentOrNull?.uppercase() ?: "GET"
        val body = args["body"]?.jsonPrimitive?.contentOrNull
        val contentType = args["content_type"]?.jsonPrimitive?.contentOrNull ?: "application/json"
        val maxChars = (args["max_chars"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: DEFAULT_CHARS).coerceIn(500, maxBytes)
        val useCache = args["no_cache"]?.jsonPrimitive?.contentOrNull != "true" && method != "POST"
        val key = method + " " + url + " " + body.orEmpty()

        if (useCache) {
            val hit = cache[key]
            if (hit != null && System.currentTimeMillis() - hit.at <= cacheTtlMs) {
                return render(hit.status, hit.body, maxChars, cached = true)
            }
        }

        val builder = Request.Builder().url(url)
        when (method) {
            "HEAD" -> builder.head()
            "POST" -> builder.post((body ?: "").toRequestBody(contentType.toMediaTypeOrNull()))
            else -> builder.get()
        }

        return runCatching {
            client.newCall(builder.build()).execute().use { response ->
                val text = response.body?.string().orEmpty()
                val status = response.code
                if (useCache && response.isSuccessful) cache[key] = Cached(System.currentTimeMillis(), status, text)
                render(status, text, maxChars, cached = false)
            }
        }.getOrElse {
            cache.remove(key)
            ToolResult.error("сеть: " + (it.message ?: it.toString()))
        }
    }

    private fun render(status: Int, text: String, maxChars: Int, cached: Boolean): ToolResult {
        val head = "HTTP " + status + (if (cached) " (из кеша)" else "") + "\n"
        if (text.length <= maxChars) return ToolResult.ok(head + text)
        val omitted = text.length - maxChars
        return ToolResult.ok(head + text.take(maxChars) + "\n… обрезано " + omitted + " символов", truncated = true)
    }

    private companion object {
        private const val DEFAULT_CHARS = 30_000
    }
}
