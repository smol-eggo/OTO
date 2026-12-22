package dev.oto.player

import android.media.audiofx.Visualizer
import android.util.Log
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sqrt

class OtoSpectrum {

    companion object {

        const val BAND_COUNT = 24
        const val SEGMENT_COUNT = 8
    }

    private var visualizer: Visualizer? = null

    private var attemptedSession = -1

    private var cachedFftSize = 0
    private var cachedSamplingRate = 0
    private val startBins = IntArray(BAND_COUNT)
    private val endBins = IntArray(BAND_COUNT)
    private val logScale = ln(129.0)

    @Volatile
    var levels = FloatArray(BAND_COUNT)
        private set

    val isActive: Boolean
        get() = visualizer != null

    fun attach(sessionId: Int) {

        if (sessionId <= 0) return

        if (sessionId == attemptedSession) return

        detach()

        attemptedSession = sessionId

        try {

            val effect = Visualizer(sessionId)

            visualizer = effect

            val captureSize =
                Visualizer.getCaptureSizeRange().last()

            check(
                effect.setCaptureSize(captureSize) ==
                        Visualizer.SUCCESS
            )

            val captureRate =
                Visualizer.getMaxCaptureRate()
                    .coerceAtMost(15000)

            check(
                effect.setDataCaptureListener(

                    object : Visualizer.OnDataCaptureListener {

                        override fun onWaveFormDataCapture(
                            visualizer: Visualizer,
                            waveform: ByteArray,
                            samplingRate: Int
                        ) {
                            // FFT data only.
                        }

                        override fun onFftDataCapture(
                            visualizer: Visualizer,
                            fft: ByteArray,
                            samplingRate: Int
                        ) {

                            if (this@OtoSpectrum.visualizer
                                === visualizer
                            ) {

                                processFft(
                                    fft,
                                    samplingRate
                                )
                            }
                        }
                    },

                    captureRate,
                    false,
                    true

                ) == Visualizer.SUCCESS
            )

            check(
                effect.setEnabled(true) ==
                        Visualizer.SUCCESS
            )

            Log.d(
                "OTO_SPECTRUM",
                "Visualizer attached to session $sessionId"
            )

        } catch (e: Exception) {

            releaseEffect()

            Log.e(
                "OTO_SPECTRUM",
                "Visualizer unavailable",
                e
            )
        }
    }

    private fun processFft(
        fft: ByteArray,
        samplingRate: Int
    ) {

        if (fft.size < 8 || samplingRate <= 0) return

        if (cachedFftSize != fft.size || cachedSamplingRate != samplingRate) {
            if (!prepareBins(fft.size, samplingRate)) return
        }

        val previous = levels
        val updated = FloatArray(BAND_COUNT)

        for (band in 0 until BAND_COUNT) {

            var peakSquared = 0.0
            for (bin in startBins[band]..endBins[band]) {
                val real = fft[bin * 2].toDouble()
                val imaginary = fft[bin * 2 + 1].toDouble()
                val squared = real * real + imaginary * imaginary
                peakSquared = maxOf(peakSquared, squared)
            }

            val target = (ln(1.0 + sqrt(peakSquared)) / logScale)
                .toFloat().coerceIn(0f, 1f)

            updated[band] = if (target > previous[band]) {

                previous[band] * 0.25f +
                        target * 0.75f

            } else {

                previous[band] * 0.80f +
                        target * 0.20f
            }
        }

        levels = updated
    }

    private fun prepareBins(fftSize: Int, samplingRate: Int): Boolean {
        val sampleRateHz = samplingRate / 1000.0
        val binWidth = sampleRateHz / fftSize
        val highestBin = fftSize / 2 - 1
        val low = 60.0
        val high = minOf(12000.0, sampleRateHz / 2)

        if (high <= low || highestBin < 1) return false

        val bandRatio = high / low
        for (band in 0 until BAND_COUNT) {
            val startFrequency = low * bandRatio.pow(band.toDouble() / BAND_COUNT)
            val endFrequency = low * bandRatio.pow((band + 1.0) / BAND_COUNT)

            val startBin = floor(startFrequency / binWidth)
                .toInt().coerceIn(1, highestBin)

            startBins[band] = startBin
            endBins[band] = (ceil(endFrequency / binWidth).toInt() - 1)
                .coerceIn(startBin, highestBin)
        }

        cachedFftSize = fftSize
        cachedSamplingRate = samplingRate
        return true
    }

    private fun releaseEffect() {

        val effect = visualizer

        visualizer = null

        if (effect != null) {

            runCatching {
                effect.setEnabled(false)
            }

            effect.release()
            Log.d("OTO_SPECTRUM", "Visualizer detached")
        }

        levels = FloatArray(BAND_COUNT)
    }

    fun detach() {

        releaseEffect()

        attemptedSession = -1
    }
}
