package com.khaviar.call

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.security.KeyStore
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

// ---------------------------------------------------------------- cloud identity

/** Stable per-installation identifiers. UUIDs are identifiers, never credentials. */
object CloudDeviceIdentity {
    private const val PREFS = "khaviar-cloud"
    private const val KEY_DEVICE_UUID = "device_uuid"

    fun deviceUuid(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.getString(KEY_DEVICE_UUID, null)?.let { if (it.isNotBlank()) return it }
        val generated = UUID.randomUUID().toString()
        prefs.edit().putString(KEY_DEVICE_UUID, generated).apply()
        return generated
    }

    fun deviceName(): String {
        val maker = Build.MANUFACTURER.orEmpty().trim().replaceFirstChar { it.uppercase() }
        val model = Build.MODEL.orEmpty().trim()
        val name = listOf(maker, model).filter { it.isNotBlank() }.distinct().joinToString(" ")
        return name.ifBlank { "Android device" }.take(80)
    }

    /** Fresh UUIDv4 for every call session created through the new backend/WebRTC stack. */
    fun newCallSessionUuid(): String = UUID.randomUUID().toString()
}

/** Encrypts the API bearer token at rest with Android Keystore (AES/GCM). */
class CloudTokenStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("khaviar-cloud", Context.MODE_PRIVATE)

    fun saveToken(token: String) {
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val encrypted = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
            val packed = Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" +
                Base64.encodeToString(encrypted, Base64.NO_WRAP)
            prefs.edit().putString(KEY_TOKEN, packed).apply()
        } catch (_: Throwable) {
            prefs.edit().remove(KEY_TOKEN).apply()
        }
    }

    fun loadToken(): String? {
        val packed = prefs.getString(KEY_TOKEN, null) ?: return null
        return try {
            val parts = packed.split(":", limit = 2)
            if (parts.size != 2) return null
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val data = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(data), Charsets.UTF_8)
        } catch (_: Throwable) {
            prefs.edit().remove(KEY_TOKEN).apply()
            null
        }
    }

    fun clear() {
        prefs.edit().remove(KEY_TOKEN).apply()
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    companion object {
        private const val KEY_TOKEN = "api_token"
        private const val KEY_ALIAS = "khaviar_cloud_token_key"
    }
}

// ------------------------------------------------------------------ API models

data class CloudUser(
    val uuid: String,
    val username: String,
    val displayName: String,
    val online: Boolean,
    val lastSeenAt: String?,
    val email: String? = null
)

data class CloudDevice(
    val uuid: String,
    val name: String,
    val platform: String,
    val isCurrent: Boolean,
    val online: Boolean,
    val lastSeenAt: String?,
    val revokedAt: String?
)

data class CloudContact(val alias: String?, val user: CloudUser)
data class CloudBlock(val user: CloudUser, val blockedAt: String?)

data class CloudSession(
    val user: CloudUser,
    val device: CloudDevice,
    val token: String,
    val recoveryCodes: List<String> = emptyList()
)

class CloudApiException(message: String, val statusCode: Int = 0) : Exception(message)

// ---------------------------------------------------------------- API client

/**
 * Thin HTTPS client for the Khaviar Call Laravel backend (Phase 2: identity, devices,
 * search, contacts, blocks, presence). Base URL comes from BuildConfig (no secrets in code).
 */
class CloudApiClient(
    baseUrl: String = BuildConfig.API_BASE_URL
) {
    private val root = baseUrl.trimEnd('/')
    private val mediaJson = "application/json; charset=utf-8".toMediaType()
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .build()

    private fun request(
        method: String,
        path: String,
        body: JSONObject? = null,
        token: String? = null
    ): Request {
        val builder = Request.Builder().url(root + path)
        if (token != null) builder.header("Authorization", "Bearer $token")
        val payload = body?.toString()?.toRequestBody(mediaJson)
        if (payload != null) {
            builder.method(method, payload)
        } else {
            builder.method(method, if (method == "POST" || method == "PATCH" || method == "PUT") {
                "{}".toRequestBody(mediaJson)
            } else {
                null
            })
        }
        return builder.build()
    }

    private fun execute(request: Request): JSONObject {
        http.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            val json = try {
                if (text.isBlank()) JSONObject() else JSONObject(text)
            } catch (_: Throwable) {
                JSONObject()
            }
            if (!response.isSuccessful) {
                throw CloudApiException(extractError(json, response.code), response.code)
            }
            return json
        }
    }

    private fun extractError(json: JSONObject, code: Int): String {
        val message = json.optString("message")
        val errors = json.optJSONObject("errors")
        if (errors != null && errors.keys().hasNext()) {
            val firstKey = errors.keys().next()
            val arr = errors.optJSONArray(firstKey)
            val detail = arr?.optString(0).orEmpty()
            if (detail.isNotBlank()) return detail
        }
        if (message.isNotBlank()) return message
        return "HTTP $code"
    }

    private fun deviceJson(deviceUuid: String, deviceName: String): JSONObject =
        JSONObject()
            .put("device_uuid", deviceUuid)
            .put("name", deviceName)
            .put("platform", "android")

    private fun parseUser(obj: JSONObject): CloudUser {
        val presence = obj.optJSONObject("presence")
        return CloudUser(
            uuid = obj.optString("uuid"),
            username = obj.optString("username"),
            displayName = obj.optString("display_name"),
            online = presence?.optString("status") == "online",
            lastSeenAt = presence?.optString("last_seen_at")?.takeIf { it.isNotBlank() && it != "null" },
            email = obj.optString("email").takeIf { it.isNotBlank() && it != "null" }
        )
    }

    private fun parseDevice(obj: JSONObject): CloudDevice {
        val presence = obj.optJSONObject("presence")
        return CloudDevice(
            uuid = obj.optString("uuid"),
            name = obj.optString("name"),
            platform = obj.optString("platform"),
            isCurrent = obj.optBoolean("is_current", false),
            online = presence?.optString("status") == "online",
            lastSeenAt = obj.optString("last_seen_at").takeIf { it.isNotBlank() && it != "null" },
            revokedAt = obj.optString("revoked_at").takeIf { it.isNotBlank() && it != "null" }
        )
    }

    private fun parseSession(json: JSONObject): CloudSession {
        val codes = ArrayList<String>()
        val arr = json.optJSONArray("recovery_codes")
        if (arr != null) {
            for (i in 0 until arr.length()) codes.add(arr.optString(i))
        }
        return CloudSession(
            user = parseUser(json.getJSONObject("user")),
            device = parseDevice(json.getJSONObject("device")),
            token = json.optString("token"),
            recoveryCodes = codes
        )
    }

    suspend fun register(
        username: String,
        displayName: String,
        password: String,
        deviceUuid: String,
        deviceName: String
    ): CloudSession = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("username", username)
            .put("display_name", displayName)
            .put("password", password)
            .put("password_confirmation", password)
            .put("device", deviceJson(deviceUuid, deviceName))
        parseSession(execute(request("POST", "/auth/register", body)))
    }

    suspend fun login(
        identifier: String,
        password: String,
        deviceUuid: String,
        deviceName: String
    ): CloudSession = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("identifier", identifier)
            .put("password", password)
            .put("device", deviceJson(deviceUuid, deviceName))
        parseSession(execute(request("POST", "/auth/login", body)))
    }

    suspend fun recover(
        username: String,
        recoveryCode: String,
        newPassword: String,
        deviceUuid: String,
        deviceName: String
    ): CloudSession = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("username", username)
            .put("recovery_code", recoveryCode)
            .put("password", newPassword)
            .put("password_confirmation", newPassword)
            .put("device", deviceJson(deviceUuid, deviceName))
        parseSession(execute(request("POST", "/auth/recover", body)))
    }

    suspend fun me(token: String): Pair<CloudUser, List<CloudDevice>> = withContext(Dispatchers.IO) {
        val json = execute(request("GET", "/me", token = token))
        val devices = ArrayList<CloudDevice>()
        val arr = json.optJSONArray("devices")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { devices.add(parseDevice(it)) }
            }
        }
        parseUser(json.getJSONObject("user")) to devices
    }

    suspend fun logout(token: String) {
        withContext(Dispatchers.IO) {
            execute(request("POST", "/auth/logout", token = token))
        }
    }

    suspend fun search(token: String, query: String): List<CloudUser> = withContext(Dispatchers.IO) {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val json = execute(request("GET", "/users/search?q=$encoded", token = token))
        val out = ArrayList<CloudUser>()
        val arr = json.optJSONArray("data")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { out.add(parseUser(it)) }
            }
        }
        out
    }

    suspend fun devices(token: String): List<CloudDevice> = withContext(Dispatchers.IO) {
        val json = execute(request("GET", "/devices", token = token))
        val out = ArrayList<CloudDevice>()
        val arr = json.optJSONArray("data")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { out.add(parseDevice(it)) }
            }
        }
        out
    }

    suspend fun renameDevice(token: String, deviceUuid: String, name: String): CloudDevice =
        withContext(Dispatchers.IO) {
            val json = execute(
                request("PATCH", "/devices/$deviceUuid", JSONObject().put("name", name), token)
            )
            parseDevice(json.getJSONObject("device"))
        }

    suspend fun revokeDevice(token: String, deviceUuid: String) {
        withContext(Dispatchers.IO) {
            execute(request("DELETE", "/devices/$deviceUuid", token = token))
        }
    }

    suspend fun contacts(token: String): List<CloudContact> = withContext(Dispatchers.IO) {
        val json = execute(request("GET", "/contacts", token = token))
        val out = ArrayList<CloudContact>()
        val arr = json.optJSONArray("data")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val u = o.optJSONObject("user")?.let { parseUser(it) } ?: continue
                out.add(CloudContact(o.optString("alias").takeIf { it.isNotBlank() && it != "null" }, u))
            }
        }
        out
    }

    suspend fun addContact(token: String, userUuid: String, alias: String? = null): CloudContact =
        withContext(Dispatchers.IO) {
            val body = JSONObject().put("user_uuid", userUuid)
            if (!alias.isNullOrBlank()) body.put("alias", alias)
            val json = execute(request("POST", "/contacts", body, token))
            val c = json.getJSONObject("contact")
            CloudContact(c.optString("alias").takeIf { it.isNotBlank() && it != "null" },
                parseUser(c.getJSONObject("user")))
        }

    suspend fun removeContact(token: String, userUuid: String) {
        withContext(Dispatchers.IO) {
            execute(request("DELETE", "/contacts/$userUuid", token = token))
        }
    }

    suspend fun blocks(token: String): List<CloudBlock> = withContext(Dispatchers.IO) {
        val json = execute(request("GET", "/blocks", token = token))
        val out = ArrayList<CloudBlock>()
        val arr = json.optJSONArray("data")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val u = o.optJSONObject("user")?.let { parseUser(it) } ?: continue
                out.add(CloudBlock(u, o.optString("blocked_at").takeIf { it.isNotBlank() && it != "null" }))
            }
        }
        out
    }

    suspend fun block(token: String, userUuid: String) {
        withContext(Dispatchers.IO) {
            execute(request("POST", "/blocks", JSONObject().put("user_uuid", userUuid), token))
        }
    }

    suspend fun unblock(token: String, userUuid: String) {
        withContext(Dispatchers.IO) {
            execute(request("DELETE", "/blocks/$userUuid", token = token))
        }
    }

    suspend fun heartbeat(token: String, deviceUuid: String) {
        withContext(Dispatchers.IO) {
            execute(request("POST", "/presence/heartbeat", JSONObject().put("device_uuid", deviceUuid), token))
        }
    }
}
