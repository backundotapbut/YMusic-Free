package com.ymusicfree.data

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import android.util.Base64

/**
 * Подпись для запроса текстов песен.
 *
 * Яндекс требует HMAC-SHA256 от строки "{track_id}{timestamp}" с ключом
 * клиента, закодированный в base64. Актуальные ключи (2026, клиент 5.133+)
 * зависят от платформы десктоп-клиента и взяты из PulseSync-mod
 * (`webModules/pulsesyncRuntime/src/features/resourceReads.ts`):
 * win32 / darwin / linux. Старый единый ключ `p93jhgh689SBReK6ghtw62`
 * сервер больше не принимает (HTTP 400), поэтому пробуем все актуальные.
 */
object SignRequest {
    /** Ключи платформ: win32 (основной), darwin, linux. */
    val KEYS = listOf(
        "kzqU4XhfCaY6B6JTHODeq5",
        "uz0zSpaYCLmgk6C7YLdo5F",
        "uVNvVMAvdrvjtwN0VlhEt2",
    )

    data class Sign(val timestamp: Long, val value: String)

    fun forTrack(
        trackId: String,
        timestamp: Long = System.currentTimeMillis() / 1000,
        key: String = KEYS[0],
    ): Sign {
        val message = "$trackId$timestamp"
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val digest = mac.doFinal(message.toByteArray(Charsets.UTF_8))
        return Sign(timestamp, Base64.encodeToString(digest, Base64.NO_WRAP))
    }
}
