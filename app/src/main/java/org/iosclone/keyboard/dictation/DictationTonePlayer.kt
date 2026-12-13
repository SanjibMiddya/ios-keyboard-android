package org.iosclone.keyboard.dictation

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.sin

/**
 * Clean, zero-dependency Google-style voice typing chime synthesizer:
 *  - Start (mic tap): pleasant rising two-tone chime (D5 -> A5).
 *  - Confirm (tick tap): light crisp upward close bell (E5 -> B5).
 *  - Cancel (cross tap): gentle falling two-tone close chime (E5 -> A4).
 * Automatically respects Silent and Vibrate ringer modes.
 */
object DictationTonePlayer {

    private const val SAMPLE_RATE = 24_000

    fun playStart(context: Context) {
        if (!shouldPlay(context)) return
        playAsync(
            buildTwoTone(
                f1 = 587.33, d1Ms = 62, // D5
                gapMs = 10,
                f2 = 880.00, d2Ms = 88, // A5
                volume = 0.24
            )
        )
    }

    fun playConfirm(context: Context) {
        if (!shouldPlay(context)) return
        playAsync(
            buildTwoTone(
                f1 = 659.25, d1Ms = 45, // E5
                gapMs = 8,
                f2 = 987.77, d2Ms = 72, // B5
                volume = 0.20
            )
        )
    }

    fun playCancel(context: Context) {
        if (!shouldPlay(context)) return
        playAsync(
            buildTwoTone(
                f1 = 659.25, d1Ms = 58, // E5
                gapMs = 10,
                f2 = 440.00, d2Ms = 88, // A4
                volume = 0.22
            )
        )
    }

    private fun shouldPlay(context: Context): Boolean {
        return try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
            am.ringerMode == AudioManager.RINGER_MODE_NORMAL
        } catch (_: Throwable) {
            false
        }
    }

    private fun buildTwoTone(
        f1: Double,
        d1Ms: Int,
        gapMs: Int,
        f2: Double,
        d2Ms: Int,
        volume: Double
    ): ShortArray {
        val n1 = SAMPLE_RATE * d1Ms / 1000
        val ng = SAMPLE_RATE * gapMs / 1000
        val n2 = SAMPLE_RATE * d2Ms / 1000
        val out = ShortArray(n1 + ng + n2)
        renderNote(out, 0, n1, f1, volume)
        renderNote(out, n1 + ng, n2, f2, volume * 0.92)
        return out
    }

    private fun renderNote(buf: ShortArray, offset: Int, count: Int, freqHz: Double, volume: Double) {
        if (count <= 0) return
        val fadeIn = (count * 0.14).toInt().coerceAtLeast(1)
        val fadeOut = (count * 0.42).toInt().coerceAtLeast(1)
        val twoPiF = 2.0 * PI * freqHz / SAMPLE_RATE
        for (i in 0 until count) {
            val env = when {
                i < fadeIn -> 0.5 * (1.0 - kotlin.math.cos(PI * i / fadeIn))
                i > count - fadeOut -> 0.5 * (1.0 - kotlin.math.cos(PI * (count - i) / fadeOut))
                else -> 1.0
            }
            // Fundamental + soft 2nd harmonic for warm glassy chime timbre
            val sample = (sin(twoPiF * i) * 0.85 + sin(twoPiF * 2.0 * i) * 0.15) * env * volume
            buf[offset + i] = (sample * 32767.0).toInt().coerceIn(-32767, 32767).toShort()
        }
    }

    private fun playAsync(pcm: ShortArray) {
        Thread({
            var track: AudioTrack? = null
            try {
                val bytes = pcm.size * 2
                val minBuf = AudioTrack.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(bytes)
                track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(minBuf)
                    .build()
                track.write(pcm, 0, pcm.size)
                track.play()
                val durationMs = (pcm.size * 1000L / SAMPLE_RATE) + 45L
                Thread.sleep(durationMs)
            } catch (_: Throwable) {
            } finally {
                try { track?.stop() } catch (_: Throwable) {}
                try { track?.release() } catch (_: Throwable) {}
            }
        }, "DictationChime").start()
    }
}
