package com.ymusicfree.data

import android.content.Context
import android.util.Base64
import com.ymusicfree.data.model.Album
import com.ymusicfree.data.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.UUID

/**
 * Отправка жалоб «Сообщить о цензуре» в те же очереди модерации, что и
 * аддоны FckCensor / F_ckCensor (публичные Supabase-проекты):
 *  - очередь FckCensor: `reported_tracks` (track_id, type, replaced);
 *  - своя очередь F_ckCensor: `reports` (плюс title, artists, client_id, comment).
 *
 * Успех — если запрос приняла хотя бы одна очередь (или сервер ответил 409:
 * с этой установки уже сообщали). Повторные жалобы с этого устройства не шлём.
 */
class CensorshipReporter(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("censorship_reports", Context.MODE_PRIVATE)

    /** Результат отправки для баннера. */
    sealed interface ReportResult {
        data object Sent : ReportResult
        data object AlreadyReported : ReportResult
        data class NotAllowed(val reason: String) : ReportResult
    }

    fun isReported(id: String, type: String = "track", wrong: Boolean = false): Boolean {
        val key = reportKeyName(id, type, wrong)
        return prefs.getStringSet(KEY_REPORTED, emptySet())?.contains(key) == true
    }

    /** Есть ли у трека/альбома числовой id, который принимают очереди модерации. */
    fun canReport(track: Track): Boolean = track.id.toLongOrNull() != null

    suspend fun reportTrack(
        track: Track,
        replaced: Boolean = false,
        wrong: Boolean = false,
        comment: String? = null,
    ): ReportResult = withContext(Dispatchers.IO) {
        val id = track.id.toLongOrNull()
            ?: return@withContext ReportResult.NotAllowed("У этого трека нет числового id Яндекс Музыки")
        val key = reportKeyName(track.id, "track", wrong)
        if (isReported(track.id, "track", wrong)) return@withContext ReportResult.AlreadyReported
        val ok = send(
            id = id,
            type = "track",
            replaced = replaced,
            wrong = wrong,
            title = track.sourceTitle ?: track.title,
            artists = track.sourceArtistNames ?: track.artistNames,
            comment = comment,
        )
        if (ok) rememberReported(key)
        if (ok) ReportResult.Sent else ReportResult.NotAllowed("Не удалось отправить: нет связи с сервером")
    }

    suspend fun reportAlbum(album: Album, comment: String? = null): ReportResult =
        withContext(Dispatchers.IO) {
            if (album.id <= 0L) {
                return@withContext ReportResult.NotAllowed("У этого альбома нет числового id")
            }
            val key = reportKeyName(album.id.toString(), "album", false)
            if (isReported(album.id.toString(), "album")) return@withContext ReportResult.AlreadyReported
            val ok = send(
                id = album.id,
                type = "album",
                replaced = false,
                wrong = false,
                title = album.title,
                artists = album.artistNames,
                comment = comment,
            )
            if (ok) rememberReported(key)
            if (ok) ReportResult.Sent else ReportResult.NotAllowed("Не удалось отправить: нет связи с сервером")
        }

    private fun send(
        id: Long,
        type: String,
        replaced: Boolean,
        wrong: Boolean,
        title: String?,
        artists: String?,
        comment: String?,
    ): Boolean {
        val base = JSONObject()
            .put("track_id", id)
            .put("type", type)
            .put("replaced", replaced)
        val jobs = ArrayList<Boolean>()
        if (!wrong) {
            jobs += post(REPORT_URL, reportKey(), base.toString())
        }
        val own = JSONObject(base.toString())
            .put("client_id", clientId())
        if (!title.isNullOrBlank()) own.put("title", title.take(300))
        if (!artists.isNullOrBlank()) own.put("artists", artists.take(300))
        if (!comment.isNullOrBlank()) own.put("comment", comment.trim().take(500))
        if (wrong) own.put("wrong", true)
        jobs += post("$OWN_REPORT_URL/rest/v1/reports", OWN_REPORT_KEY, own.toString())
        return jobs.any { it }
    }

    private fun post(url: String, key: String, body: String): Boolean = runCatching {
        val request = Request.Builder()
            .url(url)
            .header("apikey", key)
            .header("Authorization", "Bearer $key")
            .header("Prefer", "return=minimal")
            .post(body.toRequestBody(JSON_TYPE))
            .build()
        Http.client.newCall(request).execute().use { response ->
            // 409 — с этой установки о треке уже сообщали: считаем успехом.
            response.isSuccessful || response.code == 409
        }
    }.getOrDefault(false)

    private fun reportKey(): String = runCatching {
        val padded = REPORT_KEY.trim().let { raw ->
            // В аддоне ключ обёрнут мусорными символами по краям и содержит base64-строку.
            raw.substring(5, raw.length - 5)
        }
        Base64.decode(padded, Base64.DEFAULT).toString(Charsets.UTF_8).split('|')[0]
    }.getOrDefault("")

    private fun clientId(): String {
        prefs.getString(KEY_CLIENT_ID, null)?.let { return it }
        val id = UUID.randomUUID().toString()
        prefs.edit().putString(KEY_CLIENT_ID, id).apply()
        return id
    }

    private fun reportKeyName(id: String, type: String, wrong: Boolean): String =
        if (wrong) "${type}-wrong_$id" else "${type}_$id"

    @Synchronized
    private fun rememberReported(key: String) {
        val set = HashSet(prefs.getStringSet(KEY_REPORTED, emptySet()) ?: emptySet())
        set.add(key)
        prefs.edit().putStringSet(KEY_REPORTED, set).apply()
    }

    companion object {
        private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val KEY_REPORTED = "fkc-reported"
        private const val KEY_CLIENT_ID = "fkc-client-id"
        private const val REPORT_URL =
            "https://pzomqvgckpgkshxhpite.supabase.co/rest/v1/reported_tracks"
        private const val REPORT_KEY =
            "nkrikZXlKaGJHY2lPaUpJVXpJMU5pSXNJblI1Y0NJNklrcFhWQ0o5LmV5SnBjM01pT2lKemRYQmhZbUZ6WlNJc0luSmxaaUk2SW5CNmIyMXhkbWRqYTNCbmEzTm9lR2h3YVhSbElpd2ljbTlzWlNJNkltRnViMjRpTENKcFlYUWlPakUzTnpVd05UZ3pOREVzSW1WNGNDSTZNakE1TURZek5ETTBNWDAuZ2dDeE0tdmVyM2dEV1VCV3loU0JmeTNuN3JwZFc4anRseFJRVkNYa2hOZ3x5b3VyIG1vbSBpcyBmYXR0o6O55"
        private const val OWN_REPORT_URL = "https://mrqlfhiqjinueibsxnof.supabase.co"
        private const val OWN_REPORT_KEY = "sb_publishable_6yhyZv93vTD26vz-F4VQSQ_pN12qEMn"
    }
}
