package com.robesma.app.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import com.robesma.app.AppLanguage
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Thin, explicit HTTPS client for the Robesma backend.
 *
 * Only the endpoints listed here exist; the app cannot ask the backend to
 * execute an arbitrary Roborock method. Every request carries the app
 * language as `Accept-Language`, so backend messages match the UI language;
 * the short fallback messages below do the same for client-side failures.
 */
class ApiClient(
    private val store: SecureStore,
    private val languageProvider: () -> String = {
        if (Locale.getDefault().language == AppLanguage.TURKISH) {
            AppLanguage.TURKISH
        } else {
            AppLanguage.DEFAULT
        }
    },
) {

    private fun localized(en: String, tr: String): String =
        if (AppLanguage.isTurkish(AppLanguage.normalize(languageProvider()))) tr else en

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        // The backend may spend up to ~30 s discovering the robot plus ~25 s
        // reading its state before it answers, so the read timeout has to be
        // larger than the server's own worst case.
        .readTimeout(75, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .callTimeout(90, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()

    private val jsonType = "application/json; charset=utf-8".toMediaType()

    // ---------------------------------------------------------------- pairing/auth

    suspend fun pair(serverUrl: String, pairingCode: String, deviceName: String): String {
        val body = JSONObject()
            .put("pairing_code", pairingCode)
            .put("device_name", deviceName)
        val response = execute(
            baseUrl = normalizeBaseUrl(serverUrl),
            method = Method.POST,
            path = "/api/v1/pair",
            body = body,
            token = null,
        )
        return response.optString("token").ifBlank {
            throw ApiException("PAIRING_FAILED", localized(en = "The server did not return a pairing token.", tr = "Sunucu eşleştirme jetonu vermedi."), 0)
        }
    }

    suspend fun requestCode(email: String): String {
        val response = authenticated(
            Method.POST,
            "/api/v1/auth/request-code",
            JSONObject().put("email", email),
        )
        return response.optString("message", localized(en = "Verification code sent.", tr = "Doğrulama kodu gönderildi."))
    }

    suspend fun verifyCode(email: String, code: String): String {
        val response = authenticated(
            Method.POST,
            "/api/v1/auth/verify-code",
            JSONObject().put("email", email).put("code", code),
        )
        return response.optString("message", localized(en = "Signed in.", tr = "Giriş başarılı."))
    }

    suspend fun session(): SessionInfo {
        val response = authenticated(Method.GET, "/api/v1/session")
        val device = response.optJSONObject("device")
        return SessionInfo(
            loggedIn = response.optBoolean("roborock_logged_in", false),
            account = response.optStringOrNull("account"),
            deviceName = device?.optStringOrNull("name"),
            message = response.optStringOrNull("message"),
        )
    }

    // ---------------------------------------------------------------- telemetry

    suspend fun status(): RobotStatus {
        val json = authenticated(Method.GET, "/api/v1/status")
        return RobotStatus(
            stateText = json.optString("state_text", localized(en = "Status unknown", tr = "Durum bilinmiyor")),
            battery = json.optBattery(),
            cleaning = json.optBoolean("cleaning", false),
            paused = json.optBoolean("paused", false),
            docked = json.optBoolean("docked", false),
            online = json.optBoolean("online", true),
            errorText = json.optStringOrNull("error_text"),
        )
    }

    suspend fun rooms(mapFlag: Int? = null): RoomsPage {
        val path = if (mapFlag != null) "/api/v1/rooms?map_flag=$mapFlag" else "/api/v1/rooms"
        val json = authenticated(Method.GET, path)
        val array = json.optJSONArray("rooms")
        val rooms = ArrayList<Room>()
        if (array != null) {
            for (index in 0 until array.length()) {
                val item = array.getJSONObject(index)
                rooms.add(
                    Room(
                        segmentId = item.getInt("segment_id"),
                        name = item.getString("name"),
                        custom = item.optBoolean("custom", false),
                    ),
                )
            }
        }
        val maps = ArrayList<MapSummary>()
        json.optJSONArray("maps")?.let { mapsArray ->
            for (index in 0 until mapsArray.length()) {
                val item = mapsArray.getJSONObject(index)
                maps.add(
                    MapSummary(
                        mapFlag = item.optInt("map_flag"),
                        roomCount = item.optInt("room_count"),
                        current = item.optBoolean("current", false),
                    ),
                )
            }
        }
        val chosen = if (json.has("map_flag") && !json.isNull("map_flag")) {
            json.optInt("map_flag")
        } else {
            null
        }
        return RoomsPage(rooms = rooms, maps = maps, mapFlag = chosen)
    }

    suspend fun renameRoom(segmentId: Int, name: String) {
        authenticated(
            Method.PUT,
            "/api/v1/rooms/$segmentId",
            JSONObject().put("name", name),
        )
    }

    // ---------------------------------------------------------------- commands

    suspend fun cleanRooms(segmentIds: List<Int>): CommandResult {
        val body = JSONObject().put("segment_ids", org.json.JSONArray(segmentIds))
        return parseCommand(
            authenticated(Method.POST, "/api/v1/commands/clean-rooms", body),
        )
    }

    suspend fun cleanAll(): CommandResult = command("/api/v1/commands/clean-all")

    suspend fun dock(): CommandResult = command("/api/v1/commands/dock")

    suspend fun pause(): CommandResult = command("/api/v1/commands/pause")

    suspend fun resume(): CommandResult = command("/api/v1/commands/resume")

    suspend fun stop(): CommandResult = command("/api/v1/commands/stop")

    suspend fun remap(): CommandResult = command("/api/v1/commands/remap")

    private suspend fun command(path: String): CommandResult =
        parseCommand(authenticated(Method.POST, path, JSONObject()))

    // ---------------------------------------------------------------- plumbing

    private suspend fun authenticated(
        method: Method,
        path: String,
        body: JSONObject? = null,
    ): JSONObject {
        val baseUrl = store.baseUrl?.trim()?.trimEnd('/')
            ?: throw ApiException(ApiException.NOT_CONFIGURED, localized(en = "Server address is not set.", tr = "Sunucu adresi ayarlanmamış."), 0)
        val token = store.token
            ?: throw ApiException("AUTH_REQUIRED", localized(en = "This phone is not paired with the server.", tr = "Telefon sunucuya eşleştirilmemiş."), 401)
        return execute(baseUrl, method, path, body, token)
    }

    private suspend fun execute(
        baseUrl: String,
        method: Method,
        path: String,
        body: JSONObject? = null,
        token: String? = null,
    ): JSONObject = withContext(Dispatchers.IO) {
        val requestBuilder = Request.Builder()
            .url(baseUrl + path)
            .header("Accept", "application/json")
            .header("Accept-Language", AppLanguage.normalize(languageProvider()))
        if (token != null) {
            requestBuilder.header("Authorization", "Bearer $token")
        }
        when (method) {
            Method.GET -> requestBuilder.get()
            Method.POST -> requestBuilder.post((body ?: JSONObject()).toString().toRequestBody(jsonType))
            Method.PUT -> requestBuilder.put((body ?: JSONObject()).toString().toRequestBody(jsonType))
        }

        try {
            client.newCall(requestBuilder.build()).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                val json = parseJson(raw)
                if (!response.isSuccessful) {
                    val code = json?.optString("error").orEmpty().ifBlank { "HTTP_${response.code}" }
                    val message = json?.optString("message").orEmpty().ifBlank {
                        defaultMessage(response.code)
                    }
                    throw ApiException(code, message, response.code)
                }
                json ?: throw ApiException("INVALID_RESPONSE", localized(en = "The server sent an invalid response.", tr = "Sunucudan geçersiz yanıt geldi."), response.code)
            }
        } catch (error: ApiException) {
            throw error
        } catch (error: SocketTimeoutException) {
            // The server answered too late (robot unreachable, cloud slow) or did
            // not answer at all. This is not the same as "server not reachable".
            throw ApiException(
                ApiException.TIMEOUT,
                localized(en = "The server did not reply in time. The robot may be offline or the connection slow; please try again.", tr = "Sunucu zamanında yanıt vermedi. Robot çevrimdışı veya bağlantı yavaş olabilir; tekrar deneyin."),
                0,
            )
        } catch (error: IOException) {
            throw ApiException(ApiException.NETWORK, localized(en = "Cannot reach the server. Check your internet connection.", tr = "Sunucuya ulaşılamıyor. İnternet bağlantınızı kontrol edin."), 0)
        } catch (error: JSONException) {
            throw ApiException("INVALID_RESPONSE", localized(en = "The server sent an invalid response.", tr = "Sunucudan geçersiz yanıt geldi."), 0)
        }
    }

    private fun parseJson(raw: String): JSONObject? {
        if (raw.isBlank()) return null
        return try {
            JSONObject(raw)
        } catch (error: JSONException) {
            null
        }
    }

    private fun parseCommand(json: JSONObject): CommandResult = CommandResult(
        accepted = json.optBoolean("accepted", false),
        verified = json.optBoolean("verified", false),
        stateText = json.optString("state_text", ""),
        battery = json.optBattery(),
        message = json.optString("message", ""),
    )

    private fun JSONObject.optBattery(): Int? {
        if (!has("battery") || isNull("battery")) return null
        val value = optInt("battery", -1)
        return if (value in 0..100) value else null
    }

    private fun JSONObject.optStringOrNull(key: String): String? {
        if (!has(key) || isNull(key)) return null
        return optString(key).ifBlank { null }
    }

    private fun normalizeBaseUrl(input: String): String {
        val trimmed = input.trim().trimEnd('/')
        if (trimmed.isBlank()) {
            throw ApiException(ApiException.NOT_CONFIGURED, localized(en = "Server address cannot be empty.", tr = "Sunucu adresi boş olamaz."), 0)
        }
        return if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "https://$trimmed"
        }
    }

    private fun defaultMessage(status: Int): String = when (status) {
        401 -> localized(en = "Session invalid. Please sign in again.", tr = "Oturum geçersiz. Lütfen yeniden giriş yapın.")
        403 -> localized(en = "You do not have permission for this action.", tr = "Bu işlem için izin yok.")
        404 -> localized(en = "The requested item was not found.", tr = "İstenen kaynak bulunamadı.")
        409 -> localized(en = "The robot is not accepting this command right now.", tr = "Robot şu anda bu komutu kabul etmiyor.")
        422 -> localized(en = "The information sent is invalid.", tr = "Gönderilen bilgiler geçersiz.")
        429 -> localized(en = "Too many requests. Please wait a moment.", tr = "Çok fazla istek. Lütfen biraz bekleyin.")
        503 -> localized(en = "The robot or server is not available right now.", tr = "Robot veya sunucu şu anda erişilebilir değil.")
        504 -> localized(en = "The operation timed out.", tr = "İşlem zaman aşımına uğradı.")
        else -> localized(en = "Server error ($status).", tr = "Sunucu hatası ($status).")
    }

    private enum class Method { GET, POST, PUT }
}
