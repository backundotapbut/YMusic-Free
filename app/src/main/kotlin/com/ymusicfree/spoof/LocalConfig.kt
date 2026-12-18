package com.ymusicfree.spoof

import com.ymusicfree.data.SettingsStore
import java.io.File

/**
 * Работа с файлами локальных подмен и конфигов.
 *
 * Сам движок (`FckCensorEngine`) отвечает за логику, здесь — только файловые
 * операции: копирование выбранного пользователем файла в приватную папку,
 * подготовка имени для файла импорта/экспорта.
 */
object LocalConfigFiles {

    /** Копирует выбранный пользователем файл в `filesDir/replacements` для трека. */
    fun storeReplacementFor(context: android.content.Context, trackId: String, source: File): File {
        val target = File(
            SettingsStore.replacementsDir(context),
            "$trackId.${source.extension.ifBlank { "mp3" }}",
        )
        if (source.absolutePath != target.absolutePath) {
            source.copyTo(target, overwrite = true)
        }
        return target
    }

    /** Временное имя для файла импорта конфига. */
    fun newImportFile(context: android.content.Context): File =
        File(SettingsStore.configDir(context), "fckcensor-import-${System.currentTimeMillis()}.json")
}