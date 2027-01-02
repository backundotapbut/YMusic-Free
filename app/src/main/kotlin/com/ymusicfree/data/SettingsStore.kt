package com.ymusicfree.data

import android.content.Context
import android.content.res.Configuration
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.File

/** Поведение при потере интернета. */
enum class OfflineBehaviour {
    RANDOM_DOWNLOADED,
    PAUSE,
    ONLY_DOWNLOADED,
}

/** Что делать, когда очередь закончилась. */
enum class QueueEndBehaviour {
    /** Продолжить «Моей волной» (онлайн), при отсутствии сети — офлайн-сценарий. */
    WAVE,

    /** Сразу применить офлайн-сценарий. */
    OFFLINE,

    /** Просто остановиться. */
    PAUSE,

    /** Повторить очередь с начала. */
    REPEAT,
}

/** Приоритет подмен аудио: локальный файл или удалённый источник. */
enum class ReplacementPrioritySetting {
    LOCAL,
    REMOTE,
}

/** Стиль отрисовки волны. */
enum class WaveStyle {
    BARS,
    LINE,
    BOTH,
}

data class AppSettings(
    val censorshipBypassEnabled: Boolean = true,
    val censorshipRemoteEnabled: Boolean = true,
    val censorshipLocalEnabled: Boolean = true,
    val censorshipPriority: ReplacementPrioritySetting = ReplacementPrioritySetting.LOCAL,
    val censorshipOriginalsSaved: Boolean = false,
    val censorshipShowIndicator: Boolean = true,
    val offlineBehaviour: OfflineBehaviour = OfflineBehaviour.RANDOM_DOWNLOADED,
    val queueEndBehaviour: QueueEndBehaviour = QueueEndBehaviour.WAVE,
    val preloadEnabled: Boolean = true,
    val preloadCount: Int = 3,
    val downloadQuality: String = "hq",
    val downloadWifiOnly: Boolean = false,
    val waveEnabled: Boolean = true,
    val waveColorSource: String = "cover",
    val waveSensitivity: Float = 1.0f,
    val waveEnergy: Float = 1.0f,      // сила реакции на энергию трека (0..2)
    val waveSize: Float = 100f,        // размер волны в процентах (30..300)
    val waveStyle: WaveStyle = WaveStyle.BOTH,
    val waveMood: String = "active",
    val waveDiversity: String = "favorite",
    val waveLanguage: String = "any",
    val audioQuality: String = "hq",
    val station: String = "user:onyourwave",
    val syncLyrics: Boolean = true,
    val lyricsSource: String = "auto",
    val showLyricsSource: Boolean = true,
    val autoLoadLyrics: Boolean = true,
    val themeGlass: Boolean = true,
    val glassAlpha: Int = 2,
    val cornerRadius: Int = 18,
    val reduceMotion: Boolean = false,
    val showMiniProgress: Boolean = true,
    val seekStepSeconds: Int = 10,
    /** Задержка перед запуском поиска по плейлисту после ввода, мс. */
    val playlistSearchDebounceMs: Int = 500,
    val keepScreenOn: Boolean = false,
    val downloadPath: String = "",
    val autoplayOnLaunch: Boolean = false,
    /** Максимальное количество одновременно скачиваемых треков. */
    val maxConcurrentDownloads: Int = 3,
    /** Ручной офлайн-режим: если пользователь включил сам — автовозврат в онлайн заблокирован. */
    val manualOffline: Boolean = false,
    /** Светлая тема интерфейса. */
    val themeLight: Boolean = false,
    /** Показывать несколько строчек текста трека в полноэкранном плеере (вне режима лирики). */
    val showTrackTextInPlayer: Boolean = false,
    /** Спрашивать подтверждение перед снятием лайка или постановкой дизлайка. */
    val confirmLikeDislike: Boolean = false,
    /** Показывать название альбома в строках треков (по умолчанию скрыто). */
    val showAlbumNames: Boolean = false,
    /** Показывать в строках треков облачко «в кэше» (по умолчанию скрыто). */
    val showCacheState: Boolean = false,
    /** Показывать в строках треков значок загрузки слева от «трёх точек» (по умолчанию скрыто). */
    val showDownloadIcon: Boolean = false,
    /**
     * Компактное окно входа: когда код уже получен и идёт только ожидание
     * автоматического входа, показывать небольшую плашку внизу вместо
     * полноразмерной карточки. По умолчанию включено.
     */
    val compactLogin: Boolean = true,
    /** Показывать вкладку «Тренды» (коллекция) в нижней навигации. По умолчанию включена. */
    val showTrendsTab: Boolean = true,
    /** Через сколько мс после ручной прокрутки текста вернуть автопрокрутку (0 — сразу). */
    val lyricsScrollResetMs: Int = 3000,
    /**
     * Задержка текста при выводе звука на Bluetooth (мс): компенсирует задержку
     * соединения. Действует только при активном Bluetooth-выходе.
     */
    val lyricsBluetoothDelayMs: Int = 150,
    /** Автоматически включать задержку текста при выводе звука на Bluetooth-устройство. */
    val lyricsBluetoothAuto: Boolean = true,
    /** Размывать строки текста по мере удаления от активной (по умолчанию включено). */
    val lyricsBlurEnabled: Boolean = true,
    /** Сила размытия в процентах (50..200, 100 — штатная). */
    val lyricsBlurStrength: Int = 100,
    /** Тип нарастания размытия: linear / smooth / stepped. */
    val lyricsBlurCurve: String = "smooth",
    /** Сколько строк с каждой стороны от активной размывается (1..6). */
    val lyricsBlurDepth: Int = 5,
    /**
     * Эффект при паузе/продолжении трека:
     * "none" — без эффекта, "fade" — затухание громкости, "slowdown" — замедление,
     * "underwater" — эквализация/фильтрация «как под водой». По умолчанию "none".
     */
    val pauseResumeEffect: String = "none",
    /** Режим окрашивания волны: multi — палитра обложки, single — один доминирующий цвет, rainbow — радуга. */
    val waveColorMode: String = "multi",
    val waveColorBrightness: Int = 100,       // 0..200 %
    val waveColorContrast: Int = 100,         // 50..200 %
    val waveColorSaturation: Int = 100,       // 0..200 %
    val waveColorHueShift: Int = 0,           // -180..180 градусов
    val waveColorMinSaturation: Int = 5,      // порог отбора цветов обложки, %
    val waveColorMinLightness: Int = 3,       // нижний порог светлоты, %
    val waveColorMaxLightness: Int = 98,      // верхний порог светлоты, %
    val waveColorLightnessMin: Int = 0,       // ограничение светлоты результата, %
    val waveColorLightnessMax: Int = 100,
    /** Коэффициент интенсивности отклика волны на звук, 0..250 % (130 % — штатное значение). */
    val waveIntensity: Int = 100,
    /** Автоматически усиливать тихие участки (динамическая энергия). */
    val waveDynamicEnergy: Boolean = true,
    /** Плавное сглаживание атаки/затухания спектра. */
    val waveSmoothDynamics: Boolean = false,
    /** Коэффициент сглаживания 0..90 % (больше — плавнее). */
    val waveSmoothing: Int = 20,
    /** Множитель скорости движения Vibe-волны, 30..300 % (100 % — штатная скорость). */
    val waveMotionSpeed: Int = 130,
    /** Волна на главной во всю ширину экрана: без боковых отступов 16 dp. */
    val waveFullBleed: Boolean = true,
    /**
     * Знаки объединения (ИЛИ) в поисковом запросе, слитно, например "/,|".
     * По умолчанию "/": запрос «a / b» ищет треки, где есть «a» или «b».
     * Буквы, цифры и пробелы не допускаются.
     */
    val searchUnionSeparators: String = "/",
    /**
     * Дополнительные знаки пересечения (И), слитно. По умолчанию пусто:
     * весь запрос и так работает как пересечение (пробел, запятая, дефис и т. д.).
     */
    val searchIntersectionSeparators: String = "",
    /** Частота обновления волны, кадров в секунду (15..60). */
    val waveFps: Int = 60,
    /** Разрешение буфера волны: 540, 720 или 1080. */
    val waveResolution: String = "720",
    /** Треки, для которых принудительно отключена любая подмена (играет оригинал). */
    val spoofDisabledTrackIds: Set<String> = emptySet(),
    /**
     * Фолбэк фона полноэкранного плеера, когда аппаратное размытие обложки
     * недоступно (API < 31): "color" — только цветной градиент, "cover" —
     * градиент + заранее размытая обложка низкого разрешения, если доступна.
     */
    val fullscreenBgFallback: String = "color",
    /** Свёрнутые категории на экране настроек (id разделов). */
    val collapsedSettingsSections: Set<String> = setOf(WAVE_ANIMATION_SECTION),
    /** Свёрнутые секции на экране плейлистов (id секций). */
    val collapsedPlaylistSections: Set<String> = emptySet(),
) {
    companion object {
        const val WAVE_ANIMATION_SECTION = "wave_animation"
    }
    /** Код качества для get-file-info. */
    val streamQuality: String
        get() = when (audioQuality) {
            "normal" -> "normal"
            "high" -> "high"
            "lossless" -> "lossless"
            else -> "hq"
        }
}

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/** Настройки приложения: цензура/офлайн/предзагрузка/волна/лирика/оформление. */
class SettingsStore(private val context: Context) {

    private object Keys {
        val CENSOR_BYPASS = booleanPreferencesKey("censor_bypass")
        val CENSOR_REMOTE = booleanPreferencesKey("censor_remote")
        val CENSOR_LOCAL = booleanPreferencesKey("censor_local")
        val CENSOR_PRIORITY = stringPreferencesKey("censor_priority")
        val CENSOR_SAVE_ORIGINALS = booleanPreferencesKey("censor_save_originals")
        val CENSOR_SHOW_INDICATOR = booleanPreferencesKey("censor_show_indicator")
        val OFFLINE_BEHAVIOUR = stringPreferencesKey("offline_behaviour")
        val QUEUE_END = stringPreferencesKey("queue_end")
        val PRELOAD_ENABLED = booleanPreferencesKey("preload_enabled")
        val PRELOAD_COUNT = intPreferencesKey("preload_count")
        val DOWNLOAD_QUALITY = stringPreferencesKey("download_quality")
        val DOWNLOAD_WIFI_ONLY = booleanPreferencesKey("download_wifi_only")
        val WAVE_ENABLED = booleanPreferencesKey("wave_enabled")
        val WAVE_COLOR_SOURCE = stringPreferencesKey("wave_color_source")
        val WAVE_SENSITIVITY = intPreferencesKey("wave_sensitivity")
        val WAVE_ENERGY = intPreferencesKey("wave_energy")
        val WAVE_SIZE = intPreferencesKey("wave_size")
        val WAVE_STYLE = stringPreferencesKey("wave_style")
        val AUDIO_QUALITY = stringPreferencesKey("audio_quality")
        val STATION = stringPreferencesKey("station")
        val WAVE_DIVERSITY = stringPreferencesKey("wave_diversity")
        val WAVE_MOOD = stringPreferencesKey("wave_mood")
        val WAVE_LANGUAGE = stringPreferencesKey("wave_language")
        val SYNC_LYRICS = booleanPreferencesKey("sync_lyrics")
        val LYRICS_SOURCE = stringPreferencesKey("lyrics_source")
        val SHOW_LYRICS_SOURCE = booleanPreferencesKey("show_lyrics_source")
        val AUTO_LOAD_LYRICS = booleanPreferencesKey("auto_load_lyrics")
        val THEME_GLASS = booleanPreferencesKey("theme_glass")
        val GLASS_ALPHA = intPreferencesKey("glass_alpha")
        val CORNER_RADIUS = intPreferencesKey("corner_radius")
        val REDUCE_MOTION = booleanPreferencesKey("reduce_motion")
        val SHOW_MINI_PROGRESS = booleanPreferencesKey("show_mini_progress")
        val SEEK_STEP = intPreferencesKey("seek_step")
        val PLAYLIST_SEARCH_DEBOUNCE = intPreferencesKey("playlist_search_debounce_ms")
        val KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
        val DOWNLOAD_PATH = stringPreferencesKey("download_path")
        val MAX_CONCURRENT_DOWNLOADS = intPreferencesKey("max_concurrent_downloads")
        val AUTOPLAY_ON_LAUNCH = booleanPreferencesKey("autoplay_on_launch")
        val MANUAL_OFFLINE = booleanPreferencesKey("manual_offline")
        val THEME_LIGHT = booleanPreferencesKey("theme_light")
        val SHOW_TRACK_TEXT_IN_PLAYER = booleanPreferencesKey("show_track_text_in_player")
        val CONFIRM_LIKE_DISLIKE = booleanPreferencesKey("confirm_like_dislike")
        val SHOW_ALBUM_NAMES = booleanPreferencesKey("show_album_names")
        val SHOW_CACHE_STATE = booleanPreferencesKey("show_cache_state")
        val SHOW_DOWNLOAD_ICON = booleanPreferencesKey("show_download_icon")
        val COMPACT_LOGIN = booleanPreferencesKey("compact_login")
        val SHOW_TRENDS_TAB = booleanPreferencesKey("show_trends_tab")
        val LYRICS_SCROLL_RESET_MS = intPreferencesKey("lyrics_scroll_reset_ms")
        val LYRICS_BLUETOOTH_DELAY_MS = intPreferencesKey("lyrics_bluetooth_delay_ms")
        val LYRICS_BLUETOOTH_AUTO = booleanPreferencesKey("lyrics_bluetooth_auto")
        val LYRICS_BLUR_ENABLED = booleanPreferencesKey("lyrics_blur_enabled")
        val LYRICS_BLUR_STRENGTH = intPreferencesKey("lyrics_blur_strength")
        val LYRICS_BLUR_CURVE = stringPreferencesKey("lyrics_blur_curve")
        val LYRICS_BLUR_DEPTH = intPreferencesKey("lyrics_blur_depth")
        val PAUSE_RESUME_EFFECT = stringPreferencesKey("pause_resume_effect")
        val WAVE_COLOR_MODE = stringPreferencesKey("wave_color_mode")
        val WAVE_COLOR_BRIGHTNESS = intPreferencesKey("wave_color_brightness")
        val WAVE_COLOR_CONTRAST = intPreferencesKey("wave_color_contrast")
        val WAVE_COLOR_SATURATION = intPreferencesKey("wave_color_saturation")
        val WAVE_COLOR_HUE_SHIFT = intPreferencesKey("wave_color_hue_shift")
        val WAVE_COLOR_MIN_SATURATION = intPreferencesKey("wave_color_min_saturation")
        val WAVE_COLOR_MIN_LIGHTNESS = intPreferencesKey("wave_color_min_lightness")
        val WAVE_COLOR_MAX_LIGHTNESS = intPreferencesKey("wave_color_max_lightness")
        val WAVE_COLOR_LIGHTNESS_MIN = intPreferencesKey("wave_color_lightness_min")
        val WAVE_COLOR_LIGHTNESS_MAX = intPreferencesKey("wave_color_lightness_max")
        val WAVE_INTENSITY = intPreferencesKey("wave_intensity")
        val WAVE_DYNAMIC_ENERGY = booleanPreferencesKey("wave_dynamic_energy")
        val WAVE_SMOOTH_DYNAMICS = booleanPreferencesKey("wave_smooth_dynamics")
        val WAVE_SMOOTHING = intPreferencesKey("wave_smoothing")
        val WAVE_MOTION_SPEED = intPreferencesKey("wave_motion_speed")
        val WAVE_FULL_BLEED = booleanPreferencesKey("wave_full_bleed")
        val SEARCH_UNION_SEPARATORS = stringPreferencesKey("search_union_separators")
        val SEARCH_INTERSECTION_SEPARATORS = stringPreferencesKey("search_intersection_separators")
        val WAVE_FPS = intPreferencesKey("wave_fps")
        val WAVE_RESOLUTION = stringPreferencesKey("wave_resolution")
        val SPOOF_DISABLED_TRACKS = stringPreferencesKey("spoof_disabled_track_ids")
        val FULLSCREEN_BG_FALLBACK = stringPreferencesKey("fullscreen_bg_fallback")
        val COLLAPSED_SETTINGS_SECTIONS = stringPreferencesKey("collapsed_settings_sections")
        val COLLAPSED_PLAYLIST_SECTIONS = stringPreferencesKey("collapsed_playlist_sections")
    }

    val flow: Flow<AppSettings> = context.dataStore.data.map { prefs -> read(prefs) }

    suspend fun current(): AppSettings = flow.first()

    private fun read(prefs: Preferences): AppSettings {
        fun bool(key: Preferences.Key<Boolean>, default: Boolean): Boolean =
            prefs[key] ?: default

        fun int(key: Preferences.Key<Int>, default: Int): Int = prefs[key] ?: default

        fun str(key: Preferences.Key<String>, default: String): String = prefs[key] ?: default

        return AppSettings(
            censorshipBypassEnabled = bool(Keys.CENSOR_BYPASS, true),
            censorshipRemoteEnabled = bool(Keys.CENSOR_REMOTE, true),
            censorshipLocalEnabled = bool(Keys.CENSOR_LOCAL, true),
            censorshipPriority = runCatching {
                ReplacementPrioritySetting.valueOf(str(Keys.CENSOR_PRIORITY, "LOCAL"))
            }.getOrDefault(ReplacementPrioritySetting.LOCAL),
            censorshipOriginalsSaved = bool(Keys.CENSOR_SAVE_ORIGINALS, false),
            censorshipShowIndicator = bool(Keys.CENSOR_SHOW_INDICATOR, true),
            offlineBehaviour = runCatching {
                OfflineBehaviour.valueOf(str(Keys.OFFLINE_BEHAVIOUR, "RANDOM_DOWNLOADED"))
            }.getOrDefault(OfflineBehaviour.RANDOM_DOWNLOADED),
            queueEndBehaviour = runCatching {
                QueueEndBehaviour.valueOf(str(Keys.QUEUE_END, "WAVE"))
            }.getOrDefault(QueueEndBehaviour.WAVE),
            preloadEnabled = bool(Keys.PRELOAD_ENABLED, true),
            preloadCount = int(Keys.PRELOAD_COUNT, 3),
            downloadQuality = str(Keys.DOWNLOAD_QUALITY, "hq"),
            downloadWifiOnly = bool(Keys.DOWNLOAD_WIFI_ONLY, false),
            waveEnabled = bool(Keys.WAVE_ENABLED, true),
            waveColorSource = str(Keys.WAVE_COLOR_SOURCE, "cover"),
            waveSensitivity = int(Keys.WAVE_SENSITIVITY, 100) / 100f,
            waveEnergy = int(Keys.WAVE_ENERGY, 100).coerceIn(0, 200) / 100f,
            waveSize = int(Keys.WAVE_SIZE, 100).coerceIn(30, 300).toFloat(),
            waveStyle = runCatching {
                WaveStyle.valueOf(str(Keys.WAVE_STYLE, "BOTH"))
            }.getOrDefault(WaveStyle.BOTH),
            audioQuality = str(Keys.AUDIO_QUALITY, "hq"),
            station = str(Keys.STATION, "user:onyourwave"),
            waveDiversity = str(Keys.WAVE_DIVERSITY, "favorite"),
            waveMood = str(Keys.WAVE_MOOD, "active"),
            waveLanguage = str(Keys.WAVE_LANGUAGE, "any"),
            syncLyrics = bool(Keys.SYNC_LYRICS, true),
            lyricsSource = str(Keys.LYRICS_SOURCE, "auto"),
            showLyricsSource = bool(Keys.SHOW_LYRICS_SOURCE, true),
            autoLoadLyrics = bool(Keys.AUTO_LOAD_LYRICS, true),
            themeGlass = bool(Keys.THEME_GLASS, true),
            glassAlpha = int(Keys.GLASS_ALPHA, 2).coerceIn(2, 35),
            cornerRadius = int(Keys.CORNER_RADIUS, 18),
            reduceMotion = bool(Keys.REDUCE_MOTION, false),
            showMiniProgress = bool(Keys.SHOW_MINI_PROGRESS, true),
            seekStepSeconds = int(Keys.SEEK_STEP, 10),
            playlistSearchDebounceMs = int(Keys.PLAYLIST_SEARCH_DEBOUNCE, 500).coerceIn(0, 1000),
            keepScreenOn = bool(Keys.KEEP_SCREEN_ON, false),
            downloadPath = str(Keys.DOWNLOAD_PATH, ""),
            autoplayOnLaunch = bool(Keys.AUTOPLAY_ON_LAUNCH, false),
            maxConcurrentDownloads = int(Keys.MAX_CONCURRENT_DOWNLOADS, 3).coerceAtLeast(1),
            manualOffline = bool(Keys.MANUAL_OFFLINE, false),
            // Первый запуск: если пользователь ещё не выбирал тему, берём её
            // из системных настроек (тёмная/светлая).
            themeLight = bool(
                Keys.THEME_LIGHT,
                !((context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                    Configuration.UI_MODE_NIGHT_YES),
            ),
            showTrackTextInPlayer = bool(Keys.SHOW_TRACK_TEXT_IN_PLAYER, false),
            confirmLikeDislike = bool(Keys.CONFIRM_LIKE_DISLIKE, false),
            showAlbumNames = bool(Keys.SHOW_ALBUM_NAMES, false),
            showCacheState = bool(Keys.SHOW_CACHE_STATE, false),
            showDownloadIcon = bool(Keys.SHOW_DOWNLOAD_ICON, false),
            compactLogin = bool(Keys.COMPACT_LOGIN, true),
            showTrendsTab = bool(Keys.SHOW_TRENDS_TAB, true),
            lyricsScrollResetMs = int(Keys.LYRICS_SCROLL_RESET_MS, 3000).coerceIn(0, 15000),
            lyricsBluetoothDelayMs = int(Keys.LYRICS_BLUETOOTH_DELAY_MS, 150).coerceIn(0, 2000),
            lyricsBluetoothAuto = bool(Keys.LYRICS_BLUETOOTH_AUTO, true),
            lyricsBlurEnabled = bool(Keys.LYRICS_BLUR_ENABLED, true),
            lyricsBlurStrength = int(Keys.LYRICS_BLUR_STRENGTH, 100).coerceIn(50, 200),
            lyricsBlurCurve = str(Keys.LYRICS_BLUR_CURVE, "smooth").let {
                if (it in setOf("linear", "smooth", "stepped")) it else "smooth"
            },
            lyricsBlurDepth = int(Keys.LYRICS_BLUR_DEPTH, 5).coerceIn(1, 6),
            pauseResumeEffect = str(Keys.PAUSE_RESUME_EFFECT, "none").let {
                if (it in setOf("none", "fade", "slowdown", "underwater")) it else "none"
            },
            waveColorMode = str(Keys.WAVE_COLOR_MODE, "multi"),
            waveColorBrightness = int(Keys.WAVE_COLOR_BRIGHTNESS, 100).coerceIn(0, 200),
            waveColorContrast = int(Keys.WAVE_COLOR_CONTRAST, 100).coerceIn(50, 200),
            waveColorSaturation = int(Keys.WAVE_COLOR_SATURATION, 100).coerceIn(0, 200),
            waveColorHueShift = int(Keys.WAVE_COLOR_HUE_SHIFT, 0).coerceIn(-180, 180),
            waveColorMinSaturation = int(Keys.WAVE_COLOR_MIN_SATURATION, 5).coerceIn(0, 100),
            waveColorMinLightness = int(Keys.WAVE_COLOR_MIN_LIGHTNESS, 3).coerceIn(0, 100),
            waveColorMaxLightness = int(Keys.WAVE_COLOR_MAX_LIGHTNESS, 98).coerceIn(0, 100),
            waveColorLightnessMin = int(Keys.WAVE_COLOR_LIGHTNESS_MIN, 0).coerceIn(0, 100),
            waveColorLightnessMax = int(Keys.WAVE_COLOR_LIGHTNESS_MAX, 100).coerceIn(0, 100),
            waveIntensity = int(Keys.WAVE_INTENSITY, 100).coerceIn(0, 250),
            waveDynamicEnergy = bool(Keys.WAVE_DYNAMIC_ENERGY, true),
            waveSmoothDynamics = bool(Keys.WAVE_SMOOTH_DYNAMICS, false),
            waveSmoothing = int(Keys.WAVE_SMOOTHING, 20).coerceIn(0, 90),
            waveMotionSpeed = int(Keys.WAVE_MOTION_SPEED, 130).coerceIn(30, 300),
            waveFullBleed = bool(Keys.WAVE_FULL_BLEED, true),
            searchUnionSeparators = SearchMatcher.sanitizeSeparators(
                str(Keys.SEARCH_UNION_SEPARATORS, "/"),
            ),
            searchIntersectionSeparators = SearchMatcher.sanitizeSeparators(
                str(Keys.SEARCH_INTERSECTION_SEPARATORS, ""),
            ),
            waveFps = int(Keys.WAVE_FPS, 60).coerceIn(15, 60),
            waveResolution = str(Keys.WAVE_RESOLUTION, "720"),
            spoofDisabledTrackIds = str(Keys.SPOOF_DISABLED_TRACKS, "")
                .split('\n')
                .filter { it.isNotBlank() }
                .toSet(),
            fullscreenBgFallback = str(Keys.FULLSCREEN_BG_FALLBACK, "color")
                .let { if (it == "cover") "cover" else "color" },
            collapsedSettingsSections = str(Keys.COLLAPSED_SETTINGS_SECTIONS, "__default__").let { raw ->
                if (raw == "__default__") {
                    setOf(AppSettings.WAVE_ANIMATION_SECTION)
                } else {
                    raw.split('\n').filter { it.isNotBlank() }.toSet()
                }
            },
            collapsedPlaylistSections = str(Keys.COLLAPSED_PLAYLIST_SECTIONS, "")
                .split('\n')
                .filter { it.isNotBlank() }
                .toSet(),
        )
    }

    suspend fun update(transform: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        context.dataStore.edit(transform)
    }

    companion object {
        /** Папка скачанных треков. */
        fun downloadsDir(context: Context): File = File(context.filesDir, "downloads").apply { mkdirs() }

        /** Папка локальных подмен FckCensor (аудио-файлы). */
        fun replacementsDir(context: Context): File = File(context.filesDir, "replacements").apply { mkdirs() }

        /** Папка экспорта/импорта конфигов FckCensor. */
        fun configDir(context: Context): File = File(context.filesDir, "configs").apply { mkdirs() }
    }
}
