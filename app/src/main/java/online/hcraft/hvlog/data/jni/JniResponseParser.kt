package online.hcraft.hvlog.data.jni

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

class VlogCoreException(val code: String, message: String) : Exception(message)

/** The wire codec has no dependency on the native library. */
object JniResponseParser {
    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    inline fun <reified T> encode(value: T): String = json.encodeToString(value)

    inline fun <reified T> parse(response: String): T =
        json.decodeFromJsonElement(kotlinx.serialization.serializer<T>(), payload(response))

    @PublishedApi
    internal fun payload(response: String): JsonElement {
        val envelope = json.decodeFromString<Envelope>(response)
        if (envelope.ok) {
            return envelope.data ?: throw SerializationException("Successful JNI response is missing data")
        }
        val error = envelope.error ?: throw SerializationException("Failed JNI response is missing error")
        throw VlogCoreException(error.code, error.message)
    }

    @Serializable
    private data class Envelope(
        val ok: Boolean,
        val data: JsonElement? = null,
        val error: WireError? = null,
    )

    @Serializable
    private data class WireError(val code: String, val message: String)
}
