package com.mstick4.torresai.audio

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.util.Locale

/**
 * Android 한국어 TTS 래퍼.
 * speak() 호출 시 QUEUE_FLUSH로 이전 발화를 끊고(바지인), 완료되면 onDone 콜백.
 */
class TtsSpeaker(
    context: Context,
    private val onDone: () -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ready = false
    private var pendingText: String? = null
    private var pendingRate: Float = 1.0f
    private var counter = 0L

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            mainHandler.post {
                if (status == TextToSpeech.SUCCESS) {
                    val engine = tts
                    if (engine != null) {
                        val langResult = engine.setLanguage(Locale.KOREAN)
                        if (langResult == TextToSpeech.LANG_MISSING_DATA ||
                            langResult == TextToSpeech.LANG_NOT_SUPPORTED
                        ) {
                            Log.w(TAG, "한국어 TTS 데이터 없음, 기본 언어로 시도")
                        }
                        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                            override fun onStart(utteranceId: String?) {}
                            override fun onDone(utteranceId: String?) {
                                mainHandler.post { onDone() }
                            }

                            override fun onError(utteranceId: String?) {
                                mainHandler.post { onDone() }
                            }

                            override fun onStop(utteranceId: String?, interrupted: Boolean) {
                                mainHandler.post { onDone() }
                            }
                        })
                        ready = true
                        val text = pendingText
                        pendingText = null
                        if (!text.isNullOrBlank()) speakNow(text, pendingRate)
                    }
                } else {
                    Log.e(TAG, "TTS 초기화 실패 status=$status")
                    onDone()
                }
            }
        }
    }

    fun speak(text: String, rate: Float) {
        mainHandler.post {
            if (!ready) {
                pendingText = text
                pendingRate = rate
                return@post
            }
            speakNow(text, rate)
        }
    }

    private fun speakNow(text: String, rate: Float) {
        val engine = tts
        if (engine == null) {
            onDone()
            return
        }
        engine.setSpeechRate(rate.coerceIn(0.5f, 1.6f))
        val id = "torres_" + (++counter)
        val params = Bundle()
        val result = engine.speak(text, TextToSpeech.QUEUE_FLUSH, params, id)
        if (result == TextToSpeech.ERROR) onDone()
    }

    fun stop() {
        mainHandler.post {
            pendingText = null
            runCatching { tts?.stop() }
        }
    }

    fun release() {
        mainHandler.post {
            pendingText = null
            ready = false
            val engine = tts
            tts = null
            if (engine != null) {
                runCatching { engine.stop() }
                runCatching { engine.shutdown() }
            }
        }
    }

    companion object {
        private const val TAG = "TorresTts"
    }
}
