package com.mstick4.torresai.audio

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import androidx.core.content.ContextCompat
import java.io.ByteArrayOutputStream
import kotlin.math.sqrt

/**
 * 한 번의 짧은 발화를 WAV(16kHz mono 16-bit PCM)로 녹음합니다.
 * - 말이 시작될 때까지 최대 startTimeoutMs 대기
 * - 말이 시작되면 silenceTimeoutMs 동안 조용하면 자동 종료
 * - 전체 길이는 maxDurationMs(기본 10초)로 제한
 */
object WavAudioRecorder {

    private const val TAG = "TorresRecorder"
    const val SAMPLE_RATE = 16000
    private const val FRAME_SAMPLES = 1600 // 100ms @ 16kHz

    fun hasPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    fun recordUtterance(
        context: Context,
        sensitivity: Int,
        silenceTimeoutMs: Int,
        startTimeoutMs: Int = 4000,
        maxDurationMs: Int = 10000,
        minSpeechMs: Int = 350
    ): ByteArray? {
        if (!hasPermission(context)) return null

        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) return null
        val bufferSize = maxOf(minBuf, FRAME_SAMPLES * 2 * 4)

        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize
            )
        } catch (t: Throwable) {
            Log.e(TAG, "AudioRecord 생성 실패", t)
            return null
        }

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { recorder.release() }
            return null
        }

        val pcm = ByteArrayOutputStream()
        val frame = ShortArray(FRAME_SAMPLES)
        // 감도 0~100 → RMS 문턱값 1600~400 (높을수록 작은 소리도 말로 인식)
        val threshold = (1600 - sensitivity * 12).coerceIn(350, 2000).toDouble()
        val silenceLimit = silenceTimeoutMs.coerceIn(400, 4000)

        var speechStarted = false
        var speechStartElapsed = 0
        var silenceMs = 0
        var elapsedMs = 0

        try {
            recorder.startRecording()
            while (elapsedMs < maxDurationMs) {
                val read = recorder.read(frame, 0, frame.size)
                if (read <= 0) break
                val stepMs = read * 1000 / SAMPLE_RATE
                elapsedMs += stepMs
                val rms = rms(frame, read)

                if (!speechStarted) {
                    if (rms >= threshold) {
                        speechStarted = true
                        speechStartElapsed = elapsedMs
                        appendPcm(pcm, frame, read)
                    } else if (elapsedMs >= startTimeoutMs) {
                        break
                    }
                } else {
                    appendPcm(pcm, frame, read)
                    if (rms < threshold * 0.85) {
                        silenceMs += stepMs
                    } else {
                        silenceMs = 0
                    }
                    if (silenceMs >= silenceLimit) break
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "녹음 실패", t)
        } finally {
            runCatching { recorder.stop() }
            runCatching { recorder.release() }
        }

        if (!speechStarted) return null
        val spokenMs = elapsedMs - speechStartElapsed - silenceMs
        if (spokenMs < minSpeechMs) return null
        val raw = pcm.toByteArray()
        if (raw.size < 3200) return null
        return wrapWav(raw)
    }

    private fun rms(frame: ShortArray, count: Int): Double {
        var sum = 0.0
        for (i in 0 until count) {
            val v = frame[i].toDouble()
            sum += v * v
        }
        return if (count > 0) sqrt(sum / count) else 0.0
    }

    private fun appendPcm(out: ByteArrayOutputStream, data: ShortArray, count: Int) {
        val bytes = ByteArray(count * 2)
        var j = 0
        for (i in 0 until count) {
            val v = data[i].toInt()
            bytes[j++] = (v and 0xFF).toByte()
            bytes[j++] = ((v shr 8) and 0xFF).toByte()
        }
        out.write(bytes)
    }

    private fun wrapWav(pcm: ByteArray): ByteArray {
        val totalSize = pcm.size + 44
        val out = ByteArrayOutputStream(totalSize)

        fun le32(value: Int) {
            out.write(value and 0xFF)
            out.write((value shr 8) and 0xFF)
            out.write((value shr 16) and 0xFF)
            out.write((value shr 24) and 0xFF)
        }

        fun le16(value: Int) {
            out.write(value and 0xFF)
            out.write((value shr 8) and 0xFF)
        }

        out.write("RIFF".toByteArray(Charsets.US_ASCII))
        le32(totalSize - 8)
        out.write("WAVE".toByteArray(Charsets.US_ASCII))
        out.write("fmt ".toByteArray(Charsets.US_ASCII))
        le32(16)
        le16(1) // PCM
        le16(1) // mono
        le32(SAMPLE_RATE)
        le32(SAMPLE_RATE * 2) // byte rate
        le16(2) // block align
        le16(16) // bits per sample
        out.write("data".toByteArray(Charsets.US_ASCII))
        le32(pcm.size)
        out.write(pcm)
        return out.toByteArray()
    }
}
