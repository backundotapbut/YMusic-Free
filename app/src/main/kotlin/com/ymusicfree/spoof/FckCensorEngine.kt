package com.ymusicfree.spoof

import android.content.Context
import android.net.Uri
import android.util.JsonReader
import android.util.JsonToken
import android.util.Log
import com.ymusicfree.data.Http
import com.ymusicfree.data.SettingsStore
import com.ymusicfree.data.YandexApi
import com.ymusicfree.data.model.Album
import com.ymusicfree.data.model.Artist
import com.ymusicfree.data.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.Request
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Движок обхода цензуры — порт аддона FckCensor.
 *
 * Что умеет:
 *  - онлайн-подмена аудио: прямой URL из удалённого списка (`tracksStorages`);
 *  - офлайн-подмена аудио: локальный файл, привязанный к id трека;
 *  - исключения: для трека можно полностью отключить подмены;
 *  - приоритет: для конкретного трека — локальный файл или удалённый источник;
 *  - подмена метаданных (название, исполнители, обложка) из локального или
 *    удалённого списка; локальные спуфы имеют приоритет над удалёнными.
 *
 * Логика приоритета повторяет `MainSource.buildPlayerReplacement` и
 * `SourcesCollection.reduceSpoof` настолько близко, насколько позволяет Kotlin.
 */
class FckCensorEngine(
    private val context: Context,
    private val api: YandexApi,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        isLenient = true
    }

    private val configFile: File
        get() = File(SettingsStore.configDir(context), "fckcensor_local.json")

    /** Правила из десктопного файла fckcensor_rules.json (артист + заголовок + uri). */
    private val desktopRulesFile: File
        get() = File(SettingsStore.configDir(context), "fckcensor_desktop_rules.json")

    private var _desktopRules: List<DesktopTrackRule> = emptyList()
    val desktopRules: List<DesktopTrackRule>
        get() = _desktopRules

    private val _tables = MutableStateFlow(LocalConfigTables())
    val tables: StateFlow<LocalConfigTables> = _tables

    /**
     * Флаги из настроек приложения. Держатся полями, чтобы движок не зависел
     * от DataStore и мог вызываться из любого потока.
     */
    var bypassEnabled: Boolean = true
        set(value) {
            field = value
            invalidatePlayerReplacementCache()
            Log.d(TAG, "bypassEnabled=$value")
        }
    var remoteEnabled: Boolean = true
        set(value) {
            field = value
            invalidatePlayerReplacementCache()
        }
    var localEnabled: Boolean = true
        set(value) {
            field = value
            invalidatePlayerReplacementCache()
        }

    /**
     * Треки, для которых пользователь принудительно отключил любую подмену
     * (аудио и метаданные): такой трек всегда играет оригинал. Множество
     * зеркалится из настроек (DataStore) и не сохраняется в конфиг FckCensor.
     */
    @Volatile
    var spoofDisabledTracks: Set<String> = emptySet()
        set(value) {
            if (field == value) return
            field = value
            invalidatePlayerReplacementCache()
        }

    /** Принудительно отключена ли подмена для трека. */
    fun isSpoofDisabled(trackId: String): Boolean = trackId in spoofDisabledTracks

    private fun invalidatePlayerReplacementCache() {
        replacementCacheVersion++
    }

    /** Объединённые данные удалённых списков (Hazzz895 + FkCensorData). */
    @Volatile private var remoteAudio: Map<String, RemoteAudio> = emptyMap()
    @Volatile private var remoteTracks: Map<String, RemoteTrackSpoof> = emptyMap()
    @Volatile private var remoteAlbums: Map<String, RemoteAlbumSpoof> = emptyMap()
    @Volatile private var remoteArtists: Map<String, RemoteArtistSpoof> = emptyMap()
    @Volatile private var remoteInsertions: Map<String, ArtistInsertions> = emptyMap()
    @Volatile private var remoteLoadedState: Boolean = false

    /**
     * Кэш ответа «есть ли у трека аудио-подмена».
     *
     * В списке плейлиста этот метод вызывается для каждой строки на каждую
     * рекомпозицию, поэтому без кэша прокрутка заметно лагает.
     */
    private val playerReplacementCache = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    @Volatile private var replacementCacheVersion = 0L
    private var cachedReplacementVersion = -1L

    /** Кэш списка Hazzz895/FckCensorData (прежний файл, чтобы не терять кэш). */
    private val remoteCacheFile: File
        get() = File(SettingsStore.configDir(context), "fckcensor_remote_cache.json")

    /** Отдельный кэш списка fcensor-data/FkCensorData. */
    private val fkRemoteCacheFile: File
        get() = File(SettingsStore.configDir(context), "fckcensor_fkcensor_remote_cache.json")

    /** true, если удалённый список загружен (или взят из кэша). */
    val remoteLoaded: Boolean
        get() = remoteLoadedState

    // ── Локальный конфиг ────────────────────────────────────────────────

    suspend fun loadLocal() = withContext(Dispatchers.IO) {
        val file = configFile
        if (!file.exists()) return@withContext
        runCatching {
            _tables.value = json.decodeFromString(LocalConfigTables.serializer(), file.readText())
            invalidatePlayerReplacementCache()
        }.onFailure { Log.w(TAG, "не удалось прочитать локальный конфиг", it) }
    }

    private suspend fun saveLocal() = withContext(Dispatchers.IO) {
        runCatching {
            configFile.writeText(json.encodeToString(LocalConfigTables.serializer(), _tables.value))
        }
    }

    private suspend fun setTables(tables: LocalConfigTables) {
        _tables.value = tables
        invalidatePlayerReplacementCache()
        saveLocal()
    }

    // ── Удалённый список ────────────────────────────────────────────────

    /** Один разобранный список list_v2.json (после фильтра источников по версии). */
    private class ParsedRemoteList(
        val audio: Map<String, RemoteAudio>,
        val tracks: Map<String, RemoteTrackSpoof>,
        val albums: Map<String, RemoteAlbumSpoof>,
        val artists: Map<String, RemoteArtistSpoof>,
        val insertions: Map<String, ArtistInsertions>,
    )

    /**
     * Загружает оба списка автоматических подмен (Hazzz895/FckCensorData и
     * fcensor-data/FkCensorData). Каждый список кэшируется отдельно: при сбое
     * сети или разбора берётся его прошлый кэш, а не теряются все подмены.
     */
    suspend fun loadRemote() = withContext(Dispatchers.IO) {
        if (remoteLoadedState) return@withContext
        val (hazzzRaw, fkRaw) = coroutineScope {
            val hazzz = async { loadRemoteList(REMOTE_LIST_URL, remoteCacheFile, "Hazzz895") }
            val fk = async { loadRemoteList(FK_REMOTE_LIST_URL, fkRemoteCacheFile, "FkCensorData") }
            hazzz.await() to fk.await()
        }
        val parsed = ArrayList<ParsedRemoteList>(2)
        hazzzRaw?.let { raw ->
            runCatching { parseListV2(raw) }
                .onSuccess { parsed.add(it) }
                .onFailure { Log.w(TAG, "Hazzz895: ошибка разбора списка", it) }
        }
        fkRaw?.let { raw ->
            runCatching { parseListV2(raw) }
                .onSuccess { parsed.add(it) }
                .onFailure { Log.w(TAG, "FkCensorData: ошибка разбора списка", it) }
        }
        if (parsed.isNotEmpty()) {
            val merged = mergeParsedLists(parsed)
            remoteAudio = merged.audio
            remoteTracks = merged.tracks
            remoteAlbums = merged.albums
            remoteArtists = merged.artists
            remoteInsertions = merged.insertions
            remoteLoadedState = true
            Log.d(
                TAG,
                "удалённые списки загружены: аудио=${merged.audio.size}, " +
                    "метаданных треков=${merged.tracks.size}, альбомов=${merged.albums.size}, " +
                    "исполнителей=${merged.artists.size}, вставок=${merged.insertions.size}",
            )
        } else {
            Log.w(TAG, "не удалось загрузить ни один удалённый список")
        }
        invalidatePlayerReplacementCache()
    }

    /**
     * Скачивает список и разбирает JSON. Если скачать или разобрать не вышло,
     * возвращает прошлый кэш этого списка (если он есть).
     */
    private fun loadRemoteList(url: String, cacheFile: File, name: String): RemoteList? {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "YMusicFree/0.1.0 (Android)")
            .build()
        val fetched = runCatching {
            Http.downloadClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) error("HTTP ${response.code}")
                response.body?.string() ?: error("пустой ответ")
            }
        }.getOrNull()

        if (fetched != null) {
            val parsed = runCatching { json.decodeFromString(RemoteList.serializer(), fetched) }
                .onFailure { Log.w(TAG, "$name: не удалось разобрать удалённый список", it) }
                .getOrNull()
            if (parsed != null) {
                runCatching { cacheFile.writeText(fetched) }
                    .onFailure { Log.w(TAG, "$name: не удалось сохранить кэш", it) }
                return parsed
            }
        }

        if (cacheFile.exists()) {
            val cached = runCatching {
                json.decodeFromString(RemoteList.serializer(), cacheFile.readText())
            }.onFailure { Log.w(TAG, "$name: не удалось разобрать кэш", it) }
                .getOrNull()
            if (cached != null) {
                Log.d(TAG, "$name: используется кэш списка")
                return cached
            }
        }
        Log.w(TAG, "$name: список недоступен")
        return null
    }

    /**
     * Разбор list_v2.json по семантике `parseListV2` из inject.js аддона:
     * фильтр источников по версии, хранилища более поздних источников первыми,
     * явные `tracks` раньше `trackIds`, версия файла через `?v=`, httpsify и
     * перенос durationMs из аудио-записей в метаданные трека.
     */
    private fun parseListV2(list: RemoteList): ParsedRemoteList {
        val tracks = LinkedHashMap<String, RemoteTrackSpoof>()
        val albums = LinkedHashMap<String, RemoteAlbumSpoof>()
        val artists = LinkedHashMap<String, RemoteArtistSpoof>()
        val insertions = LinkedHashMap<String, ArtistInsertions>()
        var storages = emptyList<TracksStorage>()
        for (source in list.sources) {
            if (!sourceSupported(source)) continue
            // Ссылки на обложки в списке бывают без схемы (raw.githubusercontent.com/...):
            // без https:// Coil не может их загрузить.
            for ((k, v) in source.tracks) if (k !in tracks) {
                tracks[k] = v.copy(coverUri = v.coverUri?.takeIf { it.isNotBlank() }?.let(::httpsify))
            }
            for ((k, v) in source.albums) if (k !in albums) {
                albums[k] = v.copy(coverUri = v.coverUri?.takeIf { it.isNotBlank() }?.let(::httpsify))
            }
            for ((k, v) in source.artists) if (k !in artists) {
                artists[k] = v.copy(coverUri = v.coverUri?.takeIf { it.isNotBlank() }?.let(::httpsify))
            }
            for ((k, v) in source.artistsInsertions) if (k !in insertions) insertions[k] = v
            if (source.tracksStorages.isNotEmpty()) {
                storages = source.tracksStorages + storages
            }
        }

        val replacements = LinkedHashMap<String, RemoteAudio>()
        for (storage in storages) {
            val template = storage.urlTemplate

            // Явная запись: число/строка (индекс в шаблоне) или {url, durationMs, v}.
            for ((trackId, value) in storage.tracks) {
                if (trackId in replacements) continue
                val isObj = value is JsonObject
                val rawValue: JsonElement? = if (isObj) value.jsonObject["url"] else value
                val raw = fromTemplate(rawValue, template)
                val urlValue: JsonElement? = if (
                    isObj && raw is JsonPrimitive && raw !is JsonNull &&
                    raw.isString && raw.content.isNotEmpty()
                ) {
                    JsonPrimitive(withV(raw.content, value.jsonObject["v"]))
                } else {
                    raw
                }
                val url = (urlValue as? JsonPrimitive)
                    ?.takeIf { it !is JsonNull && it.isString }
                    ?.content
                if (!url.isNullOrEmpty()) {
                    val durationMs = if (isObj) value.jsonObject["durationMs"].durationMsOrNull() else null
                    replacements[trackId] = RemoteAudio(httpsify(url), durationMs)
                    setDuration(tracks, trackId, durationMs)
                }
            }

            if (template.isNullOrEmpty()) continue
            for (item in storage.trackIds) {
                val itemObj = item as? JsonObject
                val trackId = if (itemObj != null) {
                    val idElement = itemObj["id"] ?: continue
                    jsString(idElement)
                } else {
                    val primitive = item as? JsonPrimitive
                    if (primitive == null || primitive is JsonNull) continue
                    val isNumber = !primitive.isString && primitive.content.toDoubleOrNull() != null
                    if (!isNumber) continue
                    jsString(primitive)
                }
                if (trackId in replacements) continue
                val v = itemObj?.get("v")
                val durationMs = itemObj?.get("durationMs").durationMsOrNull()
                val url = httpsify(withV(template.replaceFirst("%%", trackId), v))
                replacements[trackId] = RemoteAudio(url, durationMs)
                setDuration(tracks, trackId, durationMs)
            }
        }
        return ParsedRemoteList(replacements, tracks, albums, artists, insertions)
    }

    /** Первый список (Hazzz895) побеждает по совпавшим id; вставки исполнителей складываются. */
    private fun mergeParsedLists(parsed: List<ParsedRemoteList>): ParsedRemoteList {
        val audio = LinkedHashMap<String, RemoteAudio>()
        val tracks = LinkedHashMap<String, RemoteTrackSpoof>()
        val albums = LinkedHashMap<String, RemoteAlbumSpoof>()
        val artists = LinkedHashMap<String, RemoteArtistSpoof>()
        val insertions = LinkedHashMap<String, ArtistInsertions>()
        for (p in parsed) {
            for ((k, v) in p.audio) if (k !in audio) audio[k] = v
            for ((k, v) in p.tracks) if (k !in tracks) tracks[k] = v
            for ((k, v) in p.albums) if (k !in albums) albums[k] = v
            for ((k, v) in p.artists) if (k !in artists) artists[k] = v
            for ((artistId, ins) in p.insertions) {
                val current = insertions[artistId] ?: ArtistInsertions()
                insertions[artistId] = ArtistInsertions(
                    tracks = current.tracks + ins.tracks,
                    albums = current.albums + ins.albums,
                )
            }
        }
        // У удалённых исполнителей (например, FACE в FkCensorData) в разделе
        // `artists` бывает только `__fckCensor.popular`, без имени и обложки.
        // Восстанавливаем имя/обложку по трекам и альбомам, где они указаны,
        // и добавляем исполнителей, которых нет в `artists`, но они есть в треках.
        val enrichedArtists = LinkedHashMap<String, RemoteArtistSpoof>()
        enrichedArtists.putAll(artists)
        fun rememberArtist(id: Long, name: String?, coverUri: String?) {
            val key = id.toString()
            val current = enrichedArtists[key]
            val cleanName = name?.takeIf { it.isNotBlank() }
            val cleanCover = coverUri?.takeIf { it.isNotBlank() }
            enrichedArtists[key] = when {
                current == null -> RemoteArtistSpoof(name = cleanName, coverUri = cleanCover)
                else -> RemoteArtistSpoof(
                    name = current.name?.takeIf { it.isNotBlank() } ?: cleanName,
                    coverUri = current.coverUri?.takeIf { it.isNotBlank() } ?: cleanCover,
                )
            }
        }
        for ((_, album) in albums) {
            album.artists?.forEach { a ->
                if (a.id > 0L || a.name.isNotBlank()) rememberArtist(a.id, a.name, album.coverUri)
            }
        }
        for ((_, track) in tracks) {
            track.artists?.forEach { a ->
                if (a.id > 0L || a.name.isNotBlank()) rememberArtist(a.id, a.name, track.coverUri)
            }
        }
        return ParsedRemoteList(audio, tracks, albums, enrichedArtists, insertions)
    }

    private fun setDuration(
        tracks: MutableMap<String, RemoteTrackSpoof>,
        trackId: String,
        durationMs: Long?,
    ) {
        if (durationMs == null) return
        val current = tracks[trackId] ?: RemoteTrackSpoof()
        tracks[trackId] = current.copy(durationMs = durationMs)
    }

    /** `fromTemplate` из inject.js: число или строка без схемы подставляются в шаблон. */
    private fun fromTemplate(raw: JsonElement?, template: String?): JsonElement? {
        val primitive = raw as? JsonPrimitive
        if (primitive == null || primitive is JsonNull) return raw
        val isNumber = !primitive.isString && primitive.content.toDoubleOrNull() != null
        val isStringWithoutScheme = primitive.isString && !primitive.content.contains("://")
        if (!isNumber && !isStringWithoutScheme) return raw
        if (template.isNullOrEmpty()) return null
        val replacement = if (isNumber) jsString(primitive) else primitive.content
        return JsonPrimitive(template.replaceFirst("%%", replacement))
    }

    /** `withV` из inject.js: добавляет `?v=`/`&v=` с encodeURIComponent-эквивалентом. */
    private fun withV(url: String, v: JsonElement?): String {
        if (v == null || v is JsonNull) return url
        if (v is JsonPrimitive && v.isString && v.content.isEmpty()) return url
        val separator = if (url.contains('?')) "&" else "?"
        return "$url$separator" + "v=" + encodeUriComponent(jsString(v))
    }

    private fun encodeUriComponent(value: String): String =
        java.net.URLEncoder.encode(value, "UTF-8")
            .replace("+", "%20")
            .replace("%7E", "~")
            .replace("%21", "!")
            .replace("%27", "'")
            .replace("%28", "(")
            .replace("%29", ")")

    private fun httpsify(url: String): String =
        if (url.contains("://")) url else "https://$url"

    private fun sourceSupported(source: RemoteSourceData): Boolean {
        val sv = source.supportedVersions
        if (isJsFalsy(sv)) return true
        val value = sv ?: return true
        val constraints: List<JsonElement> = if (value is JsonArray) {
            value
        } else {
            jsString(value).split('&').map { JsonPrimitive(it) }
        }
        return constraints.all { versionSatisfies(COMPAT_VERSION, jsString(it)) }
    }

    /** JS-проверка `!sv` для значений из JSON. */
    private fun isJsFalsy(element: JsonElement?): Boolean = when (element) {
        null, JsonNull -> true
        is JsonPrimitive -> when {
            element.isString -> element.content.isEmpty()
            element.content == "false" -> true
            element.content == "true" -> false
            else -> element.content.toDoubleOrNull() == 0.0
        }
        else -> false
    }

    /** `String(value)` из JS для JSON-элементов (числа, строки, массивы, объекты). */
    private fun jsString(element: JsonElement): String = when (element) {
        is JsonNull -> "null"
        is JsonPrimitive -> jsPrimitiveString(element)
        is JsonArray -> element.joinToString(",") { if (it is JsonNull) "" else jsString(it) }
        is JsonObject -> "[object Object]"
    }

    private fun jsPrimitiveString(element: JsonPrimitive): String {
        if (element.isString) return element.content
        return when (element.content) {
            "true", "false" -> element.content
            else -> {
                val number = element.content.toDoubleOrNull() ?: return element.content
                if (number.isFinite() && number == kotlin.math.floor(number) &&
                    kotlin.math.abs(number) < 1e21
                ) {
                    number.toLong().toString()
                } else {
                    element.content
                }
            }
        }
    }

    private fun compareVersions(a: String, b: String): Int {
        val pa = a.split('.').map { it.toLongOrNull() ?: 0L }
        val pb = b.split('.').map { it.toLongOrNull() ?: 0L }
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val na = pa.getOrElse(i) { 0L }
            val nb = pb.getOrElse(i) { 0L }
            if (na != nb) return if (na < nb) -1 else 1
        }
        return 0
    }

    /** Семантика versionSatisfies из inject.js; невалидное ограничение = `>= 0.0.0`. */
    private fun versionSatisfies(actual: String, constraint: String): Boolean {
        val match = VERSION_CONSTRAINT.matchEntire(constraint.trim())
        val op = match?.groupValues?.get(1)?.ifEmpty { null } ?: ">="
        val version = match?.groupValues?.get(2) ?: "0.0.0"
        val cmp = compareVersions(actual, version)
        return when (op) {
            ">" -> cmp > 0
            ">=" -> cmp >= 0
            "<" -> cmp < 0
            "<=" -> cmp <= 0
            "=" -> cmp == 0
            "!=" -> cmp != 0
            "^", "~" -> {
                if (cmp < 0) return false
                val parts = version.split('.').map { it.toLongOrNull() ?: 0L }
                val major = parts.getOrElse(0) { 0L }
                val minor = parts.getOrElse(1) { 0L }
                val patch = parts.getOrElse(2) { 0L }
                val upper = if (op == "^") {
                    when {
                        major > 0 || parts.size == 1 -> "${major + 1}.0.0"
                        minor > 0 || parts.size == 2 -> "0.${minor + 1}.0"
                        else -> "0.0.${patch + 1}"
                    }
                } else {
                    if (parts.size == 1) "${major + 1}.0.0" else "${major}.${minor + 1}.0"
                }
                compareVersions(actual, upper) < 0
            }
            else -> false
        }
    }

    /** Число (не строка) из JSON-значения durationMs; иначе null. */
    private fun JsonElement?.durationMsOrNull(): Long? {
        val primitive = this as? JsonPrimitive ?: return null
        if (primitive is JsonNull || primitive.isString) return null
        val number = primitive.content.toDoubleOrNull() ?: return null
        return if (number.isFinite()) number.toLong() else null
    }

    // ── Подмена аудио ───────────────────────────────────────────────────

    sealed interface AudioReplacement {
        data object None : AudioReplacement
        data class Url(val url: String, val remote: Boolean) : AudioReplacement
    }

    private fun localRecord(trackId: String): LocalTrackRecord? =
        _tables.value.tracks.firstOrNull { it.id == trackId.toString() }

    /** file:// URL локального файла-замены или null. */
    fun localFileUrl(trackId: String): String? {
        if (!localEnabled || !bypassEnabled) return null
        val record = localRecord(trackId) ?: return null
        val name = record.fileName ?: return null
        val file = File(SettingsStore.replacementsDir(context), name)
        return if (file.exists()) file.toURI().toString() else null
    }

    fun hasLocalReplacement(trackId: String): Boolean = localRecord(trackId)?.hasAudio == true

    fun hasException(trackId: String): Boolean = localRecord(trackId)?.hasAudio?.not() ?: false

    fun remotePriority(trackId: String): Boolean = localRecord(trackId)?.remoteFirst ?: false

    private fun remoteUrl(trackId: String): String? {
        if (!remoteEnabled || !bypassEnabled) return null
        return remoteAudio[trackId.toString()]?.url
    }

    /**
     * URL для проигрывания вместо оригинального трека или null.
     * Исключение (запись без файла) полностью отключает подмены для трека.
     *
     * В офлайне локальный файл имеет приоритет независимо от настройки:
     * удалённая подмена всё равно не загрузится без сети.
     */
    fun audioReplacement(trackId: String, track: Track? = null, offline: Boolean = false): AudioReplacement {
        if (hasException(trackId) || isSpoofDisabled(trackId)) return AudioReplacement.None

        val local = localFileUrl(trackId)
        val remote = remoteUrl(trackId)

        // Desktop-правила: совпадение по артисту+названию, приоритет над локальными/удалёнными.
        val desktopUrl = track?.let { desktopAudioReplacement(it) }
        if (desktopUrl != null) return AudioReplacement.Url(desktopUrl, remote = false)

        if (offline) {
            local?.let { return AudioReplacement.Url(it, remote = false) }
            remote?.let { return AudioReplacement.Url(it, remote = true) }
            return AudioReplacement.None
        }

        if (remotePriority(trackId)) {
            remote?.let { return AudioReplacement.Url(it, remote = true) }
            local?.let { return AudioReplacement.Url(it, remote = false) }
        } else {
            local?.let { return AudioReplacement.Url(it, remote = false) }
            remote?.let { return AudioReplacement.Url(it, remote = true) }
        }
        return AudioReplacement.None
    }

    // ── Информация об онлайн-подмене (меню трека) ──────────────────────

    /** Сводка об онлайн-подмене трека из удалённых списков (для пункта меню «Информация об онлайн-подмене»). */
    data class OnlineSpoofInfo(
        /** Загружен ли удалённый список (сеть или кэш). */
        val listLoaded: Boolean,
        /** Включены ли удалённые подмены и обход цензуры. */
        val enabled: Boolean,
        /** Есть ли онлайн-аудио-подмена (URL). */
        val hasAudio: Boolean,
        val audioUrl: String?,
        /** Название/исполнители/обложка из онлайн-метаданных. */
        val title: String?,
        val artists: String?,
        val coverUri: String?,
        /** Яндекс помечает трек как недоступный/удалённый, а подмена возвращает его. */
        val markedUnavailable: Boolean,
        val error: String?,
        val durationMs: Long?,
        /** У локальной записи приоритет удалённой подмены. */
        val remoteFirst: Boolean,
    ) {
        /** Есть ли вообще какая-либо онлайн-подмена для трека. */
        val hasAny: Boolean
            get() = hasAudio || !title.isNullOrBlank() || !artists.isNullOrBlank() ||
                !coverUri.isNullOrBlank() || markedUnavailable || !error.isNullOrBlank()
    }

    fun onlineSpoofInfo(trackId: String): OnlineSpoofInfo {
        val id = trackId.toString()
        val audio = remoteAudio[id]
        val spoof = remoteTracks[id]
        val enabled = remoteEnabled && bypassEnabled
        return OnlineSpoofInfo(
            listLoaded = remoteLoadedState,
            enabled = enabled,
            hasAudio = audio != null && enabled,
            audioUrl = audio?.url?.takeIf { enabled },
            title = spoof?.title,
            artists = spoof?.artists?.mapNotNull { it.name?.takeIf(String::isNotBlank) }
                ?.takeIf { it.isNotEmpty() }?.joinToString(", "),
            coverUri = spoof?.coverUri,
            markedUnavailable = spoof?.available == false,
            error = spoof?.error,
            durationMs = audio?.durationMs ?: spoof?.durationMs,
            remoteFirst = remotePriority(id),
        )
    }

    // ── Поиск удалённых сущностей (для поиска Яндекс Музыки) ────────────

    /** Нормализация текста как в F_ckCensor: нижний регистр, ё→е, всё кроме букв/цифр — пробел. */
    private fun normSearchText(value: String?): String =
        value.orEmpty().lowercase().replace('ё', 'е')
            .replace(Regex("[^0-9a-zа-я]+"), " ")
            .trim()

    /**
     * Ищет среди удалённых/недоступных треков, альбомов и исполнителей из
     * удалённого списка (и локальных подмен) по названию/исполнителю.
     * Возвращает результаты, которых уже нет в каталоге Яндекса.
     */
    fun searchRemoved(query: String, limit: Int = 20): RemovedSearchResult {
        val q = normSearchText(query)
        if (q.isEmpty()) return RemovedSearchResult()
        val tokens = q.split(' ').filter { it.isNotBlank() }

        fun matches(vararg parts: String?): Boolean {
            val hay = normSearchText(parts.joinToString(" "))
            return tokens.all { hay.contains(it) }
        }

        val tracks = ArrayList<Track>()
        for ((id, spoof) in remoteTracks) {
            if (tracks.size >= limit) break
            // В поиск попадают только удалённые/недоступные треки (с подменой или без).
            val deleted = spoof.available == false || !spoof.error.isNullOrBlank()
            if (!deleted && id !in remoteAudio) continue
            if (!deleted && localTrackSpoof(id) == null) continue
            val names = spoof.artists?.mapNotNull { it.name } ?: emptyList()
            if (!matches(spoof.title, names.joinToString(" "), id)) continue
            tracks += Track(
                id = id,
                title = spoof.title ?: localTrackSpoof(id)?.title ?: "Трек $id",
                artists = spoof.artists ?: localTrackSpoof(id)?.artists ?: emptyList(),
                coverUri = spoof.coverUri ?: localTrackSpoof(id)?.coverUri,
                durationMs = spoof.durationMs ?: remoteAudio[id]?.durationMs ?: 0L,
                available = true,
                error = spoof.error,
            )
        }

        val albums = ArrayList<Album>()
        for ((id, spoof) in remoteAlbums) {
            if (albums.size >= limit) break
            val albumId = id.toLongOrNull() ?: continue
            val albumArtistNames = spoof.artists?.joinToString(" ") { it.name }.orEmpty()
            if (!matches(spoof.title, albumArtistNames, id)) continue
            albums += Album(
                id = albumId,
                title = spoof.title ?: "Альбом $id",
                coverUri = spoof.coverUri,
                artists = spoof.artists ?: emptyList(),
            )
        }

        val artists = ArrayList<Artist>()
        for ((id, spoof) in remoteArtists) {
            if (artists.size >= limit) break
            val artistId = id.toLongOrNull() ?: continue
            val name = spoof.name?.takeIf { it.isNotBlank() } ?: continue
            if (!matches(name, id)) continue
            artists += Artist(
                id = artistId,
                name = name,
                cover = spoof.coverUri?.let { com.ymusicfree.data.model.Cover(it) },
            )
        }
        return RemovedSearchResult(tracks, albums, artists)
    }

    data class RemovedSearchResult(
        val tracks: List<Track> = emptyList(),
        val albums: List<Album> = emptyList(),
        val artists: List<Artist> = emptyList(),
    ) {
        val isEmpty: Boolean get() = tracks.isEmpty() && albums.isEmpty() && artists.isEmpty()
    }

    // ── Страницы удалённых исполнителей и альбомов ──────────────────────

    data class RemovedArtistData(
        val artist: Artist,
        val tracks: List<Track> = emptyList(),
        val albums: List<Album> = emptyList(),
    )

    data class RemovedAlbumData(
        val album: Album,
        val tracks: List<Track> = emptyList(),
    )

    /**
     * Восстанавливает страницу удалённого/недоступного исполнителя по базе
     * FckCensor: треки, у которых в метаданных указан этот исполнитель, и его
     * альбомы. Нужно, когда Яндекс не отдаёт треки/альбомы исполнителя.
     */
    fun removedArtistData(artistId: Long): RemovedArtistData? {
        if (artistId <= 0L) return null
        val key = artistId.toString()
        val spoof = remoteArtists[key]
        val artistAlbums = ArrayList<Album>()
        for ((id, albumSpoof) in remoteAlbums) {
            val albumId = id.toLongOrNull() ?: continue
            val artists = albumSpoof.artists ?: continue
            if (artists.none { it.id == artistId }) continue
            val albumTracks = extractVolumeTrackIds(albumSpoof.volumes)
            artistAlbums += Album(
                id = albumId,
                title = albumSpoof.title ?: "Альбом $id",
                year = albumSpoof.releaseDate?.take(4)?.toIntOrNull(),
                coverUri = albumSpoof.coverUri,
                artists = artists,
                trackCount = albumTracks.size,
            )
        }
        val artistTracks = ArrayList<Track>()
        for ((id, trackSpoof) in remoteTracks) {
            val artists = trackSpoof.artists ?: continue
            if (artists.none { it.id == artistId }) continue
            val title = trackSpoof.title?.takeIf { it.isNotBlank() } ?: continue
            val albumRef = artistAlbums.firstOrNull { album ->
                extractVolumeTrackIds(remoteAlbums[album.id.toString()]?.volumes).contains(id)
            }
            artistTracks += Track(
                id = id,
                title = title,
                artists = artists,
                albums = if (albumRef != null) listOf(albumRef) else emptyList(),
                coverUri = trackSpoof.coverUri ?: albumRef?.coverUri,
                durationMs = trackSpoof.durationMs ?: remoteAudio[id]?.durationMs ?: 0L,
                available = true,
            )
        }
        val fallbackName = artistTracks.firstNotNullOfOrNull { track ->
            track.artists.firstOrNull { it.id == artistId }?.name?.takeIf { it.isNotBlank() }
        } ?: artistAlbums.firstNotNullOfOrNull { album ->
            album.artists.firstOrNull { it.id == artistId }?.name?.takeIf { it.isNotBlank() }
        }
        val name = spoof?.name?.takeIf { it.isNotBlank() } ?: fallbackName
        if (name == null && artistTracks.isEmpty() && artistAlbums.isEmpty()) return null
        val cover = spoof?.coverUri
            ?: artistAlbums.firstNotNullOfOrNull { it.cover }?.let(::httpsify)
            ?: artistTracks.firstNotNullOfOrNull { it.cover }?.let(::httpsify)
        val artist = Artist(
            id = artistId,
            name = name.orEmpty(),
            cover = cover?.let { com.ymusicfree.data.model.Cover(it) },
        )
        return RemovedArtistData(
            artist = artist,
            tracks = artistTracks,
            albums = artistAlbums,
        )
    }

    /**
     * Восстанавливает удалённый альбом из базы FckCensor: название, обложку,
     * исполнителей и треки из его `volumes` (метаданные треков берутся из
     * `tracks` того же списка).
     */
    fun removedAlbumData(albumId: Long): RemovedAlbumData? {
        if (albumId <= 0L) return null
        val key = albumId.toString()
        val spoof = remoteAlbums[key] ?: return null
        val artists = spoof.artists.orEmpty()
        val albumTitle = spoof.title?.takeIf { it.isNotBlank() } ?: "Альбом $albumId"
        val albumRef = Album(
            id = albumId,
            title = albumTitle,
            year = spoof.releaseDate?.take(4)?.toIntOrNull(),
            coverUri = spoof.coverUri,
            artists = artists,
        )
        val tracks = ArrayList<Track>()
        val seen = HashSet<String>()
        for (trackId in extractVolumeTrackIds(spoof.volumes)) {
            if (!seen.add(trackId)) continue
            val trackSpoof = remoteTracks[trackId] ?: continue
            val title = trackSpoof.title?.takeIf { it.isNotBlank() } ?: continue
            tracks += Track(
                id = trackId,
                title = title,
                artists = trackSpoof.artists?.takeIf { it.isNotEmpty() } ?: artists,
                albums = listOf(albumRef),
                coverUri = trackSpoof.coverUri ?: spoof.coverUri,
                durationMs = trackSpoof.durationMs ?: remoteAudio[trackId]?.durationMs ?: 0L,
                available = true,
            )
        }
        return RemovedAlbumData(
            album = albumRef.copy(trackCount = tracks.size),
            tracks = tracks,
        )
    }

    /** Достаёт id треков из `volumes` удалённого альбома (объекты {id} или строки/числа). */
    private fun extractVolumeTrackIds(volumes: List<List<JsonElement>>?): List<String> {
        if (volumes == null) return emptyList()
        val result = ArrayList<String>()
        for (volume in volumes) {
            for (item in volume) {
                val id = when (item) {
                    is JsonObject -> item["id"]?.let { runCatching { jsString(it) }.getOrNull() }
                    is JsonPrimitive -> item.takeIf { it !is JsonNull }?.content
                    else -> null
                }
                if (!id.isNullOrBlank()) result += id
            }
        }
        return result
    }

    // ── Подмена метаданных ──────────────────────────────────────────────

    private fun remoteTrackSpoof(trackId: String): RemoteTrackSpoof? =
        remoteTracks[trackId.toString()]

    private fun remoteAlbumSpoof(albumId: Long): RemoteAlbumSpoof? =
        remoteAlbums[albumId.toString()]

    private fun remoteArtistSpoof(artistId: Long): RemoteArtistSpoof? =
        remoteArtists[artistId.toString()]

    private fun localTrackSpoof(trackId: String): LocalTrackSpoof? =
        _tables.value.track_spoofs[trackId.toString()]

    private fun localAlbumSpoof(albumId: Long): LocalAlbumSpoof? =
        _tables.value.album_spoofs[albumId.toString()]

    private fun localArtistSpoof(artistId: Long): LocalArtistSpoof? =
        _tables.value.artists_spoofs[artistId.toString()]

    /** Объединяет локальный и удалённый спуфы: локальный имеет приоритет. */
    private fun merge(
        local: LocalTrackSpoof?,
        remote: RemoteTrackSpoof?,
    ): RemoteTrackSpoof? {
        if (local == null) return remote
        if (remote == null) return RemoteTrackSpoof(
            title = local.title, artists = local.artists, coverUri = local.coverUri,
            error = local.error, available = local.available, durationMs = local.durationMs,
        )
        return RemoteTrackSpoof(
            title = local.title ?: remote.title,
            artists = local.artists ?: remote.artists,
            coverUri = local.coverUri ?: remote.coverUri,
            error = local.error ?: remote.error,
            available = local.available ?: remote.available,
            durationMs = local.durationMs ?: remote.durationMs,
        )
    }

    /**
     * Применяет подмену метаданных к треку.
     * Локальные спуфы имеют приоритет: если локальный есть, удалённый используется
     * только для полей, которые локальный не заполняет.
     */
    fun spoofTrack(track: Track): Track? {
        if (!bypassEnabled) return null
        if (isSpoofDisabled(track.id)) return null
        var result = track.copy()

        val desktopSpoof = desktopTrackSpoof(track)
        val localSpoof = localTrackSpoof(track.id)
        // Сначала откатываем уже применённые локальные значения к исходным.
        // Это делает подмену идемпотентной: список/очередь могли хранить
        // трек с подменённым названием или обложкой.
        if (localSpoof != null) {
            localSpoof.originalTitle?.let { result = result.copy(title = it) }
            localSpoof.originalArtists?.let { result = result.copy(artists = it) }
            localSpoof.originalCoverUri?.let { result = result.copy(coverUri = it) }
        }
        // Запоминаем исходные метаданные (после отката локальных подмен, до
        // применения новых): по ним поиск находит трек и по оригиналу, и по подмене.
        val baseTitle = result.title
        val baseArtistNames = result.artists.joinToString(", ") { it.name }
        val baseAlbumTitles = result.albums.joinToString(", ") { it.title }
        // Локальный спуф имеет приоритет над desktop, desktop — над отсутствием.
        val mergedLocal: LocalTrackSpoof? = when {
            localSpoof != null -> localSpoof
            desktopSpoof != null -> desktopSpoof
            else -> null
        }
        val spoof = merge(mergedLocal, remoteTrackSpoof(track.id))
        if (spoof != null) {
            result = result.applyMetadata(spoof)
        }

        if (audioReplacement(track.id, track = track) is AudioReplacement.Url) {
            result = result.copy(available = true, error = null)
        }

        val artists = result.artists.map { artist ->
            val local = localArtistSpoof(artist.id)
            val remote = remoteArtistSpoof(artist.id)
            val artistSpoof = when {
                local == null -> remote
                remote == null -> RemoteArtistSpoof(local.name, local.coverUri)
                else -> RemoteArtistSpoof(local.name ?: remote.name, local.coverUri ?: remote.coverUri)
            }
            artistSpoof?.let { artist.applyMetadata(it) } ?: artist
        }
        if (artists != result.artists) result = result.copy(artists = artists)

        val albums = result.albums.map { album ->
            val local = localAlbumSpoof(album.id)
            val remote = remoteAlbumSpoof(album.id)
            val albumSpoof = when {
                local == null -> remote
                remote == null -> RemoteAlbumSpoof(local?.title, local?.coverUri)
                else -> RemoteAlbumSpoof(local?.title ?: remote.title, local?.coverUri ?: remote.coverUri)
            }
            albumSpoof?.let { album.applyMetadata(it) } ?: album
        }
        if (albums != result.albums) result = result.copy(albums = albums)

        if (result == track) return null
        return result.copy(
            sourceTitle = track.sourceTitle ?: baseTitle,
            sourceArtistNames = track.sourceArtistNames ?: baseArtistNames,
            sourceAlbumTitles = track.sourceAlbumTitles ?: baseAlbumTitles,
        )
    }

    fun hasSpoof(trackId: String): Boolean =
        _tables.value.track_spoofs[trackId.toString()]?.hasReplacement == true ||
            remoteTrackSpoof(trackId) != null

    /** Есть ли у трека хоть какая-то локальная подмена (аудио, название, обложка). */
    fun hasAnyLocalReplacement(trackId: String): Boolean =
        localRecord(trackId)?.hasAudio == true ||
            _tables.value.track_spoofs[trackId.toString()]?.hasReplacement == true

    fun localSpoof(trackId: String): LocalTrackSpoof? =
        _tables.value.track_spoofs[trackId.toString()]

    fun localAudioRecord(trackId: String): LocalTrackRecord? = localRecord(trackId)

    fun hasPlayerReplacement(trackId: String): Boolean {
        if (cachedReplacementVersion != replacementCacheVersion) {
            playerReplacementCache.clear()
            cachedReplacementVersion = replacementCacheVersion
        }
        return playerReplacementCache.getOrPut(trackId) {
            audioReplacement(trackId) is AudioReplacement.Url
        }
    }

    /**
     * Настроена ли для трека аудио-подмена вообще (локальный файл, desktop-правило
     * или удалённая ссылка). Нужно, чтобы при ошибке воспроизведения не откатиться
     * на оригинальную (зацензуренную) версию, когда подмена недоступна.
     */
    fun hasConfiguredAudioReplacement(trackId: String, track: Track? = null): Boolean {
        if (hasException(trackId) || isSpoofDisabled(trackId)) return false
        if (track != null && desktopAudioReplacement(track) != null) return true
        if (localFileUrl(trackId) != null) return true
        return remoteUrl(trackId) != null
    }

    // ── Управление локальными записями ──────────────────────────────────

    /** Сохраняет файл как локальную замену аудио трека. */
    suspend fun setLocalAudio(trackId: String, source: File, remoteFirst: Boolean) = withContext(Dispatchers.IO) {
        val recordId = trackId.toString()
        val target = File(SettingsStore.replacementsDir(context), "$recordId.${source.extension.ifBlank { "mp3" }}")
        if (source.absolutePath != target.absolutePath) {
            source.copyTo(target, overwrite = true)
            runCatching { source.delete() }
        }
        setTables(
            _tables.value.copy(
                tracks = _tables.value.tracks.filterNot { it.id == recordId } +
                    LocalTrackRecord(
                        id = recordId,
                        fileName = target.name,
                        priority = if (remoteFirst) "remote" else "local",
                    ),
            ).also { Log.d(TAG, "локальная замена сохранена для $recordId -> ${target.name}") },
        )
    }

    /** Сохраняет изображение как локальную замену обложки трека. Возвращает URI файла. */
    suspend fun setLocalCover(trackId: String, source: File, original: Track? = null): String? = withContext(Dispatchers.IO) {
        val recordId = trackId.toString()
        val ext = source.extension.ifBlank { "jpg" }
        val target = File(SettingsStore.replacementsDir(context), "$recordId.cover.$ext")
        if (source.absolutePath != target.absolutePath) {
            source.copyTo(target, overwrite = true)
            runCatching { source.delete() }
        }
        val uri = target.toURI().toString()
        val current = _tables.value.track_spoofs[recordId] ?: LocalTrackSpoof()
        // Сохраняем исходную обложку/название один раз — они нужны для отката
        // и для наглядного экспорта конфига.
        val updated = current.copy(
            coverUri = uri,
            originalTitle = current.originalTitle ?: original?.title,
            originalArtists = current.originalArtists ?: original?.artists,
            originalCoverUri = current.originalCoverUri ?: original?.coverUri,
        )
        setTables(
            _tables.value.copy(
                track_spoofs = _tables.value.track_spoofs + (recordId to updated),
            ).also { Log.d(TAG, "локальная обложка сохранена для $recordId -> $uri") },
        )
        uri
    }

    /** Заменяет название трека (для любого трека, не только удалённого). */
    suspend fun setLocalTitle(trackId: String, title: String, original: Track? = null) = withContext(Dispatchers.IO) {
        val trimmed = title.trim()
        if (trimmed.isEmpty()) {
            clearLocalTitle(trackId)
            return@withContext
        }
        val recordId = trackId.toString()
        val current = _tables.value.track_spoofs[recordId] ?: LocalTrackSpoof()
        val updated = current.copy(
            title = trimmed,
            originalTitle = current.originalTitle ?: original?.title,
            originalArtists = current.originalArtists ?: original?.artists,
            originalCoverUri = current.originalCoverUri ?: original?.coverUri,
        )
        setTables(
            _tables.value.copy(
                track_spoofs = _tables.value.track_spoofs + (recordId to updated),
            ).also { Log.d(TAG, "локальное название сохранено для $recordId -> $trimmed") },
        )
    }

    /** Убирает замену названия, оставляя остальные подмены. */
    suspend fun clearLocalTitle(trackId: String) = withContext(Dispatchers.IO) {
        val recordId = trackId.toString()
        val current = _tables.value.track_spoofs[recordId] ?: return@withContext
        val updated = current.copy(title = null)
        setTables(_tables.value.copy(track_spoofs = withSpoof(recordId, updated)))
    }

    /** Убирает замену обложки и удаляет её файл. */
    suspend fun clearLocalCover(trackId: String) = withContext(Dispatchers.IO) {
        val recordId = trackId.toString()
        val current = _tables.value.track_spoofs[recordId] ?: return@withContext
        deleteReplacementFile(current.coverUri)
        val updated = current.copy(coverUri = null)
        setTables(_tables.value.copy(track_spoofs = withSpoof(recordId, updated)))
    }

    /** Полностью убирает аудио/название/обложку трека, сохраняя исходные значения. */
    suspend fun removeAllLocal(trackId: String) = withContext(Dispatchers.IO) {
        val recordId = trackId.toString()
        localRecord(trackId)?.fileName?.let { name ->
            runCatching { File(SettingsStore.replacementsDir(context), name).delete() }
        }
        val current = _tables.value.track_spoofs[recordId]
        deleteReplacementFile(current?.coverUri)
        val updated = current?.copy(
            title = null,
            artists = null,
            coverUri = null,
            error = null,
            available = null,
            durationMs = null,
        )
        val map = _tables.value.track_spoofs.toMutableMap()
        if (updated == null || !updated.hasReplacement) {
            val keepOriginal = updated != null && (
                updated.originalTitle != null || updated.originalArtists != null || updated.originalCoverUri != null
                )
            if (keepOriginal) map[recordId] = updated!! else map.remove(recordId)
        } else {
            map[recordId] = updated
        }
        setTables(
            _tables.value.copy(
                tracks = _tables.value.tracks.filterNot { it.id == recordId },
                track_spoofs = map,
            ),
        )
    }

    /** Удаляет только файл подмены внутри папки replacements. */
    private fun deleteReplacementFile(uri: String?) {
        if (uri == null || !uri.startsWith("file:")) return
        val path = runCatching { Uri.parse(uri).path }.getOrNull() ?: return
        val file = File(path)
        if (file.parentFile == SettingsStore.replacementsDir(context)) {
            runCatching { file.delete() }
        }
    }

    private fun withSpoof(recordId: String, spoof: LocalTrackSpoof): Map<String, LocalTrackSpoof> {
        val map = _tables.value.track_spoofs.toMutableMap()
        val keep = spoof.hasReplacement ||
            spoof.originalTitle != null || spoof.originalArtists != null || spoof.originalCoverUri != null
        if (keep) map[recordId] = spoof else map.remove(recordId)
        return map
    }

    /** Отключает все подмены для трека (эквивалент исключения в десктопе). */
    suspend fun setException(trackId: String) = setLocalRecord(LocalTrackRecord(id = trackId.toString(), fileName = null))

    /** Удаляет запись о подмене для трека. */
    suspend fun removeRecord(trackId: String) = withContext(Dispatchers.IO) {
        val existing = localRecord(trackId) ?: return@withContext
        val records = _tables.value.tracks.filterNot { it.id == trackId.toString() }.toMutableList()
        existing?.let { current ->
            if (current.fileName != null) {
                runCatching { File(SettingsStore.replacementsDir(context), current.fileName).delete() }
            }
        }
        setTables(_tables.value.copy(tracks = records))
    }

    suspend fun setPriority(trackId: String, remoteFirst: Boolean) = withContext(Dispatchers.IO) {
        val record = localRecord(trackId) ?: return@withContext
        setTables(
            _tables.value.copy(
                tracks = _tables.value.tracks.map {
                    if (it.id == record.id) it.copy(priority = if (remoteFirst) "remote" else "local") else it
                },
            ),
        )
    }

    private suspend fun setLocalRecord(record: LocalTrackRecord?) = withContext(Dispatchers.IO) {
        val id = record?.id ?: return@withContext
        val existing = localRecord(id) ?: return@withContext
        val records = _tables.value.tracks.filterNot { it.id == id }.toMutableList()
        existing?.let { current ->
            // Старый файл удаляем, если запись больше не ссылается на него.
            if (current.fileName != null && current.fileName != record.fileName) {
                runCatching { File(SettingsStore.replacementsDir(context), current.fileName).delete() }
            }
        }
        records += record
        setTables(_tables.value.copy(tracks = records))
    }

    // ── Импорт/экспорт в формате десктопного аддона ──────────────────────

    /** Импорт конфига из строки JSON формата аддона. */
    suspend fun importConfig(text: String): LocalConfigResult = withContext(Dispatchers.IO) {
        val desktop = runCatching {
            json.decodeFromString(DesktopConfigFile.serializer(), text)
        }.getOrNull() ?: return@withContext LocalConfigResult.Error("Файл не является корректным JSON.")

        if (desktop.format != LocalConfigFile.FORMAT) {
            return@withContext LocalConfigResult.Error("Это не файл конфигурации FckCensor.")
        }
        if (desktop.version != 1) {
            return@withContext LocalConfigResult.Error("Неподдерживаемая версия конфигурации: ${desktop.version}")
        }

        var imported = 0
        var audioFiles = 0
        var tables = _tables.value
        val records = tables.tracks.toMutableList()

        val replacementsDir = SettingsStore.replacementsDir(context)
        for (record in desktop.tables.tracks) {
            val data = record.data
            val recordId = record.id
            val index = records.indexOfFirst { it.id == recordId }
            val existingName = records.getOrNull(index)?.fileName
                ?.takeIf { File(replacementsDir, it).exists() }
            val fileName = if (data != null && data.data.isNotBlank()) {
                val bytes = runCatching { android.util.Base64.decode(data.data, android.util.Base64.DEFAULT) }.getOrNull()
                val name = bytes?.let {
                    val extension = when {
                        data.type.contains("flac", true) -> "flac"
                        data.type.contains("m4a", true) || data.type.contains("mp4", true) -> "m4a"
                        data.type.contains("aac", true) -> "aac"
                        data.type.contains("ogg", true) -> "ogg"
                        data.type.contains("wav", true) -> "wav"
                        else -> "mp3"
                    }
                    val file = File(replacementsDir, "${record.id}.$extension")
                    file.writeBytes(it)
                    file.name
                }
                if (name != null) audioFiles++
                name
            } else {
                // «Лёгкий» конфиг без встроенного аудио: сохраняем ссылку на
                // уже существующий файл, чтобы запись трека не потерялась.
                val candidate = record.fileName ?: data?.name
                when {
                    candidate != null && File(replacementsDir, candidate).exists() -> candidate
                    existingName != null -> existingName
                    else -> null
                }
            }
            val local = LocalTrackRecord(
                id = recordId,
                fileName = fileName,
                priority = record.priority ?: "local",
            )
            if (index >= 0) records[index] = local else records += local
            imported++
        }

        val spoofs = desktop.tables.track_spoofs.toMutableMap()
        val albumSpoofs = desktop.tables.album_spoofs
        val artistSpoofs = desktop.tables.artists_spoofs
        val insertions = desktop.tables.artists_insertions

        // Встроенные обложки: сохраняем файл и привязываем к спуфу трека.
        var coversImported = 0
        for ((id, data) in desktop.tables.cover_data) {
            if (data.data.isBlank()) continue
            val bytes = runCatching {
                android.util.Base64.decode(data.data, android.util.Base64.DEFAULT)
            }.getOrNull() ?: continue
            val extension = when {
                data.type.contains("png", true) -> "png"
                data.type.contains("webp", true) -> "webp"
                else -> "jpg"
            }
            val file = File(SettingsStore.replacementsDir(context), "$id.cover.$extension")
            runCatching { file.writeBytes(bytes) }.getOrNull() ?: continue
            val existing = spoofs[id] ?: LocalTrackSpoof()
            spoofs[id] = existing.copy(coverUri = file.toURI().toString())
            coversImported++
        }

        imported += spoofs.size + albumSpoofs.size + artistSpoofs.size + insertions.size + coversImported

        val rules = if (desktop.tables.desktop_rules.isNotEmpty()) {
            desktop.tables.desktop_rules
        } else {
            _tables.value.desktop_rules
        }

        tables = tables.copy(
            tracks = records,
            track_spoofs = tables.track_spoofs + spoofs,
            album_spoofs = tables.album_spoofs + albumSpoofs,
            artists_spoofs = tables.artists_spoofs + artistSpoofs,
            artists_insertions = tables.artists_insertions + insertions,
            desktop_rules = rules,
        )
        setTables(tables)
        if (desktop.tables.desktop_rules.isNotEmpty()) {
            _desktopRules = desktop.tables.desktop_rules
            saveDesktopRules()
        }

        if (imported == 0) {
            LocalConfigResult.Error("В файле нет данных для импорта.")
        } else {
            LocalConfigResult.Success(imported, audioFiles)
        }
    }

    /**
     * Потоковый импорт конфига из файла.
     *
     * В отличие от [importConfig], не читает весь JSON в строку и не держит
     * base64-аудио в памяти: каждый трек декодируется и сразу записывается
     * в папку подмен. Это позволяет импортировать полные бэкапы на сотни МБ.
     */
    suspend fun importConfigFromStream(input: InputStream): LocalConfigResult = withContext(Dispatchers.IO) {
        val reader = JsonReader(input.reader(Charsets.UTF_8))
        var format = ""
        var version = 0
        var tables: StreamedTables? = null
        var recordCount = 0
        val audioCounter = intArrayOf(0)
        val records = _tables.value.tracks.toMutableList()
        val replacementsDir = SettingsStore.replacementsDir(context)
        try {
            reader.beginObject()
            while (reader.hasNext()) {
                when (reader.nextName()) {
                    "format" -> format = reader.nextString()
                    "version" -> version = reader.nextInt()
                    "tables" -> {
                        val parsed = StreamedTables()
                        reader.beginObject()
                        while (reader.hasNext()) {
                            when (reader.nextName()) {
                                "tracks" -> recordCount = readTracksStreaming(
                                    reader, records, replacementsDir, audioCounter,
                                )
                                "track_spoofs" -> parsed.trackSpoofs = decodeMap(reader, LocalTrackSpoof.serializer())
                                "album_spoofs" -> parsed.albumSpoofs = decodeMap(reader, LocalAlbumSpoof.serializer())
                                "artists_spoofs" -> parsed.artistSpoofs = decodeMap(reader, LocalArtistSpoof.serializer())
                                "artists_insertions" -> parsed.insertions = decodeMap(reader, ArtistInsertions.serializer())
                                "cover_data" -> parsed.coverData = decodeMap(reader, DesktopSerializedFile.serializer())
                                "desktop_rules" -> parsed.desktopRules = decodeList(reader, DesktopTrackRule.serializer())
                                else -> reader.skipValue()
                            }
                        }
                        reader.endObject()
                        tables = parsed
                    }
                    else -> reader.skipValue()
                }
            }
            reader.endObject()
        } catch (e: Exception) {
            Log.w(TAG, "import stream failed", e)
            return@withContext LocalConfigResult.Error("Файл не является корректным JSON.")
        } finally {
            runCatching { reader.close() }
        }

        val parsed = tables ?: return@withContext LocalConfigResult.Error("В файле нет таблицы подмен.")
        if (format != LocalConfigFile.FORMAT) {
            return@withContext LocalConfigResult.Error("Это не файл конфигурации FckCensor.")
        }
        if (version != 1) {
            return@withContext LocalConfigResult.Error("Неподдерживаемая версия конфигурации: $version")
        }

        var imported = recordCount
        val audioFiles = audioCounter[0]
        val spoofs = parsed.trackSpoofs.toMutableMap()

        // Встроенные обложки: сохраняем файл и привязываем к спуфу трека.
        for ((id, data) in parsed.coverData) {
            if (data.data.isBlank()) continue
            val bytes = runCatching {
                android.util.Base64.decode(data.data, android.util.Base64.DEFAULT)
            }.getOrNull() ?: continue
            val extension = when {
                data.type.contains("png", true) -> "png"
                data.type.contains("webp", true) -> "webp"
                else -> "jpg"
            }
            val file = File(replacementsDir, "$id.cover.$extension")
            runCatching { file.writeBytes(bytes) }.getOrNull() ?: continue
            val existing = spoofs[id] ?: LocalTrackSpoof()
            spoofs[id] = existing.copy(coverUri = file.toURI().toString())
            imported++
        }

        imported += spoofs.size + parsed.albumSpoofs.size +
            parsed.artistSpoofs.size + parsed.insertions.size

        val rules = if (parsed.desktopRules.isNotEmpty()) {
            parsed.desktopRules
        } else {
            _tables.value.desktop_rules
        }

        val merged = _tables.value.copy(
            tracks = records,
            track_spoofs = _tables.value.track_spoofs + spoofs,
            album_spoofs = _tables.value.album_spoofs + parsed.albumSpoofs,
            artists_spoofs = _tables.value.artists_spoofs + parsed.artistSpoofs,
            artists_insertions = _tables.value.artists_insertions + parsed.insertions,
            desktop_rules = rules,
        )
        setTables(merged)
        if (parsed.desktopRules.isNotEmpty()) {
            _desktopRules = parsed.desktopRules
            saveDesktopRules()
        }

        return@withContext if (imported == 0) {
            LocalConfigResult.Error("В файле нет данных для импорта.")
        } else {
            LocalConfigResult.Success(imported, audioFiles)
        }
    }

    private class StreamedTables {
        var trackSpoofs: Map<String, LocalTrackSpoof> = emptyMap()
        var albumSpoofs: Map<String, LocalAlbumSpoof> = emptyMap()
        var artistSpoofs: Map<String, LocalArtistSpoof> = emptyMap()
        var insertions: Map<String, ArtistInsertions> = emptyMap()
        var coverData: Map<String, DesktopSerializedFile> = emptyMap()
        var desktopRules: List<DesktopTrackRule> = emptyList()
    }

    /**
     * Читает `tables.tracks` потоком. Возвращает количество записей.
     * Аудио каждого трека сразу пишется в папку подмен и не остаётся в памяти.
     */
    private fun readTracksStreaming(
        reader: JsonReader,
        records: MutableList<LocalTrackRecord>,
        replacementsDir: File,
        audioCounter: IntArray,
    ): Int {
        var count = 0
        reader.beginArray()
        while (reader.hasNext()) {
            var id = ""
            var priority: String? = null
            var fileName: String? = null
            var dataName: String? = null
            var dataType = "application/octet-stream"
            var dataText: String? = null
            reader.beginObject()
            while (reader.hasNext()) {
                when (reader.nextName()) {
                    "id" -> id = reader.nextString()
                    "priority" -> priority = reader.nextString()
                    "fileName" -> fileName = reader.nextString()
                    "data" -> {
                        reader.beginObject()
                        while (reader.hasNext()) {
                            when (reader.nextName()) {
                                "name" -> dataName = reader.nextString()
                                "type" -> dataType = reader.nextString()
                                "data" -> dataText = reader.nextString()
                                else -> reader.skipValue()
                            }
                        }
                        reader.endObject()
                    }
                    else -> reader.skipValue()
                }
            }
            reader.endObject()
            count++

            val index = records.indexOfFirst { it.id == id }
            val existingName = records.getOrNull(index)?.fileName
                ?.takeIf { File(replacementsDir, it).exists() }
            val resolvedName = if (!dataText.isNullOrBlank()) {
                val bytes = runCatching {
                    android.util.Base64.decode(dataText, android.util.Base64.DEFAULT)
                }.getOrNull()
                val name = bytes?.let {
                    val extension = when {
                        dataType.contains("flac", true) -> "flac"
                        dataType.contains("m4a", true) || dataType.contains("mp4", true) -> "m4a"
                        dataType.contains("aac", true) -> "aac"
                        dataType.contains("ogg", true) -> "ogg"
                        dataType.contains("wav", true) -> "wav"
                        else -> "mp3"
                    }
                    val file = File(replacementsDir, "$id.$extension")
                    file.writeBytes(it)
                    file.name
                }
                if (name != null) audioCounter[0]++
                name
            } else {
                val candidate = fileName ?: dataName
                when {
                    candidate != null && File(replacementsDir, candidate).exists() -> candidate
                    existingName != null -> existingName
                    else -> null
                }
            }
            val record = LocalTrackRecord(
                id = id,
                fileName = resolvedName,
                priority = priority ?: "local",
            )
            if (index >= 0) records[index] = record else records += record
        }
        reader.endArray()
        return count
    }

    private fun <T> decodeMap(reader: JsonReader, serializer: KSerializer<T>): Map<String, T> =
        json.decodeFromJsonElement(
            MapSerializer(String.serializer(), serializer),
            readJsonElement(reader),
        )

    private fun <T> decodeList(reader: JsonReader, serializer: KSerializer<T>): List<T> =
        json.decodeFromJsonElement(
            ListSerializer(serializer),
            readJsonElement(reader),
        )

    /** Превращает текущий JSON-токен в дерево. Используется только для небольших секций. */
    private fun readJsonElement(reader: JsonReader): JsonElement = when (reader.peek()) {
        JsonToken.BEGIN_OBJECT -> {
            val map = LinkedHashMap<String, JsonElement>()
            reader.beginObject()
            while (reader.hasNext()) map[reader.nextName()] = readJsonElement(reader)
            reader.endObject()
            JsonObject(map)
        }
        JsonToken.BEGIN_ARRAY -> {
            val list = mutableListOf<JsonElement>()
            reader.beginArray()
            while (reader.hasNext()) list += readJsonElement(reader)
            reader.endArray()
            JsonArray(list)
        }
        JsonToken.STRING -> JsonPrimitive(reader.nextString())
        JsonToken.NUMBER -> {
            val raw = reader.nextString()
            raw.toLongOrNull()?.let { JsonPrimitive(it) } ?: JsonPrimitive(raw.toDouble())
        }
        JsonToken.BOOLEAN -> JsonPrimitive(reader.nextBoolean())
        JsonToken.NULL -> {
            reader.nextNull()
            JsonNull
        }
        else -> {
            reader.skipValue()
            JsonNull
        }
    }

    /** Импорт правил из десктопного формата fckcensor_rules.json.
     *
     * Формат: [{"artist": "...", "title": "...", "uri": "content://...", "name": "..."}]
     * Правила совпадают в рантайме по паре артист + название (без привязки к id Яндекса).
     */
    suspend fun importDesktopRules(text: String): LocalConfigResult = withContext(Dispatchers.IO) {
        val rules = runCatching {
            val array = org.json.JSONArray(text)
            (0 until array.length()).mapNotNull { index ->
                val obj = array.getJSONObject(index)
                DesktopTrackRule(
                    artist = obj.optString("artist", ""),
                    title = obj.optString("title", ""),
                    uri = obj.optString("uri", null),
                    name = obj.optString("name", null),
                )
            }
        }.getOrNull() ?: return@withContext LocalConfigResult.Error("Файл не является корректным JSON-массивом правил.")

        if (rules.isEmpty()) {
            return@withContext LocalConfigResult.Error("В файле нет правил.")
        }

        // Копируем аудио-файлы из content:// uri во внутреннюю папку подмен.
        var audioCopied = 0
        val resolved = rules.mapNotNull { rule ->
            var fileName = rule.name
            if (fileName.isNullOrBlank()) {
                fileName = "${rule.artist} - ${rule.title}".replace(Regex("[\\\\/:*?\"<>|]"), "_") + ".mp3"
            }
            var resolvedUri = rule.uri
            rule.uri?.let { uriStr ->
                val uri = android.net.Uri.parse(uriStr)
                if (uri.scheme == "content") {
                    runCatching {
                        val input = context.contentResolver.openInputStream(uri) ?: return@runCatching null
                        val target = File(SettingsStore.replacementsDir(context), fileName)
                        input.use { inputStream ->
                            target.outputStream().use { outputStream ->
                                inputStream.copyTo(outputStream)
                            }
                        }
                        resolvedUri = target.toURI().toString()
                        audioCopied++
                    }
                }
            }
            DesktopTrackRule(
                artist = rule.artist,
                title = rule.title,
                uri = resolvedUri,
                name = fileName,
            )
        }

        _desktopRules = resolved
        val tables = _tables.value.copy(desktop_rules = resolved)
        setTables(tables)
        saveDesktopRules()

        return@withContext LocalConfigResult.Success(imported = resolved.size, audioFiles = audioCopied)
    }

    private suspend fun saveDesktopRules() = withContext(Dispatchers.IO) {
        runCatching {
            val array = org.json.JSONArray()
            _desktopRules.forEach { rule ->
                val obj = org.json.JSONObject()
                obj.put("artist", rule.artist)
                obj.put("title", rule.title)
                rule.uri?.let { obj.put("uri", it) }
                rule.name?.let { obj.put("name", it) }
                array.put(obj)
            }
            desktopRulesFile.writeText(array.toString())
        }.onFailure { Log.w(TAG, "не удалось сохранить desktop-правила", it) }
    }

    /** Находит правило подмены по артисту и названию (без учёта регистра). */
    fun findDesktopRule(artist: String, title: String): DesktopTrackRule? {
        return _desktopRules.firstOrNull { rule ->
            rule.artist.equals(artist, ignoreCase = true) && rule.title.equals(title, ignoreCase = true)
        }
    }

    /** Находит правило подмены для трека: совпадение по любому из артистов и названию. */
    fun findDesktopRuleForTrack(track: Track): DesktopTrackRule? {
        return _desktopRules.firstOrNull { rule ->
            track.artists.any { it.name.equals(rule.artist, ignoreCase = true) } &&
                track.title.equals(rule.title, ignoreCase = true)
        }
    }

    /** file:// или content:// URL аудио-замены из desktop-правил, или null. */
    fun desktopAudioReplacement(track: Track): String? {
        val rule = findDesktopRuleForTrack(track) ?: return null
        val uri = rule.uri ?: return null
        // Принимаем как file:// (внутренние файлы), так и content:// (SAF URI из десктопного аддона).
        return if (uri.startsWith("file://") || uri.startsWith("content://")) uri else null
    }

    /** Метаданные-подмена из desktop-правил, или null. */
    fun desktopTrackSpoof(track: Track): LocalTrackSpoof? {
        val rule = findDesktopRuleForTrack(track) ?: return null
        val artists = if (rule.artist.isNotBlank()) listOf(Artist(name = rule.artist)) else null
        return LocalTrackSpoof(
            title = rule.title.ifBlank { null },
            artists = artists,
            coverUri = null,
            error = null,
            available = true,
        )
    }

    /**
     * Экспорт локального конфига в общем с десктопом формате.
     *
     * По умолчанию аудио не встраивается: конфиг содержит все записи треков,
     * названия, обложки и правила, занимает килобайты и сохраняется мгновенно.
     * [includeAudio] = true добавляет аудио в base64 — файл получается на
     * сотни мегабайт (полностью переносимый бэкап).
     *
     * Пишем потоково и периодически сбрасываем буфер, чтобы SAF-файл не
     * выглядел как «0 байт» во время долгого экспорта.
     */
    suspend fun exportConfigTo(
        output: OutputStream,
        includeAudio: Boolean = false,
        onProgress: ((Long) -> Unit)? = null,
    ) = withContext(Dispatchers.IO) {
        val local = _tables.value
        val writer = android.util.JsonWriter(
            java.io.BufferedWriter(OutputStreamWriter(output, java.nio.charset.StandardCharsets.UTF_8)),
        )
        writer.setIndent("  ")
        writer.beginObject()
        writer.name("format").value(LocalConfigFile.FORMAT)
        writer.name("version").value(1)
        writer.name("app").value("FckCensor")
        writer.name("addonVersion").value("android")
        writer.name("exportedAt").value(
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).format(Date()),
        )
        writer.name("tables").beginObject()
        // Сразу отдаём заголовок в файл: даже долгий экспорт с аудио больше
        // не выглядит как пустой файл в проводнике.
        writer.flush()

        // Аудио-подмены: по одному файлу за раз.
        writer.name("tracks").beginArray()
        var audioBytes = 0L
        for (record in local.tracks) {
            val audio = record.fileName
                ?.let { File(SettingsStore.replacementsDir(context), it) }
                ?.takeIf { it.exists() }
            writer.beginObject()
            writer.name("id").value(record.id)
            writer.name("priority").value(record.priority)
            record.fileName?.let { writer.name("fileName").value(it) }
            if (includeAudio && audio != null) {
                val bytes = audio.readBytes()
                writer.name("data").beginObject()
                writer.name("__fckCensorFile").value(true)
                writer.name("kind").value("file")
                writer.name("name").value(audio.name)
                writer.name("type").value(audioMime(audio.name))
                writer.name("data").value(
                    android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP),
                )
                writer.endObject()
                audioBytes += bytes.size
                onProgress?.invoke(audioBytes)
                // Отдаём очередной трек в поток, чтобы проводник видел рост файла.
                writer.flush()
            }
            writer.endObject()
        }
        writer.endArray()

        writer.name("track_spoofs").beginObject()
        for ((id, spoof) in local.track_spoofs) {
            writer.name(id)
            writeJsonElement(writer, json.encodeToJsonElement(LocalTrackSpoof.serializer(), spoof))
        }
        writer.endObject()

        writer.name("album_spoofs").beginObject()
        for ((id, spoof) in local.album_spoofs) {
            writer.name(id)
            writeJsonElement(writer, json.encodeToJsonElement(LocalAlbumSpoof.serializer(), spoof))
        }
        writer.endObject()

        writer.name("artists_spoofs").beginObject()
        for ((id, spoof) in local.artists_spoofs) {
            writer.name(id)
            writeJsonElement(writer, json.encodeToJsonElement(LocalArtistSpoof.serializer(), spoof))
        }
        writer.endObject()

        writer.name("artists_insertions").beginObject()
        for ((id, insertions) in local.artists_insertions) {
            writer.name(id)
            writeJsonElement(writer, json.encodeToJsonElement(ArtistInsertions.serializer(), insertions))
        }
        writer.endObject()

        // Обложки подмен: встраиваем файл, чтобы конфиг был переносимым.
        writer.name("cover_data").beginObject()
        for ((id, spoof) in local.track_spoofs) {
            val file = replacementFile(spoof.coverUri) ?: continue
            if (!file.exists()) continue
            writer.name(id).beginObject()
            writer.name("__fckCensorFile").value(true)
            writer.name("kind").value("file")
            writer.name("name").value(file.name)
            writer.name("type").value(coverMime(file.name))
            writer.name("data").value(
                android.util.Base64.encodeToString(file.readBytes(), android.util.Base64.NO_WRAP),
            )
            writer.endObject()
        }
        writer.endObject()

        writer.name("desktop_rules").beginArray()
        for (rule in local.desktop_rules) {
            writeJsonElement(writer, json.encodeToJsonElement(DesktopTrackRule.serializer(), rule))
        }
        writer.endArray()

        writer.endObject() // tables

        // Понятная человеку сводка: что и на что заменено.
        writer.name("replacements").beginArray()
        for ((id, spoof) in local.track_spoofs) {
            if (!spoof.hasReplacement) continue
            writer.beginObject()
            writer.name("id").value(id)
            spoof.title?.let { writer.name("title").value(it) }
            spoof.originalTitle?.let { writer.name("originalTitle").value(it) }
            spoof.coverUri?.let {
                writer.name("cover").value(replacementFile(it)?.name ?: it)
            }
            spoof.originalCoverUri?.let { writer.name("originalCover").value(it) }
            spoof.artists?.let { artists ->
                writer.name("artists").beginArray()
                for (a in artists) writer.value(a.name)
                writer.endArray()
            }
            writer.endObject()
        }
        writer.endArray()

        writer.endObject()
        writer.flush()
    }

    private fun writeJsonElement(writer: android.util.JsonWriter, element: JsonElement) {
        when (element) {
            is JsonNull -> writer.nullValue()
            is JsonObject -> {
                writer.beginObject()
                for ((key, value) in element) {
                    writer.name(key)
                    writeJsonElement(writer, value)
                }
                writer.endObject()
            }
            is JsonArray -> {
                writer.beginArray()
                for (item in element) writeJsonElement(writer, item)
                writer.endArray()
            }
            is JsonPrimitive -> {
                if (element.isString) {
                    writer.value(element.content)
                } else {
                    val content = element.content
                    when {
                        content == "true" || content == "false" -> writer.value(content.toBoolean())
                        content.toLongOrNull() != null -> writer.value(content.toLong())
                        content.toDoubleOrNull() != null -> writer.value(content.toDouble())
                        else -> writer.value(content)
                    }
                }
            }
        }
    }

    /** Файл локальной подмены по `file:` URI (только внутри папки replacements). */
    private fun replacementFile(uri: String?): File? {
        if (uri == null || !uri.startsWith("file:")) return null
        val path = runCatching { Uri.parse(uri).path }.getOrNull() ?: return null
        val file = File(path)
        return if (file.parentFile == SettingsStore.replacementsDir(context)) file else null
    }

    private fun audioMime(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "flac" -> "audio/flac"
        "m4a", "mp4" -> "audio/mp4"
        "aac" -> "audio/aac"
        "ogg" -> "audio/ogg"
        "wav" -> "audio/wav"
        else -> "audio/mpeg"
    }

    private fun coverMime(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "png" -> "image/png"
        "webp" -> "image/webp"
        else -> "image/jpeg"
    }

    companion object {
        private const val TAG = "FckCensor"

        /** Версия аддона, формат данных которого понимаем (supportedVersions). */
        private const val COMPAT_VERSION = "2.0.0"

        private val VERSION_CONSTRAINT =
            Regex("""^(>=|<=|!=|[><=^~])?\s*(\d+(?:\.\d+)*)$""")

        /** Список автоматических подмен: база Hazzz895 (как было раньше). */
        const val REMOTE_LIST_URL =
            "https://raw.githubusercontent.com/Hazzz895/FckCensorData/main/list_v2.json"

        /** Дополнительный список F_ckCensor (fcensor-data/FkCensorData). */
        const val FK_REMOTE_LIST_URL =
            "https://raw.githubusercontent.com/fcensor-data/FkCensorData/refs/heads/main/list_v2.json"
    }
}

sealed interface LocalConfigResult {
    data class Success(val imported: Int, val audioFiles: Int) : LocalConfigResult
    data class Error(val message: String) : LocalConfigResult
}