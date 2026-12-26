package com.ymusicfree.data

import com.ymusicfree.data.model.HistoryDay
import java.time.LocalDate

/**
 * Окно хранения истории прослушиваний: не больше 30 дней.
 *
 * История кэшируется на диск и догружает полные модели треков по датам,
 * поэтому без ограничения вкладка «История» со временем раздувала бы кэш
 * и количество сетевых запросов. Старые дни отбрасываются и при чтении,
 * и при записи, и при разборе ответа сервера.
 */
object HistoryWindow {
    const val MAX_DAYS: Long = 30L

    /** Самая ранняя дата, которая ещё попадает в окно (включительно). */
    fun cutoff(today: LocalDate = LocalDate.now()): LocalDate = today.minusDays(MAX_DAYS - 1)

    /** Попадает ли дата `yyyy-MM-dd` в последние 30 дней. */
    fun contains(date: String, today: LocalDate = LocalDate.now()): Boolean {
        val parsed = runCatching { LocalDate.parse(date.take(10)) }.getOrNull() ?: return false
        return !parsed.isBefore(cutoff(today))
    }

    /** Оставляет только дни за последние 30 дней, новые сверху. */
    fun filter(days: List<HistoryDay>, today: LocalDate = LocalDate.now()): List<HistoryDay> =
        days.filter { contains(it.date, today) }.sortedByDescending { it.date }
}
