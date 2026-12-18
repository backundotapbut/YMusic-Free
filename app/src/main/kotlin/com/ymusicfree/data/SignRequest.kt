package com.ymusicfree.data

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import android.util.Base64

/**
 * Подпись для запроса текстов песен.
 *
 * Яндекс требует HMAC-SHA256 от строки "{track_id}{timestamp}" с фиксированным
 * ключом клиента, закодированный в base64. Алгоритм взят из библиотеки
 * yandex_music (`utils/sign_request.py`) и проверен на живых запросах.
 */
object SignRequest {
    private const val SIGN_KEY = "p93jhgh689SBReK6ghtw62"

    data class Sign(val timestamp: Long, val value: String)

    fun forTrack(trackId: String, timestamp: Long = System.currentTimeMillis() / 1000): Sign {
        val message = "$trackId$timestamp"
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(SIGN_KEY.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val digest = mac.doFinal(message.toByteArray(Charsets.UTF_8))
        return Sign(timestamp, Base64.encodeToString(digest, Base64.NO_WRAP))
    }
}