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
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Реальная энергия звука для волны.
 *
 * Подключается к аудиосессии ExoPlayer через `android.media.audiofx.Visualizer`.
 * Если Visualizer недоступен (эмулятор, нет разрешения RECORD_AUDIO), UI
 * автоматически переключается на детерминированную эвристику — волна всё равно
 * двигается и окрашивается в цвета обложки.
 *
 * Частотный анализ:
 *  - FFT-бины привязываются к реальным герцам (binHz = samplingRate / captureSize),
 *    а не делятся на 48 равных частей по количеству бинов;
 *  - три диапазона как в PulseSync: low 20–250 Гц, mid 250–2500 Гц, high 2500–12000 Гц;
 *  - 48 полос для спектра собираются в логарифмической шкале 30 Гц … 16 кГц;
 *  - магнитуды сжимаются `1 - exp(-k * x)`, чтобы тихие ВЧ и бас были заметны.
 */
@UnstableApi
class AudioEnergyController(
    private val context: Context,
    private val player: ExoPlayer,
) {
    private val _level = MutableStateFlow(0f)

    /** Общая громкость 0..1. */
    val level: StateFlow<Float> = _level.asStateFlow()

    private val _low = MutableStateFlow(0f)
    private val _mid = MutableStateFlow(0f)
    private val _high = MutableStateFlow(0f)

    /** Энергия низких частот 20–250 Гц, 0..1. */
    val low: StateFlow<Float> = _low.asStateFlow()

    /** Энергия средних частот 250–2500 Гц, 0..1. */
    val mid: StateFlow<Float> = _mid.asStateFlow()

    /** Энергия высоких частот 2500–12000 Гц, 0..1. */
    val high: StateFlow<Float> = _high.asStateFlow()

    private val _bands = MutableStateFlow(FloatArray(BANDS))

    /** Спектр из [BANDS] полос 0..1 (логарифмическая шкала частот). */
    val bands: StateFlow<FloatArray> = _bands.asStateFlow()

    private val _active = MutableStateFlow(false)

    /** true, если реальный визуализатор работает. */
    val active: StateFlow<Boolean> = _active.asStateFlow()

    private var visualizer: Visualizer? = null
    private var sessionId = 0

    // Переиспользуемые буферы: колбэки Visualizer приходят с одного потока.
    private var mags = FloatArray(0)
    private val bandEdges = FloatArray(BANDS + 1)
    private val bandLevels = FloatArray(BANDS)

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
                        // В байтовом массиве FFT на каждую частоту приходится
                        // пара байт (re, im), т.е. бинов в два раза меньше.
                        val bins = fft.size / 2
                        val rate = if (samplingRate > 0) samplingRate else 44100
                        val binHz = rate.toFloat() / fft.size
                        if (mags.size != bins) mags = FloatArray(bins)
                        val magnitude = mags

                        for (i in 0 until bins) {
                            val re = fft[2 * i].toInt()
                            val im = fft[2 * i + 1].toInt()
                            // Сырая магнитуда, нормированная на полную шкалу байта.
                            val raw = sqrt((re * re + im * im).toDouble()).toFloat() / 128f
                            // Мягкая компрессия: поднимает тихие ВЧ и бас.
                            magnitude[i] = (1f - exp(-2.4f * raw)).coerceIn(0f, 1f)
                        }

                        _low.value = rangeEnergy(20f, 250f, binHz, 1.05f)
                        _mid.value = rangeEnergy(250f, 2500f, binHz, 1.15f)
                        _high.value = rangeEnergy(2500f, 12000f, binHz, 1.35f)

                        // 48 полос в логарифмической шкале 30 Гц … 16 кГц.
                        val nyquist = rate / 2f
                        val fMin = 30f
                        val fMax = minOf(16000f, nyquist * 0.98f).coerceAtLeast(fMin * 2f)
                        val ratio = fMax / fMin
                        val levels = bandLevels
                        for (band in 0 until BANDS) {
                            val startHz = fMin * ratio.pow(band.toFloat() / BANDS)
                            val endHz = fMin * ratio.pow((band + 1).toFloat() / BANDS)
                            val startBin = (startHz / binHz).toInt().coerceIn(0, bins - 1)
                            val endBin = (endHz / binHz).toInt().coerceIn(startBin + 1, bins)
                            val tilt = 1f + 0.45f * band.toFloat() / (BANDS - 1)
                            var sum = 0f
                            for (i in startBin until endBin) sum += magnitude[i]
                            val value = (sum / (endBin - startBin)) * tilt
                            levels[band] = value.coerceIn(0f, 1f)
                        }
                        _bands.value = levels.copyOf()
                    }
                },
                // Максимальная частота съёма данных (обычно ~20 Гц вместо
                // прежних ~10 Гц) — волне больше свежих кадров спектра.
                Visualizer.getMaxCaptureRate(),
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

    /** Средняя сжатая магнитуда бинов, попадающих в диапазон [fromHz, toHz). */
    private fun rangeEnergy(fromHz: Float, toHz: Float, binHz: Float, tilt: Float): Float {
        val bins = mags.size
        if (bins == 0) return 0f
        var start = (fromHz / binHz).toInt().coerceIn(0, bins - 1)
        var end = (toHz / binHz).toInt().coerceIn(start + 1, bins)
        if (start >= end) return 0f
        var sum = 0f
        for (i in start until end) sum += mags[i]
        val avg = sum / (end - start)
        // Учёт логарифмического характера восприятия громкости.
        return (1f - exp(-2.0f * avg * tilt)).coerceIn(0f, 1f)
    }

    private fun Float.pow(exponent: Float): Float = exp(exponent * ln(this))

    fun stop() {
        runCatching {
            visualizer?.enabled = false
            visualizer?.release()
        }
        visualizer = null
        _active.value = false
        _level.value = 0f
        _low.value = 0f
        _mid.value = 0f
        _high.value = 0f
        _bands.value = FloatArray(BANDS)
    }

    companion object {
        private const val TAG = "AudioEnergy"
        const val BANDS = 48
    }
}
