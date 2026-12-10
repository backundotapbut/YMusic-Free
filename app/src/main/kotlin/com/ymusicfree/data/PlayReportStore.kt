package com.ymusicfree.data

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Надёжная очередь отчётов `/plays` на диске.
 *
 * START и END хранятся до тех пор, пока сервер не подтвердит приём. Поэтому
 * прослушивание, начатое или законченное без сети (или при очень плохом
 * соединении), не теряется: отчёты уйдут при следующей попытке.
 *
 * Порядок строго по добавлению: сервер должен получить START раньше END
 * с тем же `playId`.
 */
class PlayReportStore(context: Context) {

    private val file = File(context.filesDir, "pending_plays.json")
    private val fileMutex = Mutex()
    private val flushMutex = Mutex()

    /** Сохраняет отчёт в очередь. */
    suspend fun add(type: String, playId: String, payload: JSONObject) {
        fileMutex.withLock {
            withContext(Dispatchers.IO) {
                val events = read()
                val seq = (events.maxOfOrNull { it.seq } ?: 0L) + 1L
                events += PendingPlay(
                    seq = seq,
                    type = type,
                    playId = playId,
                    createdAt = System.currentTimeMillis(),
                    payload = payload.toString(),
                )
                // Защита от бесконечного роста, если сервер долго недоступен.
                write(events.takeLast(MAX_EVENTS))
                Log.d(TAG, "queued $type playId=$playId pending=${events.size}")
            }
        }
    }

    /**
     * Отправляет очередь по порядку. При первой сетевой ошибке останавливается:
     * следующий запуск продолжит с этого же отчёта. Ответы 4xx считаются
     * окончательным отказом и удаляются, чтобы не блокировать очередь.
     *
     * @return true, если очередь пуста.
     */
    suspend fun flush(send: suspend (JSONObject) -> PlaySendResult): Boolean =
        flushMutex.withLock {
            while (true) {
                val event = fileMutex.withLock {
                    withContext(Dispatchers.IO) { read().firstOrNull() }
                } ?: return@withLock true
                val result = runCatching {
                    send(JSONObject(event.payload))
                }.getOrElse { PlaySendResult.RETRY }
                when (result) {
                    PlaySendResult.SENT -> {
                        remove(event.seq)
                        Log.d(TAG, "sent ${event.type} playId=${event.playId}")
                    }
                    PlaySendResult.REJECTED -> {
                        remove(event.seq)
                        Log.w(TAG, "dropped ${event.type} playId=${event.playId}: rejected")
                    }
                    PlaySendResult.RETRY -> {
                        Log.d(TAG, "retry ${event.type} playId=${event.playId}: no connection")
                        return@withLock false
                    }
                }
            }
            @Suppress("UNREACHABLE_CODE")
            false
        }

    /** Есть ли что отправлять (для периодической попытки). */
    suspend fun hasPending(): Boolean = fileMutex.withLock {
        withContext(Dispatchers.IO) { read().isNotEmpty() }
    }

    private suspend fun remove(seq: Long) {
        fileMutex.withLock {
            withContext(Dispatchers.IO) {
                write(read().filterNot { it.seq == seq })
            }
        }
    }

    private fun read(): MutableList<PendingPlay> {
        if (!file.exists()) return mutableListOf()
        return runCatching {
            val array = JSONArray(file.readText())
            MutableList(array.length()) { index ->
                val obj = array.getJSONObject(index)
                PendingPlay(
                    seq = obj.optLong("seq"),
                    type = obj.optString("type"),
                    playId = obj.optString("playId"),
                    createdAt = obj.optLong("createdAt"),
                    payload = obj.optString("payload"),
                )
            }
        }.getOrElse {
            Log.w(TAG, "не удалось прочитать очередь: ${it.message}")
            mutableListOf()
        }
    }

    private fun write(events: List<PendingPlay>) {
        runCatching {
            val array = JSONArray()
            events.forEach { event ->
                array.put(
                    JSONObject()
                        .put("seq", event.seq)
                        .put("type", event.type)
                        .put("playId", event.playId)
                        .put("createdAt", event.createdAt)
                        .put("payload", event.payload),
                )
            }
            // Пишем через временный файл, чтобы обрыв не оставил половину JSON.
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(array.toString())
            if (file.exists()) file.delete()
            tmp.renameTo(file)
        }.onFailure { Log.w(TAG, "не удалось сохранить очередь: ${it.message}") }
    }

    private data class PendingPlay(
        val seq: Long,
        val type: String,
        val playId: String,
        val createdAt: Long,
        val payload: String,
    )

    private companion object {
        const val TAG = "PlayReports"
        const val MAX_EVENTS = 500
    }
}

/** Результат отправки одного отчёта `/plays`. */
enum class PlaySendResult {
    /** Сервер принял отчёт. */
    SENT,
    /** Сеть недоступна или сервер временно ответил 5xx — повторить позже. */
    RETRY,
    /** Сервер отклонил данные (4xx) — повторять бессмысленно. */
    REJECTED,
}
