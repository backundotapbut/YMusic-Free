package com.ymusicfree.data

import android.content.Context
import android.util.Log
import com.ymusicfree.BuildConfig
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Диагностический журнал «Моей волны» для debug-сборки.
 *
 * Пишет запросы/ответы ротор-API, события feedback и переходы очереди в
 * logcat (тег `WaveTrace`) и в файл `wave_trace.log` в app-specific внешней
 * папке (обычно `/sdcard/Android/data/com.ymusicfree.debug/files/`).
 * В release-сборке полностью выключен. Заголовки авторизации и токены
 * никогда не записываются.
 */
object WaveTrace {
    private const val TAG = "WaveTrace"
    private const val MAX_LOGCAT_CHUNK = 1500
    private const val MAX_FILE_BYTES = 4L * 1024 * 1024

    private val timeFormat = ThreadLocal.withInitial {
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
    }

    @Volatile private var logFile: File? = null

    val enabled: Boolean get() = BuildConfig.DEBUG

    val filePath: String? get() = logFile?.absolutePath

    /** Вызывается один раз при старте процесса; в release ничего не делает. */
    fun init(context: Context) {
        if (!BuildConfig.DEBUG) return
        val dir = runCatching { context.getExternalFilesDir(null) }.getOrNull()
            ?: context.filesDir
        val file = File(dir, "wave_trace.log")
        logFile = file
        log(
            "APP",
            "=== process started: version=${BuildConfig.VERSION_NAME} " +
                "(${BuildConfig.VERSION_CODE}) debug=${BuildConfig.DEBUG} log=${file.absolutePath} ===",
        )
    }

    fun log(event: String, details: String = "") {
        if (!BuildConfig.DEBUG) return
        val timestamp = timeFormat.get()?.format(Date()) ?: ""
        val line = "[$timestamp] $event" + if (details.isNotBlank()) "\n$details" else ""

        // logcat режет слишком длинные сообщения, поэтому пишем частями.
        var start = 0
        while (start < line.length) {
            val end = minOf(start + MAX_LOGCAT_CHUNK, line.length)
            runCatching { Log.i(TAG, line.substring(start, end)) }
            start = end
        }

        val file = logFile ?: return
        synchronized(this) {
            runCatching {
                file.parentFile?.mkdirs()
                if (file.exists() && file.length() > MAX_FILE_BYTES) {
                    val backup = File(file.parentFile, "wave_trace.prev.log")
                    runCatching { backup.delete() }
                    runCatching { file.renameTo(backup) }
                }
                file.appendText(line + "\n", Charsets.UTF_8)
            }
        }
    }

    fun truncate(value: String, max: Int = 6000): String {
        if (value.length <= max) return value
        return value.take(max) + "...[truncated, total ${value.length} chars]"
    }
}
