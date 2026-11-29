package com.ymusicfree.data

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException

/**
 * OAuth Device Flow.
 *
 * Пользователь открывает ссылку и вводит короткий код, приложение опрашивает
 * Яндекс, пока код не будет подтверждён. Код живёт 5 минут.
 */
class DeviceAuth(private val client: OkHttpClient = Http.client) {

    data class DeviceCode(
        val deviceCode: String,
        val userCode: String,
        val verificationUrl: String,
        val intervalSeconds: Int,
        val expiresInSeconds: Int,
    )

    /** Запрашивает код. Возвращает null при сетевой ошибке. */
    suspend fun requestCode(): DeviceCode? = withContext(Dispatchers.IO) {
        val body = FormBody.Builder()
            .add("client_id", TokenStore.CLIENT_ID)
            .build()
        val request = Request.Builder()
            .url("https://oauth.yandex.ru/device/code")
            .post(body)
            .header("User-Agent", "YMusicFree/0.1.0 (Android)")
            .build()
        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.d("DeviceAuth", "requestCode HTTP ${response.code}")
                    return@withContext null
                }
                val payload = response.body?.string() ?: return@withContext null
                Log.d("DeviceAuth", "requestCode response body=$payload")
                val json = JSONObject(payload)
                DeviceCode(
                    deviceCode = json.optString("device_code"),
                    userCode = json.optString("user_code"),
                    verificationUrl = json.optString("verification_url"),
                    intervalSeconds = json.optInt("interval", 5).coerceAtLeast(1),
                    expiresInSeconds = json.optInt("expires_in", 300),
                )
            }
        } catch (error: IOException) {
            null
        }
    }

    sealed interface PollResult {
        data class Pending(val waitSeconds: Int) : PollResult
        data class Success(val accessToken: String, val refreshToken: String?, val expiresIn: Long) : PollResult
        data class Failed(val message: String) : PollResult
    }

    suspend fun poll(deviceCode: String): PollResult = withContext(Dispatchers.IO) {
        // Яндекс OAuth Device Flow polling.
        // grant_type=device_code (не authorization_code!), code=device_code из /device/code.
        val body = FormBody.Builder()
            .add("grant_type", "device_code")
            .add("code", deviceCode)
            .add("client_id", TokenStore.CLIENT_ID)
            .add("client_secret", TokenStore.CLIENT_SECRET)
            .build()
        val request = Request.Builder()
            .url("https://oauth.yandex.ru/token")
            .post(body)
            .header("User-Agent", "YMusicFree/0.1.0 (Android)")
            .build()
        try {
            client.newCall(request).execute().use { response ->
                val payload = response.body?.string() ?: ""
                Log.d("DeviceAuth", "poll response code=${response.code} body=$payload")
                val json = runCatching { JSONObject(payload) }.getOrNull() ?: JSONObject()
                when {
                    response.isSuccessful && json.has("access_token") -> PollResult.Success(
                        accessToken = json.getString("access_token"),
                        refreshToken = json.optString("refresh_token").ifBlank { null },
                        expiresIn = json.optLong("expires_in", 31536000L),
                    )

                    json.optString("error") == "authorization_pending" ->
                        PollResult.Pending(waitSeconds = 5)

                    json.optString("error") == "slow_down" ->
                        PollResult.Pending(waitSeconds = 10)

                    // Яндекс возвращает bad_verification_code, пока пользователь
                    // не подтвердил код на ya.ru/device (вместо authorization_pending).
                    // Продолжаем опрашивать: deadline в awaitToken ограничит время ожидания.
                    json.optString("error") == "bad_verification_code" ->
                        PollResult.Pending(waitSeconds = 5)

                    else -> PollResult.Failed(
                        "HTTP ${response.code}: ${json.optString("error_description").ifBlank { json.optString("error") }}",
                    )
                }
            }
        } catch (error: IOException) {
            // Временная сетевая ошибка (DNS, потеря пакетов) — продолжаем опрашивать,
            // deadline в awaitToken ограничит общее время ожидания.
            Log.d("DeviceAuth", "poll network error: ${error.message}")
            PollResult.Pending(waitSeconds = 5)
        }
    }

    /** Опрашивает до подтверждения или истечения кода. */
    suspend fun awaitToken(
        code: DeviceCode,
        onPending: suspend () -> Unit = {},
    ): PollResult {
        val deadline = System.currentTimeMillis() + code.expiresInSeconds * 1000L
        Log.d("DeviceAuth", "awaitToken start deviceCode=${code.deviceCode} userCode=${code.userCode} expiresIn=${code.expiresInSeconds}")
        while (System.currentTimeMillis() < deadline) {
            when (val result = poll(code.deviceCode)) {
                is PollResult.Pending -> {
                    Log.d("DeviceAuth", "poll pending, wait ${result.waitSeconds}s")
                    onPending()
                    delay(result.waitSeconds * 1000L)
                }

                else -> {
                    Log.d("DeviceAuth", "poll result: $result")
                    return result
                }
            }
        }
        Log.d("DeviceAuth", "awaitToken timed out")
        return PollResult.Failed("время ожидания истекло")
    }
}