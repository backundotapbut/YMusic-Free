package com.ymusicfree.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.time.Duration
import java.time.Instant

/**
 * Хранение и продление OAuth-токена.
 *
 * Токен живёт 365 дней (`expires_in = 31536000`), refresh_token ротируется при
 * каждом обновлении — поэтому новый набор всегда сохраняется целиком.
 * Пароль не используется и не хранится: обновление делает refresh_token.
 */
class TokenStore(context: Context) {
    private val prefs: SharedPreferences by lazy {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "ymusic_secure",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    var accessToken: String?
        get() = prefs.getString(KEY_ACCESS, null)
        set(value) = prefs.edit().putString(KEY_ACCESS, value).apply()

    var refreshToken: String?
        get() = prefs.getString(KEY_REFRESH, null)
        set(value) = prefs.edit().putString(KEY_REFRESH, value).apply()

    var obtainedAt: Long
        get() = prefs.getLong(KEY_OBTAINED, 0L)
        set(value) = prefs.edit().putLong(KEY_OBTAINED, value).apply()

    var expiresIn: Long
        get() = prefs.getLong(KEY_EXPIRES, 0L)
        set(value) = prefs.edit().putLong(KEY_EXPIRES, value).apply()

    val hasToken: Boolean
        get() = !accessToken.isNullOrBlank()

    fun expiresAt(): Instant? {
        if (obtainedAt == 0L || expiresIn == 0L) return null
        return Instant.ofEpochMilli(obtainedAt).plusSeconds(expiresIn)
    }

    fun needsRefresh(marginDays: Long = 7): Boolean {
        val expires = expiresAt() ?: return false
        return Instant.now().isAfter(expires.minus(Duration.ofDays(marginDays)))
    }

    fun save(access: String, refresh: String?, expires: Long) {
        accessToken = access
        if (!refresh.isNullOrBlank()) refreshToken = refresh
        obtainedAt = System.currentTimeMillis()
        expiresIn = expires
    }

    fun clear() {
        prefs.edit().clear().apply()
    }

    /** Возвращает рабочий токен или null, если нужен повторный вход. */
    suspend fun getToken(autoRefresh: Boolean = true): String? = withContext(Dispatchers.IO) {
        val current = accessToken
        val refresh = refreshToken
        if (current != null && (!autoRefresh || !needsRefresh())) return@withContext current
        if (refresh == null) return@withContext current
        if (refreshTokens(refresh)) {
            accessToken
        } else {
            // Продлить не удалось: если старый токен ещё жив, продолжаем на нём.
            current?.takeIf { needsRefresh(marginDays = 0).not() }
        }
    }

    /** Обмен refresh_token на новую пару. Ротирует refresh_token. */
    suspend fun refreshTokens(refresh: String): Boolean = withContext(Dispatchers.IO) {
        val body = FormBody.Builder()
            .add("grant_type", "refresh_token")
            .add("refresh_token", refresh)
            .add("client_id", CLIENT_ID)
            .add("client_secret", CLIENT_SECRET)
            .build()
        val request = Request.Builder()
            .url("https://oauth.yandex.ru/token")
            .post(body)
            .header("User-Agent", "YMusicFree/0.1.0 (Android)")
            .build()
        try {
            Http.client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext false
                val payload = response.body?.string() ?: return@withContext false
                val json = JSONObject(payload)
                val access = json.optString("access_token").ifBlank { return@withContext false }
                val newRefresh = json.optString("refresh_token").ifBlank { refresh }
                val expires = json.optLong("expires_in", 31536000L)
                save(access, newRefresh, expires)
                true
            }
        } catch (error: IOException) {
            false
        }
    }

    companion object {
        private const val KEY_ACCESS = "access_token"
        private const val KEY_REFRESH = "refresh_token"
        private const val KEY_OBTAINED = "obtained_at"
        private const val KEY_EXPIRES = "expires_in"

        // Тот же публичный клиент, что использует python-библиотека yandex_music.
        const val CLIENT_ID = "23cabbbdc6cd418abb4b39c32c41195d"
        const val CLIENT_SECRET = "53bc75238f0c4d08a118e51fe9203300"
    }
}