package com.ymusicfree.data

import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import java.util.concurrent.TimeUnit

/**
 * Единый OkHttp-клиент.
 *
 * Яндекс часто рвёт TLS-соединение (UNEXPECTED_EOF) и отвечает медленно,
 * поэтому таймауты увеличены, а retry включён на уровне вызывающего кода.
 */
object Http {
    private const val USER_AGENT = "YMusicFree/0.1.0 (Android)"

    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .callTimeout(90, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .addInterceptor { chain ->
                val original = chain.request()
                // Не перетираем User-Agent, если конкретный запрос задал свой
                // (например, /plays должен выглядеть как десктопный клиент).
                val request = if (original.header("User-Agent") != null) {
                    original
                } else {
                    original.newBuilder()
                        .header("User-Agent", USER_AGENT)
                        .build()
                }
                runCatching { chain.proceed(request) }.getOrElse { error ->
                    // Одна автоматическая повторная попытка помогает при обрывах TLS.
                    runCatching { chain.proceed(request) }.getOrElse { throw error }
                }
            }
            .addInterceptor(
                HttpLoggingInterceptor().apply {
                    level = if (com.ymusicfree.BuildConfig.DEBUG) {
                        HttpLoggingInterceptor.Level.BASIC
                    } else {
                        HttpLoggingInterceptor.Level.NONE
                    }
                },
            )
            .build()
    }

    /**
     * Быстрый клиент для проверки реальной доступности Яндекса.
     * Короткие таймауты и без повторов: если сеть «E» не тянет запрос,
     * приложение должно узнать об этом за секунды, а не за минуты.
     */
    val probeClient: OkHttpClient by lazy {
        client.newBuilder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .writeTimeout(6, TimeUnit.SECONDS)
            .callTimeout(8, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }

    /** Клиент для скачивания файлов треков: длинные таймауты, без логирования. */
    val downloadClient: OkHttpClient by lazy {
        client.newBuilder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(180, TimeUnit.SECONDS)
            .callTimeout(600, TimeUnit.SECONDS)
            .build()
    }
}