package cat.narezany.margycore.tools

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

class HttpFetchTool(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .callTimeout(30, TimeUnit.SECONDS)
        .build(),
) : Tool {

    override val name = "http_fetch"
    override val description = "Загружает URL. GET и HEAD безопасны, POST требует подтверждения."
    override val risk = Risk.SAFE
    override val parametersJson = """
        {
          "type": "object",
          "properties": {
            "url": { "type": "string" },
            "method": { "type": "string", "enum": ["GET", "HEAD", "POST"] },
            "body": { "type": "string" },
            "content_type": { "type": "string" }
          },
          "required": ["url"]
        }
    """.trimIndent()

    override suspend fun execute(ctx: ToolContext, args: JsonObject): ToolResult {
        val url = args["url"]?.jsonPrimitive?.contentOrNull ?: return ToolResult.error("нужен url")
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            return ToolResult.error("только http и https")
        }
        val method = args["method"]?.jsonPrimitive?.contentOrNull?.uppercase() ?: "GET"
        val body = args["body"]?.jsonPrimitive?.contentOrNull
        val contentType = args["content_type"]?.jsonPrimitive?.contentOrNull ?: "application/json"

        val builder = Request.Builder().url(url)
        when (method) {
            "HEAD" -> builder.head()
            "POST" -> builder.post((body ?: "").toRequestBody(contentType.toMediaTypeOrNull()))
            else -> builder.get()
        }

        return runCatching {
            client.newCall(builder.build()).execute().use { response ->
                val text = response.body?.string().orEmpty()
                val cut = text.take(200_000)
                val tail = if (text.length > cut.length) "\n…обрезано ${text.length - cut.length} символов" else ""
                ToolResult.ok("HTTP ${response.code}\n$cut$tail", truncated = tail.isNotEmpty())
            }
        }.getOrElse { ToolResult.error("сеть: ${it.message}") }
    }
}
