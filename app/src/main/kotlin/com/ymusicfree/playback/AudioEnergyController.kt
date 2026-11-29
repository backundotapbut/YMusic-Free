package com.ymusicfree.playback

import android.content.Context
import android.media.AudioManager
import android.media.audiofx.Visualizer
import android.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.sqrt

/**
 * Реальная энергия звука для волны.
 *
 * Подключается к аудиосессии ExoPlayer через `android.media.audiofx.Visualizer`.
 * Если Visualizer недоступен (эмулятор, нет разрешения RECORD_AUDIO), UI
 * автоматически переключается на детерминированную эвристику — волна всё равно
 * двигается и окрашивается в цвета обложки.
 */
@UnstableApi
class AudioEnergyController(
    private val context: Context,
    private val player: ExoPlayer,
) {
    private val _level = MutableStateFlow(0f)

    /** Общая громкость 0..1. */
    val level: StateFlow<Float> = _level.asStateFlow()

    private val _bands = MutableStateFlow(FloatArray(BANDS))

    /** Спектр из [BANDS] полос 0..1. */
    val bands: StateFlow<FloatArray> = _bands.asStateFlow()

    private val _active = MutableStateFlow(false)

    /** true, если реальный визуализатор работает. */
    val active: StateFlow<Boolean> = _active.asStateFlow()

    private var visualizer: Visualizer? = null
    private var sessionId = 0

    fun start() {
        if (visualizer != null) return
        runCatching {
            val manager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            sessionId = manager.generateAudioSessionId()
            if (sessionId == 0) return@runCatching
            player.setAudioSessionId(sessionId)
            val visualizer = Visualizer(sessionId)
            val captureSize = Visualizer.getCaptureSizeRange().last().coerceAtLeast(256)
            visualizer.captureSize = captureSize
            visualizer.setDataCaptureListener(
                object : Visualizer.OnDataCaptureListener {
                    override fun onWaveFormDataCapture(
                        visualizer: Visualizer?,
                        waveform: ByteArray?,
                        samplingRate: Int,
                    ) {
                        if (waveform == null || waveform.isEmpty()) return
                        var sum = 0.0
                        for (byte in waveform) {
                            val value = (byte.toInt() and 0xFF) - 128
                            sum += (value * value).toDouble()
                        }
                        val rms = sqrt(sum / waveform.size) / 128.0
                        _level.value = (rms * 2.6).toFloat().coerceIn(0f, 1f)
                    }

                    override fun onFftDataCapture(
                        visualizer: Visualizer?,
                        fft: ByteArray?,
                        samplingRate: Int,
                    ) {
                        if (fft == null || fft.size < 4) return
                        val bins = fft.size / 2
                        val result = FloatArray(BANDS)
                        val perBand = (bins / BANDS).coerceAtLeast(1)
                        for (band in 0 until BANDS) {
                            val start = band * perBand
                            val end = ((band + 1) * perBand).coerceAtMost(bins)
                            if (start >= end) continue
                            var sum = 0.0
                            for (i in start until end) {
                                val re = fft[2 * i].toInt()
                                val im = fft[2 * i + 1].toInt()
                                sum += (re * re + im * im).toDouble()
                            }
                            val rms = sqrt(sum / (end - start))
                            result[band] = (rms / 160.0).toFloat().coerceIn(0f, 1f)
                        }
                        _bands.value = result
                    }
                },
                Visualizer.getMaxCaptureRate() / 2,
                true,
                true,
            )
            visualizer.enabled = true
            this.visualizer = visualizer
            _active.value = true
        }.onFailure {
            Log.w(TAG, "Visualizer недоступен: ${it.message}")
            _active.value = false
        }
    }

    fun stop() {
        runCatching {
            visualizer?.enabled = false
            visualizer?.release()
        }
        visualizer = null
        _active.value = false
        _level.value = 0f
        _bands.value = FloatArray(BANDS)
    }

    companion object {
        private const val TAG = "AudioEnergy"
        const val BANDS = 48
    }
}
