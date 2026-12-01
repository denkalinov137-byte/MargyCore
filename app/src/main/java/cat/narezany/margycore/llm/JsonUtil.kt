package cat.narezany.margycore.llm

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * Провайдеры присылают null там, где ждёшь объект, и число строкой.
 * Эти аксессоры не бросают исключений — стрим не должен падать из-за формата.
 */
internal fun JsonElement?.asObj(): JsonObject? = this as? JsonObject
internal fun JsonElement?.asArr(): JsonArray? = this as? JsonArray
internal fun JsonElement?.asStr(): String? = (this as? JsonPrimitive)?.contentOrNull
internal fun JsonElement?.asInt(): Int? = (this as? JsonPrimitive)?.intOrNull
