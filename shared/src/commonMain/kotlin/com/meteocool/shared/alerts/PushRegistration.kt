package com.meteocool.shared.alerts

import com.meteocool.shared.api.BackendEnvironment
import io.ktor.client.HttpClient
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Which platform registers: the backend sends FCM to "android" and APNs to "ios". */
enum class PushSource(val wire: String) { ANDROID("android"), IOS("ios") }

/** What a push registration carries besides the position. */
data class PushRegistrationSettings(
    val token: String,
    val source: PushSource,
    val aheadMinutes: Int,
    val intensityDbz: Int,
    val lang: String,
    /** "always", "whenInUse" or "denied". */
    val locationPermission: String,
    /** Epoch seconds while alerts are muted; the server holds alerts back until then. */
    val pausedUntil: Long? = null,
    val withDbz: Boolean = false,
)

/**
 * The backend's push contract, as the Android and iOS apps use it: `post_location`
 * registers (or moves) a device, `unregister` removes it. Ported from the Android
 * app's `Registration`, so both platforms send the same body.
 */
object PushRegistration {

    /** The backend rejects tokens outside 32..192 characters. */
    fun isValidToken(token: String?): Boolean = token != null && token.length in 32..192

    /** The backend's alert languages; anything else gets English. */
    fun lang(language: String): String {
        val code = language.substringBefore('-').substringBefore('_').lowercase()
        if (code == "no" || code == "nn") return "nb"
        return code.takeIf { it in LANGUAGES } ?: "en"
    }

    private val LANGUAGES = setOf("de", "en", "nl", "lt", "et", "hr", "da", "fi", "sv", "nb", "fr", "it", "pl", "cs", "sk")

    fun payload(lat: Double, lon: Double, accuracy: Double, timestampSeconds: Long, settings: PushRegistrationSettings): JsonObject =
        JsonObject(
            mapOf<String, JsonElement>(
                "lat" to JsonPrimitive(lat),
                "lon" to JsonPrimitive(lon),
                "accuracy" to JsonPrimitive(accuracy),
                "timestamp" to JsonPrimitive(timestampSeconds),
                "token" to JsonPrimitive(settings.token),
                "source" to JsonPrimitive(settings.source.wire),
                "ahead" to JsonPrimitive(AlertThresholds.clampAhead(settings.aheadMinutes)),
                "intensity" to JsonPrimitive(AlertThresholds.clampIntensity(settings.intensityDbz)),
                // The old backend reads `details`, the v4 backend `withDBZ`; each ignores the other.
                "details" to JsonPrimitive(settings.withDbz),
                "withDBZ" to JsonPrimitive(settings.withDbz),
                "lang" to JsonPrimitive(settings.lang),
                "locationPermission" to JsonPrimitive(settings.locationPermission),
                "pausedUntil" to (settings.pausedUntil?.let(::JsonPrimitive) ?: JsonNull),
                "androidDataAlerts" to JsonPrimitive(settings.source == PushSource.ANDROID),
            ),
        )
}

/**
 * The two write endpoints of the push contract. Each returns whether the backend took the request.
 * Always production, whatever [com.meteocool.shared.api.Backend] says: alerts are sent from there.
 */
class PushApi(private val client: HttpClient, private val api: String = BackendEnvironment.PRODUCTION.api) {

    suspend fun register(body: JsonObject): Boolean = post("$api/post_location", body)

    suspend fun unregister(token: String): Boolean =
        post("$api/unregister", JsonObject(mapOf("token" to JsonPrimitive(token))))

    private suspend fun post(url: String, body: JsonObject): Boolean = try {
        client.post(url) {
            contentType(ContentType.Application.Json)
            setBody(body.toString())
        }.status.isSuccess()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }
}
