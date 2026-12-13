package org.iosclone.keyboard.dictation

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import java.io.ByteArrayOutputStream

/**
 * Encodes 16kHz 16-bit mono PCM audio into compact 24kbps ADTS-AAC (~10x smaller than WAV)
 * using Android's hardware/platform MediaCodec so Gemini audio uploads take ~50-100ms instead of 1-2s.
 * Automatically falls back to uncompressed WAV if MediaCodec is unavailable (e.g., Robolectric tests).
 */
object AacAudioEncoder {

    data class EncodedAudio(val bytes: ByteArray, val mimeType: String)

    fun encode(pcm16Mono: ByteArray, sampleRate: Int = 16_000): EncodedAudio {
        if (pcm16Mono.isEmpty()) return EncodedAudio(ByteArray(0), "audio/wav")
        val aac = tryEncodeAac(pcm16Mono, sampleRate)
        if (aac != null && aac.size > 16) {
            return EncodedAudio(aac, "audio/aac")
        }
        return EncodedAudio(wrapPcmAsWav(pcm16Mono, sampleRate), "audio/wav")
    }

    private fun tryEncodeAac(pcm: ByteArray, sampleRate: Int): ByteArray? {
        var codec: MediaCodec? = null
        return try {
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, 1).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 24_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
            }
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()

            val out = ByteArrayOutputStream(pcm.size / 8 + 256)
            val info = MediaCodec.BufferInfo()
            var inputOffset = 0
            var inputDone = false
            var outputDone = false
            var ptsUs = 0L
            val bytesPerSec = sampleRate * 2L
            var guardIterations = 0

            while (!outputDone && guardIterations < 4000) {
                guardIterations++
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(5_000)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            inBuf.clear()
                            val remaining = pcm.size - inputOffset
                            if (remaining <= 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                val toCopy = minOf(remaining, inBuf.capacity())
                                inBuf.put(pcm, inputOffset, toCopy)
                                codec.queueInputBuffer(inIdx, 0, toCopy, ptsUs, 0)
                                inputOffset += toCopy
                                ptsUs = inputOffset * 1_000_000L / bytesPerSec
                            }
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(info, 5_000)
                if (outIdx >= 0) {
                    val outBuf = codec.getOutputBuffer(outIdx)
                    val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                    if (!isConfig && info.size > 0 && outBuf != null) {
                        outBuf.position(info.offset)
                        outBuf.limit(info.offset + info.size)
                        val frame = ByteArray(info.size)
                        outBuf.get(frame)
                        out.write(adtsHeader(frame.size, sampleRate, channels = 1))
                        out.write(frame)
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outputDone = true
                    }
                } else if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER && inputDone) {
                    // Wait slightly for encoder flush
                }
            }
            out.toByteArray()
        } catch (_: Throwable) {
            null
        } finally {
            try { codec?.stop() } catch (_: Throwable) {}
            try { codec?.release() } catch (_: Throwable) {}
        }
    }

    private fun adtsHeader(aacFrameLen: Int, sampleRate: Int, channels: Int): ByteArray {
        val freqIdx = when (sampleRate) {
            96000 -> 0; 88200 -> 1; 64000 -> 2; 48000 -> 3; 44100 -> 4; 32000 -> 5
            24000 -> 6; 22050 -> 7; 16000 -> 8; 12000 -> 9; 11025 -> 10; 8000 -> 11
            else -> 8
        }
        val profile = 2 // AAC-LC
        val packetLen = aacFrameLen + 7
        return byteArrayOf(
            0xFF.toByte(),
            0xF1.toByte(),
            (((profile - 1) shl 6) + (freqIdx shl 2) + (channels shr 2)).toByte(),
            (((channels and 3) shl 6) + (packetLen shr 11)).toByte(),
            ((packetLen and 0x7FF) shr 3).toByte(),
            (((packetLen and 7) shl 5) + 0x1F).toByte(),
            0xFC.toByte()
        )
    }

    fun wrapPcmAsWav(pcm: ByteArray, sampleRate: Int = 16_000): ByteArray {
        val totalDataLen = 36 + pcm.size
        val byteRate = sampleRate * 2
        val out = ByteArray(44 + pcm.size)
        out[0] = 'R'.code.toByte(); out[1] = 'I'.code.toByte(); out[2] = 'F'.code.toByte(); out[3] = 'F'.code.toByte()
        writeIntLE(out, 4, totalDataLen)
        out[8] = 'W'.code.toByte(); out[9] = 'A'.code.toByte(); out[10] = 'V'.code.toByte(); out[11] = 'E'.code.toByte()
        out[12] = 'f'.code.toByte(); out[13] = 'm'.code.toByte(); out[14] = 't'.code.toByte(); out[15] = ' '.code.toByte()
        writeIntLE(out, 16, 16)
        writeShortLE(out, 20, 1)
        writeShortLE(out, 22, 1)
        writeIntLE(out, 24, sampleRate)
        writeIntLE(out, 28, byteRate)
        writeShortLE(out, 32, 2)
        writeShortLE(out, 34, 16)
        out[36] = 'd'.code.toByte(); out[37] = 'a'.code.toByte(); out[38] = 't'.code.toByte(); out[39] = 'a'.code.toByte()
        writeIntLE(out, 40, pcm.size)
        System.arraycopy(pcm, 0, out, 44, pcm.size)
        return out
    }

    private fun writeIntLE(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value shr 8) and 0xFF).toByte()
        buf[offset + 2] = ((value shr 16) and 0xFF).toByte()
        buf[offset + 3] = ((value shr 24) and 0xFF).toByte()
    }

    private fun writeShortLE(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value shr 8) and 0xFF).toByte()
    }
}
