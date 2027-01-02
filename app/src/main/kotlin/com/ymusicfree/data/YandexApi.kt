package com.ymusicfree.data

import android.util.Base64
import android.util.Log
import com.ymusicfree.data.model.Album
import com.ymusicfree.data.model.Artist
import com.ymusicfree.data.model.ArtistFamiliar
import com.ymusicfree.data.model.ArtistFamiliarInfo
import com.ymusicfree.data.model.ArtistPage
import com.ymusicfree.data.model.ArtistStats
import com.ymusicfree.data.model.ArtistTracksSlice
import com.ymusicfree.data.model.Cover
import com.ymusicfree.data.model.MusicAccountSettings
import com.ymusicfree.data.model.WizardGenre
import com.ymusicfree.data.model.HistoryDay
import com.ymusicfree.data.model.HistorySession
import com.ymusicfree.data.model.HistoryTrackRef
import com.ymusicfree.data.model.InStyleGroup
import com.ymusicfree.data.model.LandingBlockRef
import com.ymusicfree.data.model.LandingCard
import com.ymusicfree.data.model.LandingCardKind
import com.ymusicfree.data.model.LandingCategory
import com.ymusicfree.data.model.LandingSection
import com.ymusicfree.data.model.LandingSectionStyle
import com.ymusicfree.data.model.LandingTab
import com.ymusicfree.data.model.Playlist
import com.ymusicfree.data.model.PlaylistOwner
import com.ymusicfree.data.model.QueueKind
import com.ymusicfree.data.model.QueueSource
import com.ymusicfree.data.model.R128
import com.ymusicfree.data.model.SearchBundle
import com.ymusicfree.data.model.Track
import com.ymusicfree.data.model.FlexibleTrackIdSerializer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

private const val TAG = "YandexApi"

/**
 * HTTP 4xx — ошибка запроса (неверные параметры, недоступное действие),
 * а не потеря сети. Такие ответы не ретраим и не переводим приложение
 * в оффлайн: сервер ответил, значит соединение живо.
 */
private class HttpError(val code: Int, message: String) : IOException(message)

/** Элемент очереди станции: трек + его позиционная метка. */
@Serializable
data class SequenceItem(
    val id: Long = 0,
    val track: Track? = null,
)

@Serializable
data class StationTracksResult(
    @SerialName("batchId") val batchId: String = "",
    val sequence: List<SequenceItem> = emptyList(),
)

/**
 * Ответ /rotor/session/new и /rotor/session/{id}/tracks.
 *
 * В отличие от старых station-методов ответ не обёрнут в `result`, поэтому
 * разбираем его вручную: так один проблемный трек не скрывает всю партию.
 */
data class RotorSessionResult(
    val radioSessionId: String = "",
    val batchId: String = "",
    val tracks: List<Track> = emptyList(),
    val terminated: Boolean = false,
    val unknownSession: Boolean = false,
    /** Какие seeds сервер реально принял (для диагностики волны по плейлисту). */
    val acceptedSeeds: List<String> = emptyList(),
    /** Описание выбранной модели волны, если сервер его вернул. */
    val descriptionSeed: String? = null,
)

/** История/очередь трека в плейлисте. */
@Serializable
data class PlaylistTrackItem(
    @Serializable(with = FlexibleTrackIdSerializer::class)
    val id: String = "",
    val albumId: Long? = null,
    val track: Track? = null,
)

@Serializable
data class PlaylistDetail(
    val kind: Long = 0,
    val uid: Long = 0,
    val playlistUuid: String? = null,
    val title: String = "",
    val description: String? = null,
    val trackCount: Int = 0,
    val revision: Int = 0,
    val cover: Cover? = null,
    val ogImage: String? = null,
    val image: String? = null,
    val owner: PlaylistOwner? = null,
    val tracks: List<PlaylistTrackItem> = emptyList(),
) {
    /** Готовая обложка из любого доступного поля. */
    val coverUri: String?
        get() = cover?.uri?.takeIf { it.isNotBlank() }
            ?: ogImage?.takeIf { it.isNotBlank() }
            ?: image?.takeIf { it.isNotBlank() }
}

@Serializable
data class DownloadInfo(
    val codec: String = "",
    val bitrateInKbps: Int = 0,
    val downloadInfoUrl: String = "",
    val preview: Boolean = false,
)

@Serializable
data class LyricsInfo(
    @SerialName("lyricId") val lyricId: Long = 0,
    @SerialName("downloadUrl") val downloadUrl: String = "",
    @SerialName("externalLyricId") val externalLyricId: String? = null,
    val writers: List<String> = emptyList(),
    /** Правообладатель текста из поля `major` ответа Яндекса (например, MUSIXMATCH). */
    val major: String? = null,
) {
    /** Текст размечен Musixmatch (Яндекс отдаёт его через тот же эндпоинт). */
    val isMusixmatch: Boolean
        get() = major?.contains("musixmatch", ignoreCase = true) == true
}

/** Альбом вместе с треками (для страницы альбома). */
data class AlbumWithTracks(
    val album: Album,
    val tracks: List<Track>,
)

/** История suggest-элемента. */
@Serializable
data class SuggestItem(
    val type: String = "",
    val title: String? = null,
)

@Serializable
data class SuggestResponse(
    val best: JsonObject? = null,
    val suggestions: List<SuggestItem> = emptyList(),
)

/**
 * Клиент публичного API Яндекс.Музыки.
 *
 * Отличия от python-библиотеки yandex_music, которые важно сохранить:
 *  - feedback и настройки станции отправляются JSON-телом (form-data даёт 400/415);
 *  - continuation очереди шлёт только `queue`, без `settings2`;
 *  - get-file-info оборачивает ответ в `result.downloadInfo`.
 */
/** Данные аккаунта из /account/status: uid, логин и отображаемое имя. */
data class AccountInfo(
    val uid: Long,
    val login: String? = null,
    val displayName: String? = null,
) {
    /** Имя для показа: логин, иначе отображаемое имя. */
    val name: String?
        get() = login?.takeIf { it.isNotBlank() } ?: displayName?.takeIf { it.isNotBlank() }
}

class YandexApi(
    private val tokenProvider: () -> String?,
    private val baseUrl: String = "https://api.music.yandex.net",
    /** Вызывается при сетевой ошибке (например, слабом сигнале), чтобы перевести приложение в оффлайн. */
    var onConnectionLost: (() -> Unit)? = null,
    /** Вызывается при любом успешном сетевом запросе, чтобы вернуть приложение в онлайн. */
    var onConnectionAlive: (() -> Unit)? = null,
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        isLenient = true
        explicitNulls = false
    }

    // ── Базовые запросы ────────────────────────────────────────────────

    /** Строит запрос по абсолютному URL (вызывающий код собирает его сам). */
    private fun request(url: String): Request.Builder =
        Request.Builder()
            .url(url)
            .header("Authorization", "OAuth " + (tokenProvider() ?: ""))
            .header("Accept", "application/json")
            .header("x-yandex-music-client", DESKTOP_CLIENT)

    /** Возвращает содержимое поля `result` (Яндекс оборачивает ответы в него). */
    private suspend fun get(
        path: String,
        params: Map<String, String> = emptyMap(),
        trace: String? = null,
    ): JSONObject? =
        withContext(Dispatchers.IO) {
            val url = buildString {
                append(baseUrl).append(path)
                if (params.isNotEmpty()) {
                    append('?')
                    append(params.entries.joinToString("&") { "${it.key}=${it.value.urlEncode()}" })
                }
            }
            val body = try {
                retry("GET $path") {
                    if (trace != null) WaveTrace.log("NET REQ", "GET $url [$trace]")
                    Http.client.newCall(request(url).build()).execute().use { response ->
                        val text = response.body?.string() ?: ""
                        if (trace != null) {
                            WaveTrace.log(
                                "NET RESP",
                                "GET $url -> HTTP ${response.code} [$trace]\n" + describeRotorBody(path, text),
                            )
                        }
                        if (!response.isSuccessful) {
                            val message = "HTTP ${response.code} on GET $path"
                            if (response.code in 400..499) throw HttpError(response.code, message)
                            throw IOException(message)
                        }
                        text
                    }
                }
            } catch (error: HttpError) {
                // Ответ сервера получен — сеть есть, ошибка в самом запросе.
                onConnectionAlive?.invoke()
                if (trace != null) WaveTrace.log("NET ERR", "GET $url [$trace] -> ${error.message}")
                return@withContext null
            } ?: run {
                if (trace != null) WaveTrace.log("NET ERR", "GET $url [$trace] -> connection failed")
                onConnectionLost?.invoke()
                return@withContext null
            }
            // Любой успешный сетевой запрос означает, что соединение живо.
            onConnectionAlive?.invoke()
            val obj = JSONObject(body)
            if (obj.has("result")) {
                val element = obj.get("result")
                if (element is JSONObject) element else JSONObject().put("value", element)
            } else {
                obj
            }
        }

    private suspend fun post(
        path: String,
        params: Map<String, String> = emptyMap(),
        rawJson: String? = null,
        form: Map<String, String> = emptyMap(),
        noBody: Boolean = false,
        extraHeaders: Map<String, String> = emptyMap(),
        trace: String? = null,
    ): String? = withContext(Dispatchers.IO) {
        val url = buildString {
            append(baseUrl).append(path)
            if (params.isNotEmpty()) {
                append('?')
                append(params.entries.joinToString("&") { "${it.key}=${it.value.urlEncode()}" })
            }
        }
        val builder = request(url).apply {
            extraHeaders.forEach { (name, value) -> header(name, value) }
            when {
                noBody -> post(byteArrayOf().toRequestBody(null))
                rawJson != null -> post(rawJson.toRequestBody(jsonMediaType))
                form.isNotEmpty() -> {
                    val formBody = FormBody.Builder()
                    form.forEach { (key, value) -> formBody.add(key, value) }
                    post(formBody.build())
                }
                else -> post("".toRequestBody(null))
            }
        }
        val tracedBody = when {
            rawJson != null -> rawJson
            form.isNotEmpty() -> form.entries.joinToString("&") { "${it.key}=${it.value}" }
            else -> ""
        }
        val result = try {
            retry("POST $path") {
                if (trace != null) WaveTrace.log("NET REQ", "POST $url [$trace]\n$tracedBody")
                Http.client.newCall(builder.build()).execute().use { response ->
                    val text = response.body?.string() ?: ""
                    if (trace != null) {
                        WaveTrace.log(
                            "NET RESP",
                            "POST $url -> HTTP ${response.code} [$trace]\n" + describeRotorBody(path, text),
                        )
                    }
                    if (!response.isSuccessful) {
                        val message = "HTTP ${response.code} on POST $path: ${text.take(200)}"
                        Log.w(TAG, "POST $path failed: $message")
                        if (response.code in 400..499) throw HttpError(response.code, message)
                        throw IOException(message)
                    }
                    text
                }
            }
        } catch (error: HttpError) {
            // Сервер ответил ошибкой запроса — соединение не потеряно.
            onConnectionAlive?.invoke()
            if (trace != null) WaveTrace.log("NET ERR", "POST $url [$trace] -> ${error.message}")
            return@withContext null
        }
        if (result == null) {
            if (trace != null) WaveTrace.log("NET ERR", "POST $url [$trace] -> connection failed")
            onConnectionLost?.invoke()
        } else {
            onConnectionAlive?.invoke()
        }
        return@withContext result
    }

    private suspend fun put(
        path: String,
        rawJson: String? = null,
    ): String? = withContext(Dispatchers.IO) {
        val url = buildString { append(baseUrl).append(path) }
        val builder = request(url).apply {
            if (rawJson != null) put(rawJson.toRequestBody(jsonMediaType))
            else put("".toRequestBody(null))
        }
        val result = try {
            retry("PUT $path") {
                Http.client.newCall(builder.build()).execute().use { response ->
                    val text = response.body?.string() ?: ""
                    if (!response.isSuccessful) {
                        val message = "HTTP ${response.code} on PUT $path: ${text.take(200)}"
                        if (response.code in 400..499) throw HttpError(response.code, message)
                        throw IOException(message)
                    }
                    text
                }
            }
        } catch (error: HttpError) {
            onConnectionAlive?.invoke()
            return@withContext null
        }
        if (result == null) onConnectionLost?.invoke()
        else onConnectionAlive?.invoke()
        return@withContext result
    }

    private suspend fun delete(
        path: String,
    ): Boolean = withContext(Dispatchers.IO) {
        val url = buildString { append(baseUrl).append(path) }
        val builder = request(url).delete()
        val result = try {
            retry("DELETE $path") {
                Http.client.newCall(builder.build()).execute().use { response ->
                    if (!response.isSuccessful) {
                        val message = "HTTP ${response.code} on DELETE $path"
                        if (response.code in 400..499) throw HttpError(response.code, message)
                        throw IOException(message)
                    }
                    true
                }
            }
        } catch (error: HttpError) {
            onConnectionAlive?.invoke()
            return@withContext false
        }
        if (result == null) onConnectionLost?.invoke()
        else onConnectionAlive?.invoke()
        return@withContext result == true
    }

    private suspend fun <T> retry(name: String, attempts: Int = 4, block: suspend () -> T): T? {
        var lastError: Exception? = null
        repeat(attempts) { index ->
            try {
                return block()
            } catch (error: HttpError) {
                // 4xx — ответ сервера, а не сбой сети. Повтор ничего не изменит.
                throw error
            } catch (error: IOException) {
                lastError = error
                if (index == attempts - 1) return null
                kotlinx.coroutines.delay(600L * (index + 1))
            }
        }
        throw lastError ?: IOException("unknown error in $name")
    }

    private fun String.urlEncode(): String =
        java.net.URLEncoder.encode(this, "UTF-8")

    // ── Аккаунт ───────────────────────────────────────────────────────

    suspend fun accountInfo(): AccountInfo? {
        val result = get("/account/status") ?: return null
        val account = result.optJSONObject("account") ?: return null
        val uid = account.optLong("uid").takeIf { it != 0L } ?: return null
        val login = account.optStringOrNull("login")
        val displayName = account.optStringOrNull("display_name")
            ?: account.optStringOrNull("displayName")
            ?: account.optStringOrNull("full_name")
            ?: account.optStringOrNull("name")
        return AccountInfo(uid = uid, login = login, displayName = displayName)
    }

    suspend fun accountUid(): Long? = accountInfo()?.uid

    // ── Настройки Яндекс Музыки ───────────────────────────────────────

    /** Читает настройки аккаунта (/account/settings). */
    suspend fun accountSettings(): MusicAccountSettings? {
        val result = get("/account/settings")
        if (result != null) return parseAccountSettings(result)
        // Если GET не поддерживается — читаем тем же POST без параметров.
        val text = post("/account/settings", noBody = true) ?: return null
        val obj = runCatching { JSONObject(text) }.getOrNull() ?: return null
        return parseAccountSettings(unwrapResult(obj))
    }

    /**
     * Меняет одну настройку аккаунта. Яндекс принимает её query-параметром
     * POST /account/settings?name=value с пустым телом и возвращает все настройки.
     */
    suspend fun updateAccountSetting(name: String, value: Boolean): MusicAccountSettings? {
        val text = post(
            "/account/settings",
            params = mapOf(name to value.toString()),
            noBody = true,
        ) ?: return null
        val obj = runCatching { JSONObject(text) }.getOrNull() ?: return null
        return parseAccountSettings(unwrapResult(obj))
    }

    private fun parseAccountSettings(obj: JSONObject): MusicAccountSettings = MusicAccountSettings(
        aiContentReductionEnabled = obj.optBoolean("aiContentReductionEnabled", false),
        childModEnabled = obj.optBoolean("childModEnabled", false),
        wizardIsPassed = obj.optBoolean("wizardIsPassed", true),
    )

    // ── Мастер «Уточнить предпочтения» (wizard2-new) ─────────────────

    /** Жанры мастера предпочтений. */
    suspend fun wizardGenres(): List<WizardGenre> {
        val result = get("/feed/wizard2-new/get-genres") ?: return emptyList()
        val array = result.optJSONArray("genres") ?: return emptyList()
        return decodeArray(array) { decode(it, WizardGenre.serializer()) }
            .filter { it.id.isNotBlank() }
    }

    /**
     * Подбирает исполнителей выбранного жанра с учётом уже показанных и
     * отмеченных («нравится» / «не нравится»).
     */
    suspend fun wizardArtists(
        genre: String,
        showed: List<Long>,
        liked: List<Long>,
        unliked: List<Long>,
        count: Int = 60,
    ): List<Artist> {
        val body = JSONObject()
            .put("genre", genre)
            .put("showedArtists", JSONArray(showed))
            .put("likedArtists", JSONArray(liked))
            .put("unlikedArtists", JSONArray(unliked))
            .put("countOfNewArtists", count)
        val text = post("/feed/wizard2-new/get-artists-by-genre", rawJson = body.toString()) ?: return emptyList()
        val obj = runCatching { JSONObject(text) }.getOrNull() ?: return emptyList()
        val array = unwrapResult(obj).optJSONArray("artists") ?: return emptyList()
        return decodeArray(array) { decode(it, Artist.serializer()) }
    }

    /** Отправляет выбранные предпочтения (жанр, любимые и нелюбимые группы). */
    suspend fun wizardFinish(genre: String, liked: List<Long>, unliked: List<Long>): Boolean {
        val body = JSONObject()
            .put("genre", genre)
            .put("likedArtists", JSONArray(liked))
            .put("unlikedArtists", JSONArray(unliked))
        val text = post("/feed/wizard2-new/finish", rawJson = body.toString()) ?: return false
        return true
    }

    private fun unwrapResult(obj: JSONObject): JSONObject {
        if (!obj.has("result")) return obj
        return obj.optJSONObject("result") ?: if (obj.isNull("result")) obj else JSONObject()
    }

    /** Проверка реального соединения с Яндексом. */
    suspend fun checkConnection(): Boolean = runCatching {
        val result = get("/account/status") ?: return false
        result.optJSONObject("account") != null
    }.getOrDefault(false)

    /**
     * Быстрая проверка соединения без побочных эффектов.
     *
     * В отличие от [checkConnection] не дергает onConnectionLost/Alive и не
     * делает четыре повтора: короткий таймаут нужен, чтобы отличить медленную
     * сеть «E» от рабочей, не переводя приложение в офлайн по одному сбою.
     */
    suspend fun probeConnection(): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            Http.probeClient.newCall(request("$baseUrl/account/status").build()).execute().use { response ->
                response.isSuccessful
            }
        }.getOrDefault(false)
    }

    // ── Моя волна ─────────────────────────────────────────────────────

    suspend fun stationTracks(station: String, queue: String? = null): StationTracksResult? {
        val params = if (queue != null) mapOf("queue" to queue.toString()) else mapOf("settings2" to "true")
        val result = get("/rotor/station/$station/tracks", params, trace = "station/tracks") ?: return null
        return decode(result, StationTracksResult.serializer())
    }

    /**
     * Feedback-событие. Без этих событий очередь перестаёт генерировать новые треки.
     * `totalPlayedSeconds` обязателен для skip/dislike/trackFinished.
     */
    suspend fun feedback(
        station: String,
        batchId: String,
        type: String,
        trackId: String,
        totalPlayedSeconds: Int? = null,
        from: String? = null,
    ): Boolean {
        val payload = JSONObject()
            .put("type", type)
            .put("timestamp", System.currentTimeMillis() / 1000)
            .put("trackId", trackId.toString())
        if (totalPlayedSeconds != null) payload.put("totalPlayedSeconds", totalPlayedSeconds)
        if (from != null) payload.put("from", from)
        val response = post(
            "/rotor/station/$station/feedback",
            mapOf("batch-id" to batchId),
            rawJson = payload.toString(),
            trace = "station/feedback:$type",
        )
        return response?.contains("ok") == true
    }

    suspend fun feedbackRadioStarted(station: String, batchId: String, from: String? = null): Boolean {
        val payload = JSONObject()
            .put("type", "radioStarted")
            .put("timestamp", System.currentTimeMillis() / 1000)
        if (from != null) payload.put("from", from)
        val response = post(
            "/rotor/station/$station/feedback",
            mapOf("batch-id" to batchId),
            rawJson = payload.toString(),
            trace = "station/feedback:radioStarted",
        )
        return response?.contains("ok") == true
    }

    /** Настройки станции (GET /info): там лежат допустимые значения фильтров. */
    suspend fun stationInfo(station: String): JSONObject? {
        val result = get("/rotor/station/$station/info", trace = "station/info") ?: return null
        val array = result.optJSONArray("value") ?: return null
        return array.optJSONObject(0)?.optJSONObject("station")
    }

    suspend fun setStationSettings(
        station: String,
        moodEnergy: String,
        diversity: String,
        language: String,
    ): Boolean {
        val payload = JSONObject()
            .put("moodEnergy", moodEnergy)
            .put("diversity", diversity)
            .put("language", language)
            .put("type", "rotor")
        val response = post(
            "/rotor/station/$station/settings3",
            rawJson = payload.toString(),
            trace = "station/settings3",
        )
        return response?.contains("ok") == true
    }

    // ── Сессии «Моей волны» ───────────────────────────────────────────

    /**
     * Создаёт новую радио-сессию.
     *
     * seeds задают характер волны, например `diversity:favorite`,
     * `mood:calm`, `language:russian`. Официальный клиент передаёт только
     * не-дефолтные фильтры, поэтому «Моя волна» с настройками по умолчанию
     * превращается в один seed `diversity:favorite`.
     */
    suspend fun createWaveSession(seeds: List<String>): RotorSessionResult? {
        val payload = JSONObject()
            .put("seeds", JSONArray(seeds))
            .put("includeTracksInResponse", true)
            .put("includeWaveModel", true)
            .put("interactive", true)
        val body = post("/rotor/session/new", rawJson = payload.toString(), trace = "session/new")
            ?: return null
        return parseRotorSession(body)
    }

    /**
     * Событие волны для пакетной отправки вместе с запросом следующей партии треков
     * (так делает десктопный клиент: feedbacks идут в одном запросе с queue).
     */
    data class WaveFeedbackEvent(
        val batchId: String = "",
        val event: WaveFeedbackEvent.Event,
        val from: String = "desktop-sidebar-radio-default",
    ) {
        data class Event(
            val type: String,
            val timestamp: String,
            val trackId: String? = null,
            val totalPlayedSeconds: Double? = null,
            val trackLengthSeconds: Double? = null,
        )
    }

    /**
     * Следующая партия существующей сессии.
     *
     * queue — последние проигранные треки в формате `id:albumId`, от старых
     * к новым. Сервер продолжает волну после последнего элемента очереди.
     * feedbacks — накопленные отзывы (trackFinished/skip и др.), которые
     * отправляются в том же запросе, что и очередь, чтобы сервер учитывал их
     * при генерации следующей партии.
     */
    suspend fun waveSessionTracks(
        sessionId: String,
        queue: List<String>,
        feedbacks: List<WaveFeedbackEvent>? = null,
    ): RotorSessionResult? {
        if (sessionId.isBlank()) return null
        val payload = JSONObject().put("queue", JSONArray(queue))
        if (feedbacks?.isNotEmpty() == true) {
            val fbArray = JSONArray()
            for (fb in feedbacks) {
                val event = JSONObject()
                    .put("type", fb.event.type)
                    .put("timestamp", fb.event.timestamp)
                fb.event.trackId?.let { event.put("trackId", it) }
                fb.event.totalPlayedSeconds?.let { event.put("totalPlayedSeconds", it) }
                fb.event.trackLengthSeconds?.let { event.put("trackLengthSeconds", it) }
                val entry = JSONObject().put("event", event)
                if (fb.batchId.isNotBlank()) entry.put("batchId", fb.batchId)
                entry.put("from", fb.from)
                fbArray.put(entry)
            }
            payload.put("feedbacks", fbArray)
        }
        val body = post(
            "/rotor/session/$sessionId/tracks",
            rawJson = payload.toString(),
            trace = "session/tracks",
        ) ?: return null
        return parseRotorSession(body)
    }

    /**
     * Событие сессии: radioStarted, trackStarted, trackFinished, skip,
     * like, dislike, unlike, undislike и др.
     *
     * У radioStarted нет trackId/batchId, у trackFinished есть
     * trackLengthSeconds, у skip/dislike — totalPlayedSeconds.
     * `lyricsOpened` сервер не принимает (HTTP 400), поэтому не отправляем.
     */
    suspend fun waveSessionFeedback(
        sessionId: String,
        type: String,
        batchId: String? = null,
        trackId: String? = null,
        totalPlayedSeconds: Double? = null,
        trackLengthSeconds: Double? = null,
        from: String = "desktop-sidebar-radio-default",
    ): Boolean {
        if (sessionId.isBlank()) return false
        val event = JSONObject()
            .put("type", type)
            .put("timestamp", isoNow())
        if (trackId != null) event.put("trackId", trackId)
        if (totalPlayedSeconds != null) event.put("totalPlayedSeconds", totalPlayedSeconds)
        if (trackLengthSeconds != null) event.put("trackLengthSeconds", trackLengthSeconds)
        val payload = JSONObject().put("event", event)
        if (!batchId.isNullOrBlank()) payload.put("batchId", batchId)
        payload.put("from", from)
        val response = post(
            "/rotor/session/$sessionId/feedback/",
            rawJson = payload.toString(),
            trace = "session/feedback:$type",
        )
        return response != null
    }

    private fun parseRotorSession(body: String): RotorSessionResult? {
        val root = runCatching { JSONObject(body) }.getOrNull() ?: return null
        // Официальный клиент получает ответ без обёртки, но мобильный API
        // может вернуть его в `result`. Поддерживаем оба варианта.
        val obj = root.optJSONObject("result") ?: root
        val tracks = obj.optJSONArray("sequence").objectList().mapNotNull { item ->
            val trackObj = item.optJSONObject("track") ?: return@mapNotNull null
            decode(trackObj, Track.serializer()) ?: lenientTrack(trackObj)
        }
        val seedsArray = obj.optJSONArray("acceptedSeeds")
        val acceptedSeeds = (0 until (seedsArray?.length() ?: 0)).mapNotNull { index ->
            rotorSeedString(seedsArray?.optJSONObject(index))
                ?: (seedsArray?.opt(index) as? String)?.takeIf { it.isNotBlank() }
        }
        return RotorSessionResult(
            radioSessionId = obj.optString("radioSessionId"),
            batchId = obj.optString("batchId"),
            tracks = tracks,
            terminated = obj.optBoolean("terminated", false),
            unknownSession = obj.optBoolean("unknownSession", false),
            acceptedSeeds = acceptedSeeds,
            descriptionSeed = rotorSeedString(obj.optJSONObject("descriptionSeed")),
        )
    }

    /**
     * Сид ротор-сессии приходит объектом `{type, tag, value}`.
     * В строку он собирается как `type:tag`, например `playlist:123_7`.
     */
    private fun rotorSeedString(seed: JSONObject?): String? {
        if (seed == null) return null
        seed.optString("seed").takeIf { it.isNotBlank() }?.let { return it }
        val type = seed.optString("type")
        val tag = seed.optString("tag")
        return if (type.isNotBlank() && tag.isNotBlank()) "$type:$tag" else null
    }

    private fun isoNow(): String = java.time.Instant.now().toString()

    /**
     * Краткое описание ответа ротор-API для журнала WaveTrace:
     * ключевые поля, состав sequence (id/альбом/название) и усечённый raw.
     */
    private fun describeRotorBody(path: String, body: String): String {
        if (body.isBlank()) return "(empty body)"
        val root = runCatching { JSONObject(body) }.getOrNull()
            ?: return "not JSON: ${WaveTrace.truncate(body, 2000)}"
        val obj = root.optJSONObject("result") ?: root
        val sb = StringBuilder()
        sb.append("topKeys=").append(root.keys().asSequence().toList())
        if (root !== obj) sb.append(" resultKeys=").append(obj.keys().asSequence().toList())
        sb.append('\n')
        for (key in listOf(
            "radioSessionId", "batchId", "terminated", "unknownSession",
            "acceptedSeeds", "descriptionSeed", "seed", "from", "interactive",
        )) {
            if (obj.has(key)) sb.append(key).append('=').append(obj.opt(key)?.toString()).append('\n')
        }
        val seq = obj.optJSONArray("sequence")
        if (seq != null) {
            sb.append("sequence count=").append(seq.length()).append('\n')
            for (i in 0 until minOf(seq.length(), 100)) {
                val item = seq.optJSONObject(i) ?: continue
                val track = item.optJSONObject("track") ?: continue
                val artists = track.optJSONArray("artists")?.let { arr ->
                    (0 until arr.length()).mapNotNull { idx ->
                        arr.optJSONObject(idx)?.optString("name")?.takeIf { it.isNotBlank() }
                    }
                } ?: emptyList()
                val albumId = track.optJSONArray("albums")?.optJSONObject(0)?.opt("id")
                sb.append("  ").append(i + 1)
                    .append(". seqId=").append(item.opt("id"))
                    .append(" trackId=").append(track.opt("id"))
                    .append(" albumId=").append(albumId)
                    .append(" durationMs=").append(track.opt("durationMs"))
                    .append(" available=").append(track.opt("available"))
                    .append(" title=").append(track.optString("title"))
                    .append(" artists=").append(artists)
                    .append('\n')
            }
        }
        for (key in listOf("waveModel", "wave", "settings", "restrictions")) {
            val value = obj.opt(key)
            if (value != null && value != JSONObject.NULL) {
                sb.append(key).append('=').append(WaveTrace.truncate(value.toString(), 2500)).append('\n')
            }
        }
        sb.append("raw=").append(WaveTrace.truncate(body, 6000))
        return sb.toString()
    }

    // ── Плейлисты ─────────────────────────────────────────────────────

    suspend fun playlists(uid: Long): List<Playlist> {
        Log.d(TAG, "playlists(uid=$uid) start")
        val result = get("/users/$uid/playlists/list") ?: return emptyList()
        // Ответ — массив внутри result; get() обернул его в {"value": ...}
        val array = JSONArray(result.optString("value"))
        val list = (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            decode(item, Playlist.serializer()) ?: lenientPlaylist(item, uid)
        }
        Log.d(TAG, "playlists(uid=$uid) got ${list.size} playlists")
        return list
    }

    /**
     * Лайкнутые чужие плейлисты (в т.ч. самой Яндекс Музыки) из коллекции:
     * GET /landing-blocks/collection/playlists-liked-and-playlists-created.
     * Возвращает элементы вкладки `liked_playlist_tab` («Вам понравилось»).
     */
    suspend fun likedPlaylists(count: Int = 8): List<Playlist> {
        val root = get(
            "/landing-blocks/collection/playlists-liked-and-playlists-created",
            params = mapOf("count" to count.toString()),
        ) ?: return emptyList()
        val tabs = root.optJSONArray("tabs") ?: return emptyList()
        val result = ArrayList<Playlist>()
        for (i in 0 until tabs.length()) {
            val tab = tabs.optJSONObject(i) ?: continue
            if (tab.optString("type") != "liked_playlist_tab") continue
            val items = tab.optJSONArray("items") ?: continue
            for (j in 0 until items.length()) {
                val item = items.optJSONObject(j) ?: continue
                val data = item.optJSONObject("data") ?: item
                val pl = data.optJSONObject("playlist") ?: continue
                val uid = pl.optLong("uid", 0L)
                val kind = pl.optLong("kind", 0L)
                if (uid == 0L || kind == 0L) continue
                val coverUri = pl.optJSONObject("cover")?.optString("uri")?.takeIf { it.isNotBlank() }
                result += Playlist(
                    kind = kind,
                    uid = uid,
                    title = pl.optString("title").ifBlank { "Плейлист" },
                    trackCount = data.optInt("trackCount", pl.optInt("trackCount", 0)),
                    cover = coverUri?.let { Cover(it) },
                    likesCount = data.optInt("likesCount", 0),
                    likedByMe = true,
                )
            }
        }
        return result
    }

    /** Лайкнуть чужой плейлист: POST /users/{me}/likes/playlists/add?owner-uid=&kind=. */
    suspend fun likePlaylist(meUid: Long, ownerUid: Long, kind: Long): Boolean {
        val response = post(
            "/users/$meUid/likes/playlists/add",
            params = mapOf("owner-uid" to ownerUid.toString(), "kind" to kind.toString()),
            noBody = true,
        )
        return response != null && !response.contains("error")
    }

    /** Убрать лайк с чужого плейлиста: POST /users/{me}/likes/playlists/{owner}-{kind}/remove. */
    suspend fun unlikePlaylist(meUid: Long, ownerUid: Long, kind: Long): Boolean {
        val response = post(
            "/users/$meUid/likes/playlists/$ownerUid-$kind/remove",
            noBody = true,
        )
        return response != null && !response.contains("error")
    }

    /** Лайкнуть альбом: POST /users/{me}/likes/albums/add?album-id=. */
    suspend fun likeAlbum(uid: Long, albumId: Long): Boolean {
        val response = post(
            "/users/$uid/likes/albums/add",
            params = mapOf("album-id" to albumId.toString()),
            noBody = true,
        )
        return response != null && !response.contains("error")
    }

    /** Убрать лайк с альбома: POST /users/{me}/likes/albums/{albumId}/remove. */
    suspend fun unlikeAlbum(uid: Long, albumId: Long): Boolean {
        val response = post(
            "/users/$uid/likes/albums/$albumId/remove",
            noBody = true,
        )
        return response != null && !response.contains("error")
    }

    /** Лайкнуть исполнителя: POST /users/{me}/likes/artists/add?artist-id=. */
    suspend fun likeArtist(uid: Long, artistId: Long): Boolean {
        val response = post(
            "/users/$uid/likes/artists/add",
            params = mapOf("artist-id" to artistId.toString()),
            noBody = true,
        )
        return response != null && !response.contains("error")
    }

    /** Убрать лайк с исполнителя: POST /users/{me}/likes/artists/{artistId}/remove. */
    suspend fun unlikeArtist(uid: Long, artistId: Long): Boolean {
        val response = post(
            "/users/$uid/likes/artists/$artistId/remove",
            noBody = true,
        )
        return response != null && !response.contains("error")
    }

    /**
     * Лайкнутые альбомы и исполнители из коллекции пользователя.
     * Использует POST /collection/sync (тело с revision=0 возвращает полный
     * список likedAlbums/likedArtists), как это делает веб-клиент.
     */
    suspend fun collectionLikes(): Pair<Set<Long>, Set<Long>>? {
        val body = post(
            "/collection/sync",
            rawJson = "{\"likedAlbums\":{\"revision\":0},\"likedArtists\":{\"revision\":0}}",
        ) ?: return null
        val root = runCatching { JSONObject(body) }.getOrNull() ?: return null
        val payload = root.optJSONObject("result") ?: root
        val values = payload.optJSONObject("values") ?: payload
        fun idsOf(section: String, field: String): Set<Long> {
            val arr = values.optJSONObject(section)
                ?.optJSONObject("values")
                ?.optJSONArray("liked")
                ?: return emptySet()
            val result = HashSet<Long>()
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val id = item.optLong(field, 0L)
                if (id != 0L) result += id
            }
            return result
        }
        return idsOf("likedAlbums", "albumId") to idsOf("likedArtists", "artistId")
    }

    /** Комнаты «Волны на двоих»: GET /wave/rooms. */
    suspend fun waveRooms(): List<WaveRoom> {
        val root = get("/wave/rooms") ?: return emptyList()
        val array = if (root.has("value")) JSONArray(root.optString("value")) else null
        val list = array ?: return emptyList()
        val result = ArrayList<WaveRoom>()
        for (i in 0 until list.length()) {
            val obj = list.optJSONObject(i) ?: continue
            val wave = obj.optJSONObject("wave") ?: continue
            val seedsArr = wave.optJSONArray("seeds") ?: continue
            val seeds = (0 until seedsArr.length()).mapNotNull { k ->
                seedsArr.optString(k).takeIf { it.isNotBlank() }
            }
            result += WaveRoom(
                id = obj.optString("id"),
                name = obj.optString("name"),
                description = wave.optString("description"),
                type = wave.optString("type"),
                seeds = seeds,
            )
        }
        return result
    }

    data class WaveRoom(
        val id: String = "",
        val name: String = "",
        val description: String = "",
        val type: String = "",
        val seeds: List<String> = emptyList(),
    )

    suspend fun playlist(uid: Long, kind: Long): PlaylistDetail? {
        Log.d(TAG, "playlist(uid=$uid, kind=$kind) start")
        val result = get("/users/$uid/playlists/$kind") ?: return null
        // Сначала обычная десериализация. Если в плейлисте встретился трек
        // с неожиданным полем, kotlinx.serialization падает целиком — тогда
        // разбираем ответ вручную по одному треку, чтобы один проблемный
        // элемент не скрывал весь плейлист.
        val detail = decode(result, PlaylistDetail.serializer())
            ?: lenientPlaylistDetail(result, fallbackUid = uid, fallbackKind = kind)
        Log.d(TAG, "playlist(uid=$uid, kind=$kind) title=${detail.title} tracks=${detail.tracks.size}")
        return detail
    }

    // ── История прослушиваний ─────────────────────────────────────────

    /**
     * Возвращает вкладки истории за последние дни.
     *
     * Сервер отдаёт дату и сессии (контекст + ссылки на треки), но полные
     * модели только для первых `fullModelsCount` элементов — остальные
     * догружаются через [resolveHistoryDay].
     */
    suspend fun musicHistory(fullModelsCount: Int = 25): List<HistoryDay>? {
        val result = get(
            "/music-history",
            params = mapOf("fullModelsCount" to fullModelsCount.toString()),
        ) ?: return null
        val tabs = result.optJSONArray("historyTabs") ?: return emptyList()
        val days = tabs.objectList().mapNotNull { tab ->
            val date = tab.optString("date").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val sessions = tab.optJSONArray("items").objectList().mapNotNull(::parseHistorySession)
            HistoryDay(date = date, sessions = sessions)
        }
        // Не копим историю глубже 30 дней: старые дни не показываем и не кэшируем.
        val limited = HistoryWindow.filter(days)
        Log.d(
            TAG,
            "musicHistory() days=${days.size} kept=${limited.size} sessions=${limited.sumOf { it.sessions.size }}",
        )
        return limited
    }

    /**
     * Догружает полные модели треков и контекстов одной вкладки истории.
     * Запросы идут пакетами по 50 элементов, как в десктопном клиенте.
     */
    suspend fun resolveHistoryDay(day: HistoryDay): HistoryDay {
        if (!day.needsResolution) return day

        val requests = JSONArray()
        val requestedTracks = HashSet<String>()
        val requestedContexts = HashSet<String>()

        for (session in day.sessions) {
            if (session.type == "playlist" && session.title.isBlank()) {
                val uid = session.contextUid
                val kind = session.contextKind
                if (uid != null && kind != null) {
                    val key = "playlist:$uid:$kind"
                    if (requestedContexts.add(key)) {
                        requests.put(
                            historyRequest(
                                "playlist",
                                JSONObject().put("uid", uid).put("kind", kind),
                            ),
                        )
                    }
                }
            }
            if (session.type == "wave" && session.title.isBlank() && session.contextSeeds.isNotEmpty()) {
                val key = "wave:" + session.contextSeeds.joinToString("|")
                if (requestedContexts.add(key)) {
                    val seeds = JSONArray()
                    session.contextSeeds.forEach { seeds.put(it) }
                    requests.put(
                        historyRequest("wave", JSONObject().put("seeds", seeds)),
                    )
                }
            }
            for (ref in session.tracks) {
                if (ref.track != null) continue
                if (!requestedTracks.add(ref.trackId)) continue
                val itemId = JSONObject().put("trackId", ref.trackId.toString())
                ref.albumId?.let { itemId.put("albumId", it.toString()) }
                requests.put(historyRequest("track", itemId))
            }
        }
        if (requests.length() == 0) return day

        val tracks = HashMap<String, Track>()
        val contexts = HashMap<String, HistoryContextInfo>()
        var start = 0
        while (start < requests.length()) {
            val end = minOf(start + 50, requests.length())
            val chunk = JSONArray()
            for (index in start until end) chunk.put(requests.opt(index))
            val response = post(
                "/music-history/items",
                rawJson = JSONObject().put("items", chunk).toString(),
            ) ?: break
            val parsed = runCatching { JSONObject(response) }.getOrNull() ?: break
            val root = parsed.optJSONObject("result") ?: parsed
            root.optJSONArray("items").objectList().forEach { item ->
                val type = item.optString("type")
                val data = item.optJSONObject("data") ?: return@forEach
                val fullModel = data.optJSONObject("fullModel") ?: return@forEach
                val itemId = data.optJSONObject("itemId")
                when (type) {
                    "track" -> {
                        val track = (decode(fullModel, Track.serializer()) ?: lenientTrack(fullModel))
                            ?: return@forEach
                        val id = track.id.takeIf { it.isNotBlank() }
                            ?: itemId?.optTrackId("trackId")
                            ?: return@forEach
                        tracks[id] = if (track.id == id) track else track.copy(id = id)
                    }
                    "playlist" -> {
                        val uid = itemId?.optLongOrNull("uid") ?: return@forEach
                        val kind = itemId?.optLongOrNull("kind") ?: return@forEach
                        contexts["playlist:$uid:$kind"] = parseHistoryContext("playlist", fullModel)
                    }
                    "wave" -> {
                        val seeds = itemId?.optJSONArray("seeds").stringList()
                        if (seeds.isNotEmpty()) {
                            contexts["wave:" + seeds.joinToString("|")] =
                                parseHistoryContext("wave", fullModel)
                        }
                    }
                }
            }
            start = end
        }
        if (tracks.isEmpty() && contexts.isEmpty()) return day

        return day.copy(
            sessions = day.sessions.map { session ->
                val info = when (session.type) {
                    "playlist" -> {
                        val uid = session.contextUid
                        val kind = session.contextKind
                        if (uid != null && kind != null) contexts["playlist:$uid:$kind"] else null
                    }
                    "wave" -> contexts["wave:" + session.contextSeeds.joinToString("|")]
                    else -> null
                }
                session.copy(
                    title = info?.title?.takeIf { it.isNotBlank() } ?: session.title,
                    subtitle = info?.subtitle ?: session.subtitle,
                    coverUri = info?.coverUri ?: session.coverUri,
                    tracks = session.tracks.map { ref ->
                        if (ref.track != null) ref else ref.copy(track = tracks[ref.trackId])
                    },
                )
            },
        )
    }

    private data class HistoryContextInfo(
        val title: String,
        val subtitle: String?,
        val coverUri: String?,
    )

    private fun parseHistorySession(obj: JSONObject): HistorySession? {
        val context = obj.optJSONObject("context")
        val type = context?.optString("type")?.takeIf { it.isNotBlank() } ?: "other"
        val data = context?.optJSONObject("data")
        val itemId = data?.optJSONObject("itemId")
        val info = parseHistoryContext(type, data?.optJSONObject("fullModel"))

        val uid = if (type == "playlist") itemId?.optLongOrNull("uid") else null
        val kind = if (type == "playlist") itemId?.optLongOrNull("kind") else null
        val seeds = if (type == "wave") itemId?.optJSONArray("seeds").stringList() else emptyList()

        val refs = obj.optJSONArray("tracks").objectList().mapNotNull { item ->
            val trackData = item.optJSONObject("data") ?: return@mapNotNull null
            val trackItem = trackData.optJSONObject("itemId") ?: return@mapNotNull null
            val trackId = trackItem.optTrackId("trackId") ?: return@mapNotNull null
            val albumId = trackItem.optLongOrNull("albumId")
            val track = trackData.optJSONObject("fullModel")?.let { full ->
                decode(full, Track.serializer()) ?: lenientTrack(full)
            }
            HistoryTrackRef(trackId = trackId, albumId = albumId, track = track)
        }

        return HistorySession(
            type = type,
            title = info.title,
            subtitle = info.subtitle,
            coverUri = info.coverUri,
            tracks = refs,
            contextUid = uid,
            contextKind = kind,
            contextSeeds = seeds,
        )
    }

    private fun parseHistoryContext(type: String, fullModel: JSONObject?): HistoryContextInfo =
        when (type) {
            "playlist" -> {
                val playlist = fullModel?.optJSONObject("playlist")
                HistoryContextInfo(
                    title = playlist?.optStringOrNull("title").orEmpty(),
                    subtitle = null,
                    coverUri = playlist?.optJSONObject("cover")?.optStringOrNull("uri"),
                )
            }
            "wave" -> {
                val wave = fullModel?.optJSONObject("wave")
                HistoryContextInfo(
                    title = wave?.optStringOrNull("title").orEmpty(),
                    subtitle = wave?.optStringOrNull("header"),
                    coverUri = wave?.optJSONObject("agent")
                        ?.optJSONObject("cover")
                        ?.optStringOrNull("uri"),
                )
            }
            "search" -> HistoryContextInfo("Поиск", null, null)
            else -> HistoryContextInfo("", null, null)
        }

    private fun historyRequest(type: String, itemId: JSONObject): JSONObject =
        JSONObject()
            .put("type", type)
            .put("data", JSONObject().put("itemId", itemId))

    /**
     * Состав нескольких плейлистов одним запросом.
     *
     * Ответ содержит только id треков (без полных метаданных), этого достаточно,
     * чтобы показать галочки «уже в плейлисте» и не дёргать API на каждый плейлист.
     */
    suspend fun playlistsWithTracks(uid: Long, kinds: List<Long>): List<PlaylistDetail> {
        if (kinds.isEmpty()) return emptyList()
        val body = post(
            path = "/users/$uid/playlists",
            params = mapOf(
                "kinds" to kinds.joinToString(","),
                "with-tracks" to "true",
            ),
            noBody = true,
        ) ?: return emptyList()
        val root = runCatching { JSONObject(body) }.getOrNull() ?: return emptyList()
        val array = root.optJSONArray("result") ?: return emptyList()
        val details = mutableListOf<PlaylistDetail>()
        (0 until array.length()).forEach { index ->
            val item = array.optJSONObject(index) ?: return@forEach
            val kind = item.optLong("kind") ?: return@forEach
            val tracksArray = item.optJSONArray("tracks") ?: return@forEach
            val tracks = (0 until tracksArray.length()).mapNotNull { tIndex ->
                val tObj = tracksArray.optJSONObject(tIndex) ?: return@mapNotNull null
                decode(tObj, Track.serializer())
            }
            details.add(PlaylistDetail(
                kind = kind,
                uid = uid,
                title = item.optString("title", ""),
                trackCount = tracks.size,
                tracks = tracks.map { PlaylistTrackItem(it.id, null, it) },
            ))
        }
        return details
    }

    /**
     * Разбирает ответ Яндекса с объектом плейлиста.
     *
     * Эндпоинты создания/изменения плейлиста (как и десктопный клиент)
     * возвращают сам плейлист в корне JSON, без обёртки `result`.
     */
    private fun parsePlaylistResponse(body: String?, fallbackUid: Long = 0L): Playlist? {
        if (body.isNullOrBlank()) return null
        val root = runCatching { JSONObject(body) }.getOrNull() ?: return null
        val obj = when (val result = root.opt("result")) {
            is JSONObject -> result
            else -> root
        }
        return decode(obj, Playlist.serializer())
            ?: lenientPlaylist(obj, fallbackUid)
            ?: run {
                // На некоторые запросы приходит только { "result": { "kind": ... } }
                val kind = obj.optLong("kind").takeIf { it != 0L } ?: return null
                Playlist(
                    kind = kind,
                    uid = obj.optLong("uid").takeIf { it != 0L } ?: fallbackUid,
                    title = obj.optString("title"),
                    description = obj.optStringOrNull("description"),
                    trackCount = obj.optInt("trackCount", 0),
                    revision = obj.optInt("revision", 0),
                )
            }
    }

    /**
     * Меняет состав плейлиста (POST /users/{uid}/playlists/{kind}/change).
     *
     * Как и десктопный клиент, передаём `diff` и `revision` обычными полями
     * формы; revision обязателен и должен совпадать с текущей ревизией
     * плейлиста, иначе сервер отклоняет изменение.
     */
    private suspend fun playlistChange(uid: Long, kind: Long, diff: JSONArray): Playlist? {
        val detail = playlist(uid, kind)
        val revision = detail?.revision ?: 0
        val body = post(
            "/users/$uid/playlists/$kind/change",
            form = mapOf("diff" to diff.toString(), "revision" to revision.toString()),
        )
        val updated = parsePlaylistResponse(body, fallbackUid = uid)
        if (updated == null) Log.w(TAG, "playlistChange(uid=$uid, kind=$kind, revision=$revision) failed")
        return updated
    }

    suspend fun playlistInsertTrack(uid: Long, kind: Long, trackId: String, albumId: Long, at: Int): Boolean {
        val diff = JSONArray()
            .put(JSONObject().put("op", "insert").put("at", at).put("insert", JSONObject().put("id", trackId).put("album_id", albumId)))
        return playlistChange(uid, kind, diff) != null
    }

    suspend fun playlistDeleteTrack(uid: Long, kind: Long, trackId: String, albumId: Long, at: Int): Boolean {
        val diff = JSONArray()
            .put(
                JSONObject().put("op", "delete").put("at", at)
                    .put("before", JSONObject().put("id", trackId).put("album_id", albumId)),
            )
        return playlistChange(uid, kind, diff) != null
    }

    /**
     * Создаёт новый плейлист.
     *
     * POST /users/{uid}/playlists/create?visibility=public&title=...
     * (без тела запроса). Возвращает созданный плейлист или null.
     */
    suspend fun playlistCreate(uid: Long, title: String): Playlist? {
        Log.d(TAG, "playlistCreate(uid=$uid, title=$title) start")
        val body = post(
            "/users/$uid/playlists/create",
            params = mapOf("visibility" to "public", "title" to title),
            noBody = true,
        )
        val created = parsePlaylistResponse(body, fallbackUid = uid)
        Log.d(TAG, "playlistCreate(uid=$uid) kind=${created?.kind}")
        return created
    }

    /** Переименовывает плейлист: POST /users/{uid}/playlists/{kind}/name?value=... */
    suspend fun playlistRename(uid: Long, kind: Long, name: String): Playlist? =
        parsePlaylistResponse(
            post("/users/$uid/playlists/$kind/name", params = mapOf("value" to name), noBody = true),
            fallbackUid = uid,
        )

    /** Меняет описание: POST /users/{uid}/playlists/{kind}/description?value=... */
    suspend fun playlistSetDescription(uid: Long, kind: Long, description: String): Playlist? =
        parsePlaylistResponse(
            post("/users/$uid/playlists/$kind/description", params = mapOf("value" to description), noBody = true),
            fallbackUid = uid,
        )

    /** Меняет приватность: POST /users/{uid}/playlists/{kind}/visibility?value=private|public */
    suspend fun playlistSetVisibility(uid: Long, kind: Long, isPrivate: Boolean): Playlist? =
        parsePlaylistResponse(
            post(
                "/users/$uid/playlists/$kind/visibility",
                params = mapOf("value" to if (isPrivate) "private" else "public"),
                noBody = true,
            ),
            fallbackUid = uid,
        )

    /**
     * Загружает обложку плейлиста: POST /users/{uid}/playlists/{kind}/cover/upload
     * multipart-полем `image`.
     */
    suspend fun playlistUploadCover(
        uid: Long,
        kind: Long,
        bytes: ByteArray,
        fileName: String = "cover.jpg",
        mimeType: String = "image/jpeg",
    ): Playlist? = withContext(Dispatchers.IO) {
        val url = "$baseUrl/users/$uid/playlists/$kind/cover/upload"
        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("image", fileName, bytes.toRequestBody(mimeType.toMediaType()))
            .build()
        val request = request(url)
            .header("x-yandex-music-without-invocation-info", "1")
            .post(multipart)
            .build()
        val body = try {
            retry("POST playlist cover") {
                Http.client.newCall(request).execute().use { response ->
                    val text = response.body?.string() ?: ""
                    if (!response.isSuccessful) {
                        val message = "HTTP ${response.code} on POST playlist cover: ${text.take(200)}"
                        Log.w(TAG, message)
                        if (response.code in 400..499) throw HttpError(response.code, message)
                        throw IOException(message)
                    }
                    text
                }
            }
        } catch (error: HttpError) {
            onConnectionAlive?.invoke()
            return@withContext null
        }
        if (body == null) onConnectionLost?.invoke() else onConnectionAlive?.invoke()
        parsePlaylistResponse(body, fallbackUid = uid)
    }

    /** Удаляет плейлист: POST /users/{uid}/playlists/{kind}/delete. */
    suspend fun playlistDelete(uid: Long, kind: Long): Boolean {
        Log.d(TAG, "playlistDelete(uid=$uid, kind=$kind) start")
        var ok = post("/users/$uid/playlists/$kind/delete", noBody = true) != null
        if (!ok) {
            // Запасной вариант для старых серверов/аккаунтов.
            ok = delete("/users/$uid/playlists/$kind") == true
        }
        Log.d(TAG, "playlistDelete(uid=$uid, kind=$kind) ok=$ok")
        return ok
    }

    // ── Треки ─────────────────────────────────────────────────────────

    suspend fun tracks(ids: List<String>): List<Track> {
        if (ids.isEmpty()) return emptyList()
        val numericOnly = ids.all { it.toLongOrNull() != null }
        val array = if (numericOnly) {
            // Яндекс API ожидает track-ids как query-параметр, а не в пути URL.
            val result = get(
                "/tracks",
                mapOf("track-ids" to ids.joinToString(","), "with-positions" to "false"),
            ) ?: return emptyList()
            val raw = result.optString("value")
            runCatching { JSONArray(raw) }.getOrNull()
        } else {
            postTracks(ids)?.let { parseTracksResponse(it) }
        } ?: return emptyList()
        return (0 until array.length()).mapNotNull { index ->
            val obj = array.optJSONObject(index) ?: return@mapNotNull null
            decode(obj, Track.serializer()) ?: lenientTrack(obj)
        }
    }

    /**
     * POST /tracks с повторяющимся multipart-параметром trackIds.
     *
     * Нужен для UGC-треков с UUID: обычный GET /tracks?track-ids= их не отдаёт.
     * Ответ — массив треков в корне, без обёртки `result`.
     */
    private suspend fun postTracks(ids: List<String>): String? = withContext(Dispatchers.IO) {
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .apply {
                ids.forEach { addFormDataPart("trackIds", it) }
                addFormDataPart("removeDuplicates", "false")
                addFormDataPart("withProgress", "true")
            }
            .build()
        val request = request("$baseUrl/tracks")
            .header("x-yandex-music-without-invocation-info", "1")
            .post(body)
            .build()
        val result = try {
            retry("POST /tracks") {
                Http.client.newCall(request).execute().use { response ->
                    val text = response.body?.string() ?: ""
                    if (!response.isSuccessful) {
                        val message = "HTTP ${response.code} on POST /tracks: ${text.take(200)}"
                        if (response.code in 400..499) throw HttpError(response.code, message)
                        throw IOException(message)
                    }
                    text
                }
            }
        } catch (error: HttpError) {
            onConnectionAlive?.invoke()
            return@withContext null
        }
        if (result == null) onConnectionLost?.invoke() else onConnectionAlive?.invoke()
        result
    }

    /** POST /tracks отвечает массивом в корне, но допускаем и обёртку result/value. */
    private fun parseTracksResponse(body: String): JSONArray? {
        val text = body.trimStart()
        if (text.startsWith("[")) return runCatching { JSONArray(text) }.getOrNull()
        val root = runCatching { JSONObject(text) }.getOrNull() ?: return null
        val value = root.opt("result") ?: root.opt("value") ?: return null
        return when (value) {
            is JSONArray -> value
            is String -> runCatching { JSONArray(value) }.getOrNull()
            else -> null
        }
    }

    /**
     * Собирает отчёт START о начале прослушивания — точная копия десктопного
     * клиента.
     *
     * Десктоп шлёт на `POST /plays?clientNow=...` два отчёта с одним и тем же
     * `playId`: START при фактическом старте воспроизведения (нулевые позиции)
     * и END при переходе/завершении. Сервер зачисляет прослушивание в историю
     * только по паре отчётов, поэтому START обязателен.
     *
     * Сам отчёт не отправляется: [MusicRepository] кладёт его в надёжную
     * очередь [PlayReportStore] и отправляет через [sendPlayPayload]. Так
     * прослушивание не теряется без сети.
     */
    fun buildPlayStart(
        playId: String,
        track: Track,
        source: QueueSource,
        isRestored: Boolean = false,
        radioSessionId: String? = null,
        batchId: String? = null,
        trackLengthSeconds: Double? = null,
        fromCache: Boolean = false,
    ): JSONObject {
        val lengthSec = trackLengthSeconds ?: trackLengthSeconds(track)
        val now = java.time.Instant.now().toString()
        val obj = buildPlayObject(
            playId = playId,
            track = track,
            source = source,
            timestamp = now,
            totalPlayedSeconds = 0.0,
            endPositionSeconds = 0.0,
            trackLengthSeconds = lengthSec,
            changeReason = null,
            maxPlayerStage = null,
            seek = false,
            pause = false,
            isRepeated = false,
            startTimestamp = null,
            isRestored = isRestored,
            addTracksToPlayerTime = addTracksToPlayerTime(),
            fromCache = fromCache,
            radioSessionId = radioSessionId,
            batchId = batchId,
        )
        Log.d(
            TAG,
            "play START prepared track=${track.id} playId=$playId " +
                "ctx=${source.context ?: source.kind} item=${source.contextItem}",
        )
        return obj
    }

    /**
     * Собирает отчёт END о завершении/пропуске прослушивания.
     *
     * [totalPlayedSeconds] — сколько реально играло (без пауз и перемоток),
     * [endPositionSeconds] — позиция на момент завершения. Для волны, как и в
     * десктопном клиенте, обе величины совпадают.
     */
    fun buildPlayEnd(
        playId: String,
        track: Track,
        source: QueueSource,
        startTimestamp: String?,
        totalPlayedSeconds: Double,
        endPositionSeconds: Double,
        changeReason: String,
        maxPlayerStage: String = "play",
        seek: Boolean = false,
        pause: Boolean = false,
        isRepeated: Boolean = false,
        isRestored: Boolean = false,
        radioSessionId: String? = null,
        batchId: String? = null,
        trackLengthSeconds: Double? = null,
        fromCache: Boolean = false,
    ): JSONObject {
        val lengthSec = trackLengthSeconds ?: trackLengthSeconds(track)
        // Десктоп округляет значения, близкие к длине трека, до полной длины.
        var total = totalPlayedSeconds.coerceIn(0.0, lengthSec)
        var end = endPositionSeconds.coerceIn(0.0, lengthSec)
        if (kotlin.math.abs(lengthSec - total) < 0.5) total = lengthSec
        if (kotlin.math.abs(lengthSec - end) < 0.5) end = lengthSec
        if (source.kind == QueueKind.WAVE) end = total
        val now = java.time.Instant.now().toString()
        val obj = buildPlayObject(
            playId = playId,
            track = track,
            source = source,
            timestamp = now,
            totalPlayedSeconds = total,
            endPositionSeconds = end,
            trackLengthSeconds = lengthSec,
            changeReason = changeReason,
            maxPlayerStage = maxPlayerStage,
            seek = seek,
            pause = pause,
            isRepeated = isRepeated,
            startTimestamp = startTimestamp,
            isRestored = isRestored,
            addTracksToPlayerTime = "",
            fromCache = fromCache,
            radioSessionId = radioSessionId,
            batchId = batchId,
        )
        Log.d(
            TAG,
            "play END prepared track=${track.id} playId=$playId " +
                "played=${"%.1f".format(total)} end=${"%.1f".format(end)} " +
                "reason=$changeReason ctx=${source.context ?: source.kind}",
        )
        return obj
    }

    private fun trackLengthSeconds(track: Track): Double =
        (track.durationMs / 1000.0).coerceAtLeast(1.0)

    /** Формат `addTracksToPlayerTime` десктопного клиента: случайное число-время. */
    private fun addTracksToPlayerTime(): String {
        val salt = kotlin.math.abs(java.util.Random().nextLong())
            .toString().take(13)
        return "$salt-${System.currentTimeMillis() / 1000}"
    }

    private fun buildPlayObject(
        playId: String,
        track: Track,
        source: QueueSource,
        timestamp: String,
        totalPlayedSeconds: Double,
        endPositionSeconds: Double,
        trackLengthSeconds: Double,
        changeReason: String?,
        maxPlayerStage: String?,
        seek: Boolean,
        pause: Boolean,
        isRepeated: Boolean,
        startTimestamp: String?,
        isRestored: Boolean,
        addTracksToPlayerTime: String,
        fromCache: Boolean,
        radioSessionId: String?,
        batchId: String?,
    ): JSONObject {
        val context = source.context ?: playContext(source)
        val rawContextItem = source.contextItem
            ?: when (context) {
                "playlist" -> source.playlistId
                "album" -> source.albumId?.toString()
                else -> null
            }
        // Плейлист/альбом/исполнитель без идентификатора сервер может
        // отклонить: такой трек безопаснее отправить как ordinary play.
        val contextItem = rawContextItem
        val safeContext = if (contextItem == null &&
            context in setOf("playlist", "album", "artist", "radio")
        ) {
            "other"
        } else {
            context
        }
        val obj = JSONObject()
            .put("playId", playId)
            .put("from", source.from ?: playFrom(source))
            .put("totalPlayedSeconds", totalPlayedSeconds)
            .put("endPositionSeconds", endPositionSeconds)
            .put("trackLengthSeconds", trackLengthSeconds)
            .put("timestamp", timestamp)
            .put("context", safeContext)
            .put("addTracksToPlayerTime", addTracksToPlayerTime)
            .put("fromCache", fromCache)
            .put("isRestored", isRestored)
            .put("audioAuto", "none")
            .put("audioOutputName", "Динамики")
            .put("audioOutputType", "Speaker")
            .put("trackId", track.id.toString())
            .put("seek", seek)
            .put("pause", pause)
            .put("isRepeated", isRepeated)
            .put("isLivePlayableIndex", false)
        val albumId = source.albumId ?: track.albumId
        if (albumId != null) obj.put("albumId", albumId.toString())
        if (contextItem != null) obj.put("contextItem", contextItem)
        if (source.playlistId != null) obj.put("playlistId", source.playlistId)
        if (startTimestamp != null) obj.put("startTimestamp", startTimestamp)
        if (maxPlayerStage != null) obj.put("maxPlayerStage", maxPlayerStage)
        if (changeReason != null) obj.put("changeReason", changeReason)
        if (radioSessionId != null) obj.put("radioSessionId", radioSessionId)
        if (batchId != null) obj.put("batchId", batchId)
        return obj
    }

    private fun playContext(source: QueueSource): String = when (source.kind) {
        QueueKind.WAVE -> "radio"
        QueueKind.PLAYLIST, QueueKind.LIKED -> "playlist"
        QueueKind.SEARCH -> "search"
        QueueKind.ALBUM -> "album"
        QueueKind.ARTIST -> "artist"
        else -> "other"
    }

    private fun playFrom(source: QueueSource): String = when (source.kind) {
        QueueKind.WAVE -> "desktop-sidebar-radio-default"
        QueueKind.PLAYLIST, QueueKind.LIKED -> "desktop-playlist-playlist-default"
        QueueKind.SEARCH -> "desktop-search-search-default"
        QueueKind.ALBUM -> "desktop-album-album-default"
        QueueKind.ARTIST -> "desktop-artist-artist-default"
        QueueKind.DOWNLOADED -> "desktop-downloaded-default"
        else -> "desktop-playlist-playlist-default"
    }

    /**
     * Отправляет один отчёт `/plays` с десктопными заголовками.
     *
     * Возвращает [PlaySendResult], чтобы очередь понимала, стоит ли повторять
     * отправку: сетевые сбои и 5xx — повторяем, 4xx — окончательный отказ.
     */
    suspend fun sendPlayPayload(payload: JSONObject): PlaySendResult =
        withContext(Dispatchers.IO) {
            val now = java.time.Instant.now().toString()
            val body = JSONObject().put("plays", JSONArray().put(payload)).toString()
            val url = "$baseUrl/plays?clientNow=${now.urlEncode()}"
            WaveTrace.log("PLAY REQ", body)
            val request = request(url).apply {
                header("Origin", "music-application://desktop")
                header("User-Agent", DESKTOP_USER_AGENT)
                header("x-yandex-music-client", DESKTOP_PLAYS_CLIENT)
                header("x-yandex-music-without-invocation-info", "1")
                header("x-request-id", java.util.UUID.randomUUID().toString())
                post(body.toRequestBody(jsonMediaType))
            }.build()
            try {
                Http.client.newCall(request).execute().use { response ->
                    val text = response.body?.string() ?: ""
                    WaveTrace.log("PLAY RESP", "HTTP ${response.code} ${WaveTrace.truncate(text, 1500)}")
                    when {
                        response.isSuccessful -> {
                            onConnectionAlive?.invoke()
                            PlaySendResult.SENT
                        }
                        response.code in 400..499 -> {
                            // Сеть работает, но сервер отверг сам отчёт.
                            onConnectionAlive?.invoke()
                            Log.w(
                                TAG,
                                "plays rejected HTTP ${response.code}: ${text.take(300)}",
                            )
                            PlaySendResult.REJECTED
                        }
                        else -> {
                            onConnectionLost?.invoke()
                            Log.w(
                                TAG,
                                "plays temporary error HTTP ${response.code}: ${text.take(200)}",
                            )
                            PlaySendResult.RETRY
                        }
                    }
                }
            } catch (error: IOException) {
                WaveTrace.log("PLAY ERR", "IOException: ${error.message}")
                onConnectionLost?.invoke()
                Log.w(TAG, "plays send failed: ${error.message}")
                PlaySendResult.RETRY
            }
        }

    suspend fun likeTrack(trackId: String, uid: Long): Boolean =
        post(
            "/users/$uid/likes/tracks/add",
            form = mapOf("track-id" to trackId),
            trace = "likes/add:$trackId",
        ) != null

    suspend fun unlikeTrack(trackId: String, uid: Long): Boolean =
        post(
            "/users/$uid/likes/tracks/remove",
            form = mapOf("track-ids" to trackId),
            trace = "likes/remove:$trackId",
        ) != null

    /**
     * Дизлайк трека.
     *
     * Официальный API принимает пакетный вариант `add-multiple` с параметром
     * `track-ids`. Старый одиночный `add?track-id=...` оставлен запасным путём
     * на случай, если сервер снова поменяет маршрут.
     */
    suspend fun dislikeTrack(trackId: String, uid: Long): Boolean {
        val multiple = post(
            "/users/$uid/dislikes/tracks/add-multiple",
            form = mapOf("track-ids" to trackId),
            trace = "dislikes/add:$trackId",
        )
        if (multiple != null) return true
        return post(
            "/users/$uid/dislikes/tracks/add",
            form = mapOf("track-id" to trackId),
            trace = "dislikes/add-fallback:$trackId",
        ) != null
    }

    /** Снимает дизлайк трека. */
    suspend fun undislikeTrack(trackId: String, uid: Long): Boolean {
        val multiple = post(
            "/users/$uid/dislikes/tracks/remove",
            form = mapOf("track-ids" to trackId),
            trace = "dislikes/remove:$trackId",
        )
        if (multiple != null) return true
        return post(
            "/users/$uid/dislikes/tracks/remove",
            params = mapOf("track-id" to trackId),
            trace = "dislikes/remove-fallback:$trackId",
        ) != null
    }

    /**
     * Идентификаторы дизлайкнутых треков.
     *
     * Ответ, как и у лайков: `{"library":{"tracks":[{"id":"123","albumId":"456"}]}}`.
     * Параметр `if_modified_since_revision=0` просит сервер отдать весь список.
     */
    suspend fun dislikedTrackIds(uid: Long): List<String> = withContext(Dispatchers.IO) {
        val result = get(
            "/users/$uid/dislikes/tracks",
            mapOf("if_modified_since_revision" to "0"),
        ) ?: return@withContext emptyList()
        val array = result.optJSONObject("library")?.optJSONArray("tracks")
            ?: return@withContext emptyList()
        (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            item.optTrackId("id")
        }
    }

    /** Все id дизлайкнутых треков (сервер отдаёт список целиком). */
    suspend fun allDislikedTrackIds(uid: Long): List<String> = dislikedTrackIds(uid)

    /** Полные треки «Мои дизлайки» по конкретным ID. */
    suspend fun dislikedTracksByIds(uid: Long, ids: List<String>): List<Track> {
        if (ids.isEmpty()) return emptyList()
        val byId = mutableMapOf<String, Track>()
        ids.chunked(50).forEach { chunk ->
            runCatching { tracks(chunk) }.getOrDefault(emptyList()).forEach { byId[it.id] = it }
        }
        return ids.mapNotNull { byId[it] }
    }

    /**
     * Идентификаторы лайкнутых треков с пагинацией.
     *
     * Ответ: `{"result":{"library":{"tracks":[{"id":"123","albumId":"456"}]}}}`.
     * Раньше код читал `result.value` и всегда получал пустой список — из-за
     * этого иконка лайка не загоралась.
     */
    suspend fun likedTrackIds(uid: Long, offset: Int = 0, limit: Int = 50): List<String> = withContext(Dispatchers.IO) {
        val result = get("/users/$uid/likes/tracks", mapOf("offset" to offset.toString(), "limit" to limit.toString())) ?: return@withContext emptyList()
        val array = result.optJSONObject("library")?.optJSONArray("tracks") ?: return@withContext emptyList()
        (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            item.optTrackId("id")
        }
    }

    /**
     * Все id лайкнутых треков.
     *
     * Сервер может игнорировать offset или ограничивать limit, поэтому идём
     * страницами и останавливаемся, когда страница пустая или перестала
     * добавлять новые id. Это защищает от бесконечного повтора первой страницы.
     */
    suspend fun allLikedTrackIds(uid: Long, pageSize: Int = 100): List<String> {
        val all = LinkedHashSet<String>()
        var offset = 0
        repeat(200) {
            val page = likedTrackIds(uid, offset, pageSize)
            if (page.isEmpty()) return all.toList()
            val before = all.size
            all.addAll(page)
            if (all.size == before) return all.toList()
            offset += page.size
        }
        return all.toList()
    }

    /** Полные треки «Мне нравится» (через /tracks небольшими чанками). */
    suspend fun likedTracks(uid: Long, limit: Int = 300): List<Track> {
        val ids = allLikedTrackIds(uid).take(limit)
        if (ids.isEmpty()) return emptyList()
        val byId = mutableMapOf<String, Track>()
        // Чанки по 50 — иначе URL /tracks?id=... становится слишком длинным и API возвращает ошибку.
        ids.chunked(50).forEach { chunk ->
            runCatching { tracks(chunk) }.getOrDefault(emptyList()).forEach { byId[it.id] = it }
        }
        return ids.mapNotNull { byId[it] }
    }

    /** Полные треки «Мне нравится» по конкретным ID (для постраничной загрузки). */
    suspend fun likedTracksByIds(uid: Long, ids: List<String>): List<Track> {
        if (ids.isEmpty()) return emptyList()
        val byId = mutableMapOf<String, Track>()
        ids.chunked(50).forEach { chunk ->
            runCatching { tracks(chunk) }.getOrDefault(emptyList()).forEach { byId[it.id] = it }
        }
        return ids.mapNotNull { byId[it] }
    }

    suspend fun downloadInfo(trackId: String): List<DownloadInfo> {
        val result = get("/tracks/$trackId/download-info") ?: return emptyList()
        val array = JSONArray(result.optString("value"))
        return (0 until array.length()).mapNotNull { index ->
            decode(array.getJSONObject(index), DownloadInfo.serializer())
        }
    }

    /**
     * Прямая ссылка на файл через `get-file-info`.
     *
     * Важно: ответ обёрнут в `result.downloadInfo` (а не лежит в корне).
     * Именно из-за этого раньше поток не запускался и не было звука.
     */
    suspend fun getFileInfoUrls(
        trackId: String,
        quality: String = "hq",
        codec: String = "mp3",
        isUgc: Boolean = trackId.toLongOrNull() == null,
    ): List<String> = withContext(Dispatchers.IO) {
        // UGC-треки с числовым id тоже должны идти через новый эндпоинт:
        // старый get-file-info их не отдаёт.
        if (isUgc) {
            return@withContext ugcFileInfoUrls(trackId, quality)
        }
        val timestamp = System.currentTimeMillis() / 1000
        val message = "$timestamp$trackId$quality$codec$TRANSPORT"
        val sign = hmacBase64(message, STREAM_SIGN_KEY)
        val url = "https://api.music.yandex.net/get-file-info?" +
            "trackId=$trackId&ts=$timestamp&quality=$quality&codecs=$codec" +
            "&transports=$TRANSPORT&sign=${sign.urlEncode()}"
        try {
            Http.client.newCall(
                request(url)
                    .header("x-yandex-music-without-invocation-info", "1")
                    .build(),
            ).execute().use { response ->
                if (!response.isSuccessful) return@withContext emptyList()
                val body = response.body?.string() ?: return@withContext emptyList()
                streamUrlsFromJson(JSONObject(body))
            }
        } catch (error: IOException) {
            emptyList()
        }
    }

    /** Скачивает байты по произвольному URL (например, обложка трека для галереи). */
    suspend fun downloadBytes(url: String): ByteArray? = withContext(Dispatchers.IO) {
        try {
            Http.client.newCall(request(url).build()).execute().use { response ->
                if (!response.isSuccessful) return@use null
                response.body?.bytes()
            }
        } catch (e: IOException) {
            null
        }
    }

    /**
     * Поток UGC-трека (UUID) через новый эндпоинт `resources/v2/file-info`.
     *
     * Подпись считается от ts + trackId + quality + всех codecs + transports
     * без разделителей. Ответ плоский: `{trackId, quality, codec, ..., urls}`.
     * Транспорт только `raw`: `encraw` отдаёт зашифрованные ссылки с ключом.
     */
    private suspend fun ugcFileInfoUrls(trackId: String, quality: String): List<String> {
        // Не у каждого UGC-трека есть запрошенное качество (например, у
        // пользовательской загрузки может не быть lossless/hq). Пробуем
        // ступени качества по убыванию, чтобы не пропускать трек из-за 404.
        for (candidate in ugcQualityFallbacks(quality)) {
            val urls = requestUgcFileInfo(trackId, candidate)
            // null — сеть не ответила даже после ретраев: другие качества
            // пробовать бессмысленно и долго.
            if (urls == null) return emptyList()
            if (urls.isNotEmpty()) {
                Log.d(TAG, "UGC file-info track=$trackId quality=$candidate urls=${urls.size}")
                return urls
            }
            Log.d(TAG, "UGC file-info track=$trackId quality=$candidate empty")
        }
        return emptyList()
    }

    /**
     * Один запрос к `resources/v2/file-info` с ретраями.
     *
     * Возвращает список URL, пустой список при ответе 4xx/пустом ответе
     * (можно пробовать другое качество) и null при сетевой ошибке.
     */
    private suspend fun requestUgcFileInfo(trackId: String, quality: String): List<String>? {
        val timestamp = System.currentTimeMillis() / 1000
        val codecs = UGC_CODECS
        val transports = listOf(TRANSPORT)
        val message = buildString {
            append(timestamp).append(trackId).append(quality)
            codecs.forEach { append(it) }
            transports.forEach { append(it) }
        }
        val sign = hmacBase64(message, STREAM_SIGN_KEY)
        val url = "https://api.music.yandex.net/resources/v2/file-info?" +
            "ts=$timestamp&trackId=${trackId.urlEncode()}&quality=${quality.urlEncode()}" +
            "&codecs=${codecs.joinToString(",").urlEncode()}" +
            "&transports=${transports.joinToString(",").urlEncode()}" +
            "&sign=${sign.urlEncode()}"
        return try {
            retry("UGC file-info $quality", attempts = 3) {
                Http.client.newCall(
                    request(url)
                        .header("x-yandex-music-without-invocation-info", "1")
                        .build(),
                ).execute().use { response ->
                    val body = response.body?.string() ?: ""
                    if (!response.isSuccessful) {
                        val message = "HTTP ${response.code} on UGC file-info q=$quality"
                        Log.w(TAG, "$message: ${body.take(200)}")
                        if (response.code in 400..499) throw HttpError(response.code, message)
                        throw IOException(message)
                    }
                    if (body.isBlank()) return@retry emptyList()
                    streamUrlsFromJson(JSONObject(body))
                }
            }
        } catch (error: HttpError) {
            emptyList()
        } catch (error: IOException) {
            Log.w(TAG, "UGC file-info network error q=$quality: ${error.message}")
            null
        }
    }

    private fun ugcQualityFallbacks(quality: String): List<String> = when (quality.lowercase()) {
        "lossless" -> listOf("lossless", "hq", "high", "normal")
        "hq" -> listOf("hq", "high", "normal")
        "high" -> listOf("high", "hq", "normal")
        "normal" -> listOf("normal", "high", "hq", "lossless")
        else -> listOf("hq", "high", "normal")
    }

    private fun streamUrlsFromJson(root: JSONObject): List<String> {
        val containers = mutableListOf<JSONObject>()
        root.optJSONObject("result")?.let { result ->
            result.optJSONObject("downloadInfo")?.let { containers += it }
            containers += result
        }
        root.optJSONObject("downloadInfo")?.let { containers += it }
        containers += root
        for (container in containers) {
            container.optJSONArray("urls")?.let { urls ->
                val list = (0 until urls.length())
                    .map { urls.optString(it) }
                    .filter { it.startsWith("http") }
                if (list.isNotEmpty()) return list
            }
            container.optString("url").takeIf { it.startsWith("http") }?.let {
                return listOf(it)
            }
        }
        return emptyList()
    }

    suspend fun streamUrl(
        trackId: String,
        quality: String = "hq",
        codec: String = "mp3",
        isUgc: Boolean = trackId.toLongOrNull() == null,
    ): String? = getFileInfoUrls(trackId, quality, codec, isUgc).firstOrNull()

    /**
     * Резервный путь: XML из download-info.
     * В XML тег называется `ts` (не `timestamp`), а `path` уже содержит `s`.
     */
    suspend fun directLink(downloadInfoUrl: String, codec: String): String? = withContext(Dispatchers.IO) {
        val xml = retry("download-info xml") {
            Http.downloadClient.newCall(request(downloadInfoUrl).build()).execute().use { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code} on download-info")
                response.body?.string() ?: ""
            }
        } ?: return@withContext null

        runCatching {
            val factory = javax.xml.parsers.DocumentBuilderFactory.newInstance()
            val document = factory.newDocumentBuilder().parse(xml.byteInputStream())
            document.documentElement.normalize()
            fun value(vararg tags: String): String? {
                for (tag in tags) {
                    val nodes = document.getElementsByTagName(tag)
                    if (nodes.length > 0) {
                        val text = nodes.item(0).textContent?.trim()
                        if (!text.isNullOrBlank()) return text
                    }
                }
                return null
            }
            val host = value("host") ?: return@runCatching null
            val path = value("path") ?: return@runCatching null
            val ts = value("ts", "timestamp") ?: return@runCatching null
            // path начинается с "/" и уже содержит секрет.
            "https://$host/get-$codec/$ts$path"
        }.getOrNull()
    }

    // ── Поиск ─────────────────────────────────────────────────────────

    /** Поиск треков, исполнителей и альбомов одним запросом. */
    suspend fun searchBundle(text: String): SearchBundle? {
        val result = get(
            "/search",
            mapOf(
                "text" to text,
                "type" to "all",
                "page" to "0",
                "nocorrect" to "false",
                "playlist-in-best" to "true",
            ),
        ) ?: return null

        fun <T> section(
            name: String,
            serializer: kotlinx.serialization.KSerializer<T>,
        ): Pair<List<T>, Int> {
            val section = result.optJSONObject(name) ?: return emptyList<T>() to 0
            val total = section.optInt("total", 0)
            val array = section.optJSONArray("results") ?: return emptyList<T>() to total
            val items = (0 until array.length()).mapNotNull { index ->
                decode(array.getJSONObject(index), serializer)
            }
            return items to total
        }

        val (tracks, tracksTotal) = section("tracks", Track.serializer())
        val (artists, artistsTotal) = section("artists", Artist.serializer())
        val (albums, albumsTotal) = section("albums", Album.serializer())
        return SearchBundle(
            tracks = tracks,
            artists = artists,
            albums = albums,
            tracksTotal = tracksTotal,
            artistsTotal = artistsTotal,
            albumsTotal = albumsTotal,
        )
    }

    suspend fun suggest(text: String): SuggestResponse? {
        val result = get("/search/suggest", mapOf("text" to text)) ?: return null
        return decode(result, SuggestResponse.serializer())
    }

    // ── Исполнители и альбомы ─────────────────────────────────────────

    /**
     * Одна страница треков исполнителя. Страницы грузятся по мере просмотра,
     * чтобы у артистов с сотнями треков страница открывалась быстро.
     */
    suspend fun artistTracksPage(
        artistId: Long,
        page: Int,
        pageSize: Int = 50,
    ): ArtistTracksSlice? {
        val result = get(
            "/artists/$artistId/tracks",
            mapOf("page" to page.toString(), "page-size" to pageSize.toString()),
        ) ?: return null
        val array = result.optJSONArray("tracks") ?: return null
        val fetched = (0 until array.length()).mapNotNull { index ->
            decode(array.getJSONObject(index), Track.serializer())
        }
        val total = result.optJSONObject("pager")?.optInt("total", 0) ?: 0
        val hasMore = fetched.size >= pageSize && (total <= 0 || (page + 1) * pageSize < total)
        return ArtistTracksSlice(tracks = fetched, total = total, hasMore = hasMore)
    }

    suspend fun artistInfo(artistId: Long): Artist? {
        val result = get("/artists/$artistId/brief-info") ?: return null
        val artist = result.optJSONObject("artist") ?: return null
        return decode(artist, Artist.serializer())
    }

    /**
     * Вся шапка страницы исполнителя одним запросом brief-info: сам артист,
     * статистика слушателей, популярные треки, альбомы и похожие исполнители.
     */
    suspend fun artistPage(artistId: Long): ArtistPage? {
        val result = get("/artists/$artistId/brief-info") ?: return null
        val artistObj = result.optJSONObject("artist") ?: return null
        val artist = decode(artistObj, Artist.serializer()) ?: return null
        val stats = result.optJSONObject("stats")?.let { decode(it, ArtistStats.serializer()) }
        val popularTracks = result.optJSONArray("tracks")
            ?.let { array -> decodeArray(array) { decode(it, Track.serializer()) } }
            ?: result.optJSONArray("popularTracks")
                ?.let { array -> decodeArray(array) { decode(it, Track.serializer()) } }
            ?: emptyList()
        val albums = result.optJSONArray("albums")
            ?.let { array -> decodeArray(array) { decode(it, Album.serializer()) } }
            ?: emptyList()
        val similar = result.optJSONArray("similarArtists")
            ?.let { array -> decodeArray(array) { decode(it, Artist.serializer()) } }
            ?: emptyList()
        return ArtistPage(
            artist = artist,
            stats = stats,
            popularTracks = popularTracks,
            albums = albums,
            similarArtists = similar,
        )
    }

    /** Счётчики блока «Знакомое нам»: сколько треков в волне и в коллекции. */
    suspend fun artistFamiliarInfo(artistId: Long): ArtistFamiliarInfo? {
        val result = get(
            "/artists/$artistId/familiar-you/info",
            mapOf("withWaveInfo" to "true", "withCollectionInfo" to "true"),
        ) ?: return null
        val wave = result.optJSONObject("wave")
        val collection = result.optJSONObject("collection")
        return ArtistFamiliarInfo(
            waveTracks = wave?.optInt("trackCount", 0) ?: 0,
            collectionTracks = collection?.optInt("trackCount", 0) ?: 0,
            collectionAlbums = collection?.optInt("albumCount", 0) ?: 0,
        )
    }

    /** Треки и альбомы блока «Знакомое нам» (волна + коллекция). */
    suspend fun artistFamiliar(artistId: Long): ArtistFamiliar? {
        val result = get(
            "/artists/$artistId/familiar-you",
            mapOf(
                "waveTracksLimit" to "100",
                "collectionTracksLimit" to "100",
                "collectionAlbumsLimit" to "20",
            ),
        ) ?: return null
        val wave = result.optJSONObject("wave")
        val collection = result.optJSONObject("collection")
        val waveTracks = wave?.optJSONArray("tracks")
            ?.let { array -> decodeArray(array) { decode(it, Track.serializer()) } }
            ?: emptyList()
        val collectionTracks = collection?.optJSONArray("tracks")
            ?.let { array -> decodeArray(array) { decode(it, Track.serializer()) } }
            ?: emptyList()
        val collectionAlbums = collection?.optJSONArray("albums")
            ?.let { array -> decodeArray(array) { decode(it, Album.serializer()) } }
            ?: emptyList()
        return ArtistFamiliar(
            waveTracks = waveTracks,
            collectionTracks = collectionTracks,
            collectionAlbums = collectionAlbums,
        )
    }

    /** Похожие исполнители (запасной эндпоинт, если их нет в brief-info). */
    suspend fun similarArtists(artistId: Long): List<Artist> {
        val result = get("/artists/$artistId/blocks/similar-artists") ?: return emptyList()
        val items = result.optJSONArray("items") ?: return emptyList()
        return buildList {
            for (index in 0 until items.length()) {
                val item = items.optJSONObject(index) ?: continue
                val artist = item.optJSONObject("data")?.optJSONObject("artist") ?: continue
                decode(artist, Artist.serializer())?.let { add(it) }
            }
        }
    }

    suspend fun albumWithTracks(albumId: Long): AlbumWithTracks? {
        Log.d(TAG, "albumWithTracks(albumId=$albumId) start")
        val result = get("/albums/$albumId/with-tracks") ?: return null
        val album = decode(result, Album.serializer()) ?: return null
        val volumes = result.optJSONArray("volumes") ?: JSONArray()
        val tracks = mutableListOf<Track>()
        for (volumeIndex in 0 until volumes.length()) {
            val volume = volumes.optJSONArray(volumeIndex) ?: continue
            for (trackIndex in 0 until volume.length()) {
                decode(volume.getJSONObject(trackIndex), Track.serializer())?.let { tracks += it }
            }
        }
        Log.d(TAG, "albumWithTracks(albumId=$albumId) title=${album.title} tracks=${tracks.size}")
        return AlbumWithTracks(album, tracks)
    }

    // ── Тексты песен ──────────────────────────────────────────────────

    suspend fun lyricsInfo(trackId: String): LyricsInfo? {
        // Подпись зависит от платформы клиента; неверный ключ сервер отклоняет
        // с HTTP 400. Пробуем актуальные ключи по очереди с одной меткой времени.
        val timestamp = System.currentTimeMillis() / 1000
        var result: JSONObject? = null
        for (key in SignRequest.KEYS) {
            val sign = SignRequest.forTrack(trackId, timestamp, key)
            result = get(
                "/tracks/$trackId/lyrics",
                mapOf("format" to "LRC", "timeStamp" to sign.timestamp.toString(), "sign" to sign.value),
            )
            if (result != null) break
        }
        if (result == null) return null
        // Яндекс отдаёт camelCase (downloadUrl, lyricId); на всякий случай
        // поддерживаем и snake_case, чтобы текст не терялся из-за формата.
        val downloadUrl = result.optString("downloadUrl").ifBlank { result.optString("download_url") }
        if (downloadUrl.isBlank()) return null
        val writersArray = result.optJSONArray("writers")
        val writers = if (writersArray != null) {
            buildList {
                for (i in 0 until writersArray.length()) {
                    writersArray.optString(i).takeIf { it.isNotBlank() }?.let { add(it) }
                }
            }
        } else {
            emptyList()
        }
        // Правообладатель текста: {"id":560,"name":"MUSIXMATCH","prettyName":"Musixmatch"}.
        val majorObj = result.optJSONObject("major")
        val major = majorObj?.let { obj ->
            obj.optString("prettyName").ifBlank { obj.optString("name") }.ifBlank { null }
        }
        return LyricsInfo(
            lyricId = result.optLong("lyricId", result.optLong("lyric_id", 0L)),
            downloadUrl = downloadUrl,
            externalLyricId = result.optString("externalLyricId")
                .ifBlank { result.optString("external_lyric_id") }
                .ifBlank { null },
            writers = writers,
            major = major,
        )
    }

    suspend fun lyricsText(url: String): String? = withContext(Dispatchers.IO) {
        retry("lyrics download") {
            // Ссылка на текст уже подписана (S3 presigned URL): не шлём OAuth и
            // заголовки клиента Яндекса, только обычный запрос.
            val fileRequest = Request.Builder()
                .url(url)
                .header("Accept", "*/*")
                .build()
            Http.downloadClient.newCall(fileRequest).execute().use { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code} on lyrics")
                response.body?.string()
            }
        }
    }

    // ── Коллекция (landing) ────────────────────────────────────────────

    /** Вкладки и блоки страницы коллекции (/landing/skeleton/main). */
    suspend fun landingMain(): List<LandingTab> = landingTabs("/landing/skeleton/main")

    /** Вкладки и блоки страницы поиска (/landing/skeleton/Search): «Популярное» и «История». */
    suspend fun landingSearch(): List<LandingTab> = landingTabs("/landing/skeleton/Search")

    private suspend fun landingTabs(path: String): List<LandingTab> {
        val result = get(path, params = mapOf("showWizard" to "false")) ?: return emptyList()
        val tabs = result.optJSONArray("blocks").objectList()
            .firstOrNull { it.optString("type") == "TABS" }
            ?.optJSONObject("data")
            ?.optJSONArray("tabs")
            .objectList()
        return tabs.mapNotNull { tab ->
            val id = tab.optString("id").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val blocks = tab.optJSONArray("blocks").objectList().mapNotNull { block ->
                val data = block.optJSONObject("data") ?: JSONObject()
                LandingBlockRef(
                    id = block.optString("id"),
                    type = block.optString("type"),
                    title = data.optString("title"),
                    description = data.optStringOrNull("description"),
                    sourceUri = data.optJSONObject("source")?.optStringOrNull("uri"),
                    playlistType = data.optStringOrNull("playlistType"),
                )
            }
            LandingTab(id = id, title = tab.optString("title"), blocks = blocks)
        }
    }

    /** История поиска (/landing-blocks/history): последние прослушанные/найденные треки. */
    suspend fun landingHistory(): List<Track> {
        val payload = get("/landing-blocks/history") ?: return emptyList()
        return payload.optJSONArray("items").objectList().mapNotNull { item ->
            val data = item.optJSONObject("data") ?: return@mapNotNull null
            val obj = data.optJSONObject("track") ?: data
            decode(obj, Track.serializer()) ?: lenientTrack(obj)
        }.distinctBy { it.id }
    }

    /** Загружает поддерживаемые блоки коллекции (не более 6 запросов одновременно). */
    suspend fun landingSections(refs: List<LandingBlockRef>): List<LandingSection> {
        val useful = refs.filter { ref ->
            !ref.sourceUri.isNullOrBlank() && ref.type !in IGNORED_LANDING_TYPES
        }
        if (useful.isEmpty()) return emptyList()
        val sections = ArrayList<LandingSection>(useful.size)
        for (chunk in useful.chunked(6)) {
            val loaded = coroutineScope {
                chunk.map { ref ->
                    async {
                        runCatching { landingSection(ref) }.getOrNull()
                    }
                }.awaitAll()
            }
            loaded.filterNotNull().let(sections::addAll)
        }
        return sections
    }

    /** Категория «Новые релизы»: полная лента альбомов (до 100 штук). */
    suspend fun landingNewReleases(): LandingSection? {
        val payload = get(
            "/landing/block/NEWRELEASES/entities",
            params = mapOf("page" to "0", "pageSize" to "100"),
        ) ?: return null
        val cards = payload.optJSONArray("items").objectList().mapNotNull { item ->
            val data = item.optJSONObject("data") ?: item
            parseLandingAlbumCard(data.optJSONObject("album"), data.optJSONArray("artists"))
        }
        if (cards.isEmpty()) return null
        return LandingSection(
            id = LandingCategory.NEW_RELEASES,
            type = "NEW_RELEASES",
            title = payload.optString("title").ifBlank { "Новые релизы" },
            style = LandingSectionStyle.GRID,
            cards = cards,
        )
    }

    /** Категория «В стиле {авторы}»: группы по артистам с альбомами. */
    suspend fun landingInStyle(): LandingSection? {
        val payload = get("/landing-blocks/in-style") ?: return null
        val groups = parseLandingInStyle(payload)
        if (groups.isEmpty()) return null
        return LandingSection(
            id = LandingCategory.IN_STYLE,
            type = "IN_STYLE",
            title = "В стиле",
            style = LandingSectionStyle.IN_STYLE,
            groups = groups,
        )
    }

    /** Категория «Премьера»: плейлист новых треков для пользователя. */
    suspend fun landingPremiere(): LandingSection? {
        val payload = get("/landing/block/premiere/smart-open-playlist/RECENT_TRACKS") ?: return null
        val ref = LandingBlockRef(
            id = LandingCategory.PREMIERE,
            type = "SMART_OPEN_PLAYLIST",
            title = "Премьера",
            description = "Лучшие новые треки для вас",
        )
        return parseLandingPlaylistSection(ref, payload)
    }

    /** Категория «Настроили для вас»: персональные плейлисты. */
    suspend fun landingPersonalPlaylists(): LandingSection? {
        val payload = get("/landing-blocks/personal-playlists") ?: return null
        val cards = parseLandingCardItems(payload.optJSONArray("items"))
        if (cards.isEmpty()) return null
        return LandingSection(
            id = LandingCategory.PERSONAL,
            type = "PERSONAL_PLAYLISTS",
            title = "Настроили для вас",
            cards = cards,
        )
    }

    private suspend fun landingSection(ref: LandingBlockRef): LandingSection? {
        val uri = ref.sourceUri?.takeIf { it.isNotBlank() } ?: return null
        val payload = get(uri) ?: return null
        return parseLandingSection(ref, payload)
    }

    private fun parseLandingSection(ref: LandingBlockRef, payload: JSONObject): LandingSection? {
        val title = ref.title.ifBlank { payload.optString("title") }
        val description = ref.description ?: payload.optStringOrNull("description")
        return when (ref.type) {
            "NEW_RELEASES", "EDITORIAL_NEW_RELEASES" -> {
                val cards = parseLandingNewReleases(payload.optJSONArray("newReleases"))
                if (cards.isEmpty()) null else LandingSection(
                    id = ref.id,
                    type = ref.type,
                    title = title,
                    description = description,
                    cards = cards,
                )
            }
            "IN_STYLE" -> {
                val groups = parseLandingInStyle(payload)
                if (groups.isEmpty()) null else LandingSection(
                    id = ref.id,
                    type = ref.type,
                    title = title.ifBlank { "В стиле" },
                    description = description,
                    style = LandingSectionStyle.IN_STYLE,
                    groups = groups,
                )
            }
            "SMART_OPEN_PLAYLIST", "OPEN_PLAYLIST" -> parseLandingPlaylistSection(ref, payload)
            "ALBUM_PROMO", "SIMPLE_ALBUM_PROMO" -> {
                val cards = payload.optJSONArray("albumBanners").objectList().mapNotNull { banner ->
                    parseLandingAlbumCard(banner.optJSONObject("album"), banner.optJSONArray("artists"))
                }
                if (cards.isEmpty()) null else LandingSection(
                    id = ref.id,
                    type = ref.type,
                    title = title,
                    description = description,
                    cards = cards,
                )
            }
            "RECOMMENDED_PLAYLISTS", "PERSONAL_PLAYLISTS" -> {
                val cards = parseLandingCardItems(payload.optJSONArray("items"))
                if (cards.isEmpty()) null else LandingSection(
                    id = ref.id,
                    type = ref.type,
                    title = title,
                    description = description,
                    cards = cards,
                )
            }
            "CHART_TRACKS" -> {
                // У чарта треки лежат внутри объекта chart, а не в корне ответа.
                val chartTracks = payload.optJSONArray("tracks")
                    ?: payload.optJSONObject("chart")?.optJSONArray("tracks")
                val tracks = parseLandingTracks(chartTracks)
                if (tracks.isEmpty()) null else LandingSection(
                    id = ref.id,
                    type = ref.type,
                    title = title,
                    description = description,
                    style = LandingSectionStyle.TRACKS,
                    tracks = tracks,
                )
            }
            else -> parseLandingGenericSection(ref, payload, title, description)
        }
    }

    /** Универсальный разбор редакционных подборок: items с playlist/album/artist. */
    private fun parseLandingGenericSection(
        ref: LandingBlockRef,
        payload: JSONObject,
        title: String,
        description: String?,
    ): LandingSection? {
        val cards = ArrayList<LandingCard>()
        cards.addAll(parseLandingCardItems(payload.optJSONArray("items")))
        if (cards.isEmpty()) {
            payload.optJSONArray("playlists").objectList().forEach { obj ->
                parseLandingPlaylistCard(obj)?.let(cards::add)
            }
            payload.optJSONArray("newPlaylists").objectList().forEach { obj ->
                parseLandingPlaylistCard(obj.optJSONObject("playlist") ?: obj)?.let(cards::add)
            }
            payload.optJSONArray("albums").objectList().forEach { obj ->
                parseLandingAlbumCard(obj.optJSONObject("album") ?: obj, obj.optJSONArray("artists"))?.let(cards::add)
            }
            payload.optJSONArray("newReleases").objectList().forEach { obj ->
                parseLandingAlbumCard(obj.optJSONObject("album"), obj.optJSONArray("artists"))?.let(cards::add)
            }
            payload.optJSONArray("artists").objectList().forEach { obj ->
                parseLandingArtistCard(obj.optJSONObject("artist") ?: obj)?.let(cards::add)
            }
        }
        if (cards.isNotEmpty()) {
            return LandingSection(
                id = ref.id,
                type = ref.type,
                title = title,
                description = description,
                cards = cards.distinctBy { "${it.kind}:${it.id}" },
            )
        }
        val tracks = parseLandingTracks(payload.optJSONArray("tracks"))
        if (tracks.isEmpty()) return null
        return LandingSection(
            id = ref.id,
            type = ref.type,
            title = title,
            description = description,
            style = LandingSectionStyle.TRACKS,
            tracks = tracks,
        )
    }

    private fun parseLandingCardItems(items: JSONArray?): List<LandingCard> =
        items.objectList().mapNotNull { item ->
            val data = item.optJSONObject("data") ?: item
            val type = item.optString("type")
            when {
                data.has("playlist") -> parseLandingPlaylistCard(data)
                data.has("album") -> parseLandingAlbumCard(data.optJSONObject("album"), data.optJSONArray("artists"))
                data.has("artist") -> parseLandingArtistCard(data.optJSONObject("artist"))
                type.startsWith("playlist") -> parseLandingPlaylistCard(data)
                type.startsWith("album") || type.startsWith("new_release") ->
                    parseLandingAlbumCard(data, data.optJSONArray("artists"))
                type.startsWith("artist") -> parseLandingArtistCard(data)
                data.has("kind") -> parseLandingPlaylistCard(data)
                data.has("title") && (data.has("cover") || data.has("coverUri")) && data.has("artists") ->
                    parseLandingAlbumCard(data, data.optJSONArray("artists"))
                else -> null
            }
        }.distinctBy { "${it.kind}:${it.id}" }

    private fun parseLandingNewReleases(array: JSONArray?): List<LandingCard> =
        array.objectList().mapNotNull { item ->
            parseLandingAlbumCard(item.optJSONObject("album"), item.optJSONArray("artists"))
                ?: parseLandingAlbumCard(item, item.optJSONArray("artists"))
        }.distinctBy { it.id }

    private fun parseLandingPlaylistSection(ref: LandingBlockRef, payload: JSONObject): LandingSection? {
        val pObj = payload.optJSONObject("playlist") ?: return null
        val uid = pObj.optLong("uid")
        val kind = pObj.optLong("kind")
        val coverUri = payload.optJSONObject("cover")?.optStringOrNull("uri")
            ?: pObj.optJSONObject("cover")?.optStringOrNull("uri")
            ?: pObj.optStringOrNull("ogImage")
        val tracks = parseLandingTracks(payload.optJSONArray("tracks")).distinctBy { it.id }
        if (tracks.isEmpty() && kind == 0L) return null
        val title = pObj.optString("title").ifBlank { ref.title.ifBlank { "Плейлист" } }
        val playlist = Playlist(
            kind = kind,
            uid = uid,
            title = title,
            description = ref.description ?: pObj.optStringOrNull("description"),
            trackCount = tracks.size.takeIf { it > 0 } ?: pObj.optInt("trackCount", 0),
            cover = coverUri?.let { Cover(uri = it) },
        )
        return LandingSection(
            id = ref.id,
            type = ref.type,
            title = ref.title.ifBlank { title },
            description = ref.description ?: pObj.optStringOrNull("description"),
            style = LandingSectionStyle.PLAYLIST,
            tracks = tracks,
            playlist = playlist,
            coverUri = coverUri,
        )
    }

    private fun parseLandingInStyle(payload: JSONObject): List<InStyleGroup> =
        payload.optJSONArray("inStyleTabs").objectList().mapNotNull { tab ->
            val name = tab.optString("title")
            val artist = Artist(
                id = tab.optLong("id"),
                name = name,
                cover = tab.optJSONObject("cover")?.optStringOrNull("uri")?.let { Cover(uri = it) },
            )
            val albums = tab.optJSONArray("items").objectList().mapNotNull { item ->
                parseLandingAlbumCard(item.optJSONObject("album") ?: item, item.optJSONArray("artists"))
            }.distinctBy { it.id }
            if (albums.isEmpty()) return@mapNotNull null
            InStyleGroup(artist = artist, albums = albums)
        }

    private fun parseLandingPlaylistCard(data: JSONObject): LandingCard? {
        val p = data.optJSONObject("playlist") ?: data.takeIf { it.has("kind") } ?: return null
        val kind = p.optLong("kind")
        if (kind == 0L) return null
        val uid = p.optLong("uid")
        val title = p.optString("title")
        val coverUri = p.optJSONObject("cover")?.optStringOrNull("uri")
            ?: p.optStringOrNull("coverUri")
            ?: data.optJSONObject("cover")?.optStringOrNull("uri")
        val desc = data.optStringOrNull("description") ?: p.optStringOrNull("description")
        val trackCount = p.optInt("trackCount", 0).takeIf { it > 0 } ?: data.optInt("trackCount", 0)
        val likes = data.optLong("likesCount", 0)
        val subtitle = desc?.takeIf { it.isNotBlank() } ?: listOfNotNull(
            trackCount.takeIf { it > 0 }?.let { "$it треков" },
            likes.takeIf { it > 0 }?.let { "$it лайков" },
        ).joinToString(" · ")
        val playlist = Playlist(
            kind = kind,
            uid = uid,
            title = title,
            description = desc,
            trackCount = trackCount,
            cover = coverUri?.let { Cover(uri = it) },
        )
        return LandingCard(
            kind = LandingCardKind.PLAYLIST,
            id = "$uid:$kind",
            title = title,
            subtitle = subtitle,
            coverUri = coverUri,
            playlist = playlist,
        )
    }

    private fun parseLandingAlbumCard(albumObj: JSONObject?, artistsArr: JSONArray?): LandingCard? {
        val a = albumObj ?: return null
        val id = a.optLong("id")
        if (id == 0L) return null
        val title = a.optString("title")
        val coverUri = a.optJSONObject("cover")?.optStringOrNull("uri")
            ?: a.optStringOrNull("coverUri")
            ?: a.optStringOrNull("ogImage")
        val artists = parseLandingArtists(artistsArr ?: a.optJSONArray("artists"))
        val year = a.optInt("year", 0).takeIf { it > 0 }
            ?: a.optStringOrNull("releaseDate")?.take(4)?.toIntOrNull()
        val album = Album(
            id = id,
            title = title,
            year = year,
            coverUri = coverUri,
            type = a.optStringOrNull("albumType") ?: a.optStringOrNull("type"),
            trackCount = a.optInt("trackCount", 0),
            artists = artists,
        )
        val subtitle = artists.joinToString(", ") { it.name }.ifBlank { year?.toString().orEmpty() }
        return LandingCard(
            kind = LandingCardKind.ALBUM,
            id = id.toString(),
            title = title,
            subtitle = subtitle,
            coverUri = coverUri,
            album = album,
        )
    }

    private fun parseLandingArtistCard(obj: JSONObject?): LandingCard? {
        val a = obj ?: return null
        val id = a.optLong("id")
        if (id == 0L) return null
        val name = a.optString("name").ifBlank { a.optString("title") }
        val coverUri = a.optJSONObject("cover")?.optStringOrNull("uri")
            ?: a.optStringOrNull("coverUri")
            ?: a.optStringOrNull("ogImage")
        val artist = Artist(id = id, name = name, cover = coverUri?.let { Cover(uri = it) })
        return LandingCard(
            kind = LandingCardKind.ARTIST,
            id = id.toString(),
            title = name,
            subtitle = "Исполнитель",
            coverUri = coverUri,
            artist = artist,
        )
    }

    private fun parseLandingArtists(array: JSONArray?): List<Artist> =
        array.objectList().mapNotNull { obj ->
            val id = obj.optLong("id")
            val name = obj.optString("name").ifBlank { obj.optString("title") }
            if (id == 0L && name.isBlank()) return@mapNotNull null
            val coverUri = obj.optJSONObject("cover")?.optStringOrNull("uri")
                ?: obj.optStringOrNull("coverUri")
                ?: obj.optStringOrNull("ogImage")
            Artist(id = id, name = name, cover = coverUri?.let { Cover(uri = it) })
        }

    private fun parseLandingTracks(array: JSONArray?): List<Track> =
        array.objectList().mapNotNull { item ->
            val obj = item.optJSONObject("track") ?: item
            decode(obj, Track.serializer()) ?: lenientTrack(obj)
        }

    // ── Утилиты ───────────────────────────────────────────────────────

    private fun <T> decode(obj: JSONObject, serializer: kotlinx.serialization.KSerializer<T>): T? =
        runCatching { json.decodeFromString(serializer, obj.toString()) }.getOrNull()

    /** Разбирает JSON-массив, молча пропуская элементы, которые не удалось декодировать. */
    private inline fun <T> decodeArray(array: JSONArray, decode: (JSONObject) -> T?): List<T> =
        buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                decode(item)?.let { add(it) }
            }
        }

    private fun JSONObject.optStringOrNull(key: String): String? =
        if (isNull(key)) null else optString(key).takeIf { it.isNotBlank() }

    /** Число или строка с числом: Яндекс в itemId отдаёт id строкой. */
    private fun JSONObject.optLongOrNull(key: String): Long? {
        if (!has(key) || isNull(key)) return null
        return when (val value = opt(key)) {
            is Number -> value.toLong()
            is String -> value.toLongOrNull()
            else -> null
        }
    }

    /** id трека числом или UUID-строкой; пустые и нулевые значения отбрасываем. */
    private fun JSONObject.optTrackId(key: String): String? {
        if (!has(key) || isNull(key)) return null
        val raw = when (val value = opt(key)) {
            is Number -> value.toLong().toString()
            is String -> value.trim()
            else -> null
        } ?: return null
        if (raw.isBlank() || raw == "0" || raw == "null") return null
        return raw
    }

    private fun JSONArray?.stringList(): List<String> {
        if (this == null) return emptyList()
        return (0 until length()).mapNotNull { index ->
            optString(index).takeIf { it.isNotBlank() }
        }
    }

    private fun JSONArray?.objectList(): List<JSONObject> {
        if (this == null) return emptyList()
        return (0 until length()).mapNotNull { optJSONObject(it) }
    }

    /**
     * Ручной разбор плейлиста без общего исключения на весь ответ.
     *
     * Яндекс иногда присылает треки с нестандартными типами полей (например,
     * у недоступного трека). Строгая десериализация в таком случае возвращает
     * null для всего плейлиста — здесь же проблемный трек просто пропускается.
     */
    private fun lenientPlaylistDetail(
        obj: JSONObject,
        fallbackUid: Long,
        fallbackKind: Long,
    ): PlaylistDetail {
        val items = obj.optJSONArray("tracks").objectList().mapNotNull { item ->
            val trackObj = item.optJSONObject("track")
            val track = trackObj?.let { decode(it, Track.serializer()) ?: lenientTrack(it) }
                ?: return@mapNotNull null
            val id = item.optTrackId("id") ?: track.id
            val albumId = item.optLong("albumId").takeIf { it != 0L } ?: track.albumId
            PlaylistTrackItem(id = id, albumId = albumId, track = track)
        }
        val owner = obj.optJSONObject("owner")?.let { decode(it, PlaylistOwner.serializer()) ?: lenientOwner(it) }
        return PlaylistDetail(
            kind = obj.optLong("kind").takeIf { it != 0L } ?: fallbackKind,
            uid = obj.optLong("uid").takeIf { it != 0L } ?: fallbackUid,
            title = obj.optString("title"),
            description = obj.optStringOrNull("description"),
            trackCount = obj.optInt("trackCount", 0).takeIf { it > 0 } ?: items.size,
            revision = obj.optInt("revision", 0),
            cover = obj.optJSONObject("cover")?.let { decode(it, Cover.serializer()) },
            ogImage = obj.optStringOrNull("ogImage"),
            image = obj.optStringOrNull("image"),
            owner = owner,
            tracks = items,
        )
    }

    private fun lenientPlaylist(obj: JSONObject, fallbackUid: Long): Playlist? {
        val kind = obj.optLong("kind").takeIf { it != 0L } ?: return null
        return Playlist(
            kind = kind,
            uid = obj.optLong("uid").takeIf { it != 0L } ?: fallbackUid,
            title = obj.optString("title"),
            description = obj.optStringOrNull("description"),
            trackCount = obj.optInt("trackCount", 0),
            revision = obj.optInt("revision", 0),
            visibility = obj.optStringOrNull("visibility"),
            owner = obj.optJSONObject("owner")?.let { decode(it, PlaylistOwner.serializer()) ?: lenientOwner(it) },
            cover = obj.optJSONObject("cover")?.let { decode(it, Cover.serializer()) },
            ogImage = obj.optStringOrNull("ogImage"),
            image = obj.optStringOrNull("image"),
            coverWithoutText = obj.optJSONObject("coverWithoutText")?.let { decode(it, Cover.serializer()) },
        )
    }

    private fun lenientOwner(obj: JSONObject): PlaylistOwner = PlaylistOwner(
        uid = obj.optLong("uid"),
        login = obj.optString("login"),
        name = obj.optString("name"),
    )

    /** Минимально достаточный трек: id, название, артисты, альбомы и обложки. */
    private fun lenientTrack(obj: JSONObject): Track? {
        val id = obj.optTrackId("id") ?: return null
        val artists = obj.optJSONArray("artists").objectList().mapNotNull { artist ->
            decode(artist, Artist.serializer()) ?: run {
                val artistId = artist.optLong("id")
                val name = artist.optString("name")
                if (artistId == 0L && name.isBlank()) null else Artist(id = artistId, name = name)
            }
        }
        val albums = obj.optJSONArray("albums").objectList().mapNotNull { album ->
            decode(album, Album.serializer()) ?: run {
                val albumId = album.optLong("id")
                val title = album.optString("title")
                if (albumId == 0L && title.isBlank()) null else Album(
                    id = albumId,
                    title = title,
                    year = album.optInt("year", 0).takeIf { it != 0 },
                    coverUri = album.optStringOrNull("coverUri"),
                    ogImage = album.optStringOrNull("ogImage"),
                    trackCount = album.optInt("trackCount", 0),
                )
            }
        }
        val r128 = obj.optJSONObject("r128")?.let {
            R128(i = it.optDouble("i", 0.0).toFloat(), tp = it.optDouble("tp", 0.0).toFloat())
        }
        return Track(
            id = id,
            title = obj.optString("title"),
            available = obj.optBoolean("available", true),
            durationMs = obj.optLong("durationMs"),
            artists = artists,
            albums = albums,
            coverUri = obj.optStringOrNull("coverUri"),
            ogImage = obj.optStringOrNull("ogImage"),
            trackSource = obj.optStringOrNull("trackSource"),
            error = obj.optStringOrNull("error"),
            r128 = r128,
        )
    }

    companion object {
        private const val DESKTOP_CLIENT = "YandexMusicDesktopAppWindows/5.0.0"
        private const val DESKTOP_PLAYS_CLIENT = "YandexMusicDesktopAppWindows/5.130.1"
        private const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) YandexMusic/5.130.1 Chrome/140.0.7339.133 " +
                "Electron/38.2.2 Safari/537.36"
        private const val TRANSPORT = "raw"

        /** Типы блоков коллекции, которые приложение пока не отображает. */
        private val IGNORED_LANDING_TYPES = setOf(
            "SPECIAL", "DYNAMIC_BANNER", "MIXES_MUSIC", "DONATIONS",
            "CONCERTS_PERSONAL", "CONCERTS_TOP", "NEUROMUSIC",
            "LIKES_AND_HISTORY", "WAVES", "SETS_BY_WAVES",
        )

        /** Полный список кодеков, который шлёт десктоп для UGC-потока. */
        private val UGC_CODECS = listOf(
            "flac", "aac", "he-aac", "mp3", "flac-mp4", "aac-mp4", "he-aac-mp4",
        )

        /** Ключ подписи эндпоинта потока (win32-клиент). */
        const val STREAM_SIGN_KEY = "kzqU4XhfCaY6B6JTHODeq5"

        fun hmacBase64(message: String, key: String): String {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(key.toByteArray(Charsets.UTF_8), "HmacSHA256"))
            val digest = mac.doFinal(message.toByteArray(Charsets.UTF_8))
            // Клиенты Яндекса отбрасывают последний символ base64.
            return Base64.encodeToString(digest, Base64.NO_WRAP).dropLast(1)
        }

        /** Обложки Яндекса приходят с шаблоном `%%` вместо размера. */
        fun coverUrl(uri: String?, size: Int = 400): String? {
            if (uri.isNullOrBlank()) return null
            // Локальные подмены (file:, content:, data:) отдаём как есть:
            // раньше к ним приклеивался https://, и Coil не мог загрузить картинку.
            // Внимание: File.toURI() даёт "file:/data/..." с одним слэшем.
            if (uri.startsWith("file:") || uri.startsWith("content:") || uri.startsWith("data:")) {
                return uri
            }
            val normalized = if (uri.startsWith("http")) uri else "https://$uri"
            return normalized.replace("%%", "${size}x$size")
        }

    }
}
