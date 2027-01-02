package com.mstick4.spacetuner

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.audiofx.AudioEffect
import android.media.audiofx.BassBoost
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.media.audiofx.PresetReverb
import android.media.audiofx.Virtualizer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.roundToInt

/** 이펙트 하나의 적용 결과 (UI 표시용) */
data class EffectState(
    val name: String,
    val ok: Boolean,
    val detail: String
)

/** 기기 Equalizer가 알려준 밴드 정보 (밴드 수/중심 주파수 mHz/레벨 범위 mB) */
data class EqInfo(
    val bands: Int,
    val centerFreqsMhz: IntArray,
    val minMb: Short,
    val maxMb: Short
)

/** UI가 그리는 엔진 상태 스냅샷 */
data class EngineState(
    val masterOn: Boolean = false,
    val selectedPreset: Int = Presets.INDEX_DSP,
    val custom: Boolean = false,
    val presetLabel: String = Presets.list[Presets.INDEX_DSP].name,
    val virtualizer: Int = 0,
    val bassBoost: Int = 0,
    val reverb: Short = PresetReverb.PRESET_NONE,
    val limiterEnabled: Boolean = true,
    val globalMode: Boolean = false,
    val sessionId: Int = -1,
    val sessionPackage: String = "",
    val contentType: Int = -1,
    val boundSessionId: Int = -1,
    val headline: String = "대기 중",
    val note: String = "",
    val effects: List<EffectState> = emptyList(),
    val eqInfo: EqInfo? = null,
    val eqGains: FloatArray = FloatArray(0),
    val eqMessage: String = "",
    val revision: Long = 0L
)

/**
 * 이 앱의 사운드 엔진(프로세스 전역 싱글턴).
 *
 * - Android 내장 AudioEffect(Virtualizer, BassBoost, PresetReverb, Equalizer)만 사용한다.
 *   차량 외부 DSP 설정에는 접근하지 않는다.
 * - 재생 앱(YouTube Music 등)이 보내는 OPEN/CLOSE_AUDIO_EFFECT_CONTROL_SESSION 브로드캐스트로
 *   세션 ID를 감지해 그 세션에 이펙트를 붙인다. (전역 모드일 때는 세션 0)
 * - 모든 AudioEffect 호출은 전용 워커 스레드에서 try/catch(Throwable)로 감싸 실행하고,
 *   결과(성공/미지원/오류 메시지)를 상태 스냅샷으로 UI와 알림에 전달한다.
 */
object AudioEngine {
    private const val TAG = "SpaceTuner"
    private const val UNBOUND = Int.MIN_VALUE

    /** 슬라이더 최대치에서도 과도한 왜곡을 줄이기 위한 실제 적용 상한 (0..1000) */
    const val VIRTUALIZER_CAP = 800
    const val BASS_CAP = 750

    /** 클리핑 방지 리미터 설정값 */
    const val LIMITER_THRESHOLD_DB = -1.8f
    const val LIMITER_RATIO = 20.0f
    const val LIMITER_ATTACK_MS = 1.0f
    const val LIMITER_RELEASE_MS = 60.0f

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "SpaceTunerEngine").apply { isDaemon = true }
    }

    @Volatile
    private var initialized = false

    private lateinit var app: Context
    private lateinit var prefsRef: Prefs

    @Volatile
    private var currentState = EngineState()

    private val listeners = mutableListOf<() -> Unit>()

    // --- 이하 엔진(워커) 스레드 전용 상태 ---
    private var virtualizer: Virtualizer? = null
    private var bassBoost: BassBoost? = null
    private var reverb: PresetReverb? = null
    private var equalizer: Equalizer? = null
    private var limiterDp: DynamicsProcessing? = null
    private var boundSession: Int = UNBOUND

    private var sessionId: Int = -1
    private var sessionPackage: String = ""
    private var contentType: Int = -1

    private var headline: String = "대기 중"
    private var note: String = ""
    private var effectStates: List<EffectState> = emptyList()
    private var eqInfo: EqInfo? = null
    private var eqMessage: String = ""
    private var revisionCounter: Long = 0L

    private var dynamicReceiverRegistered = false

    private val sessionBroadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent == null) return
            handleIntent(intent)
        }
    }

    // ---------------------------------------------------------------- init

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            app = context.applicationContext
            prefsRef = Prefs(app)
            initialized = true
        }
        registerDynamicReceiver()
        post {
            if (eqInfo == null) probeEqualizer()
            publish()
        }
    }

    fun prefs(): Prefs = prefsRef

    fun state(): EngineState = currentState

    fun addListener(listener: () -> Unit) {
        synchronized(listeners) {
            if (!listeners.contains(listener)) listeners.add(listener)
        }
    }

    fun removeListener(listener: () -> Unit) {
        synchronized(listeners) { listeners.remove(listener) }
    }

    fun refresh() {
        post { publish() }
    }

    // -------------------------------------------------------- broadcasts

    private fun registerDynamicReceiver() {
        if (dynamicReceiverRegistered) return
        try {
            val filter = IntentFilter()
            filter.addAction(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION)
            filter.addAction(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION)
            if (Build.VERSION.SDK_INT >= 33) {
                app.registerReceiver(sessionBroadcastReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                app.registerReceiver(sessionBroadcastReceiver, filter)
            }
            dynamicReceiverRegistered = true
        } catch (t: Throwable) {
            Log.w(TAG, "dynamic receiver register failed", t)
        }
    }

    /** 매니페스트 리시버(AudioSessionReceiver)와 동적 리시버가 함께 호출한다. */
    fun handleIntent(intent: Intent) {
        try {
            val session = intent.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, -1)
            val pkg = intent.getStringExtra(AudioEffect.EXTRA_PACKAGE_NAME)
            val type = intent.getIntExtra(AudioEffect.EXTRA_CONTENT_TYPE, -1)
            when (intent.action) {
                AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION -> onSessionOpen(session, pkg, type)
                AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION -> onSessionClose(session)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "session intent failed", t)
        }
    }

    fun onSessionOpen(session: Int, pkg: String?, type: Int) {
        if (session <= 0) return
        post {
            if (pkg != null && pkg == app.packageName) return@post
            sessionId = session
            sessionPackage = pkg ?: ""
            contentType = type
            applyNow()
        }
    }

    fun onSessionClose(session: Int) {
        post {
            if (session == sessionId) {
                sessionId = -1
                sessionPackage = ""
                contentType = -1
                if (!prefsRef.globalMode) applyNow() else publish()
            }
        }
    }

    // ------------------------------------------------------------ controls

    fun toggleMaster() {
        post { setMasterInternal(!prefsRef.masterOn) }
    }

    fun setMaster(on: Boolean) {
        post { setMasterInternal(on) }
    }

    private fun setMasterInternal(on: Boolean) {
        if (on && prefsRef.selectedPreset == Presets.INDEX_OFF) {
            prefsRef.applyPreset(Presets.INDEX_DSP)
        }
        prefsRef.masterOn = on
        applyNow()
    }

    fun selectPreset(index: Int) {
        post {
            prefsRef.applyPreset(index)
            prefsRef.masterOn = index != Presets.INDEX_OFF
            applyNow()
        }
    }

    fun setVirtualizer(value: Int) {
        post {
            prefsRef.virtualizer = value
            prefsRef.custom = true
            if (prefsRef.masterOn) applyNow() else publish()
        }
    }

    fun setBassBoost(value: Int) {
        post {
            prefsRef.bassBoost = value
            prefsRef.custom = true
            if (prefsRef.masterOn) applyNow() else publish()
        }
    }

    fun setReverb(preset: Short) {
        post {
            prefsRef.reverb = preset.toInt()
            prefsRef.custom = true
            if (prefsRef.masterOn) applyNow() else publish()
        }
    }

    fun setEqGains(gains: FloatArray) {
        post {
            prefsRef.setEqGainsCsv(gains)
            prefsRef.custom = true
            if (prefsRef.masterOn) applyNow() else publish()
        }
    }

    fun resetTuning() {
        post {
            prefsRef.applyPreset(Presets.INDEX_DSP)
            prefsRef.masterOn = true
            applyNow()
        }
    }

    fun setGlobalMode(on: Boolean) {
        post {
            prefsRef.globalMode = on
            applyNow()
        }
    }

    fun setLimiterEnabled(on: Boolean) {
        post {
            prefsRef.limiterEnabled = on
            if (prefsRef.masterOn) applyNow() else publish()
        }
    }

    // ------------------------------------------------------ effect engine

    private fun probeEqualizer() {
        var eq: Equalizer? = null
        try {
            eq = Equalizer(0, 0)
            val info = infoFromEqualizer(eq)
            if (info != null) {
                eqInfo = info
                eqMessage = ""
            } else if (eqMessage.isBlank()) {
                eqMessage = "이 기기의 EQ 밴드 정보를 읽지 못했습니다."
            }
        } catch (t: Throwable) {
            Log.w(TAG, "EQ probe failed", t)
            if (eqInfo == null) {
                eqMessage = "EQ 지원 확인 실패(${errText(t)}) — 세션이 연결되면 다시 확인합니다."
            }
        } finally {
            try { eq?.release() } catch (_: Throwable) {}
        }
    }

    private fun infoFromEqualizer(eq: Equalizer): EqInfo? {
        val n = eq.getNumberOfBands().toInt()
        val range = eq.getBandLevelRange()
        if (n <= 0 || range == null || range.size < 2) return null
        val freqs = IntArray(n) { eq.getCenterFreq(it.toShort()) }
        return EqInfo(n, freqs, range[0], range[1])
    }

    private fun releaseEffects() {
        try { virtualizer?.release() } catch (_: Throwable) {}
        try { bassBoost?.release() } catch (_: Throwable) {}
        try { reverb?.release() } catch (_: Throwable) {}
        try { equalizer?.release() } catch (_: Throwable) {}
        try { limiterDp?.release() } catch (_: Throwable) {}
        virtualizer = null
        bassBoost = null
        reverb = null
        equalizer = null
        limiterDp = null
    }

    private fun releaseLimiter() {
        try { limiterDp?.release() } catch (_: Throwable) {}
        limiterDp = null
    }

    private fun applyNow() {
        val master = prefsRef.masterOn
        val selPreset = prefsRef.selectedPreset
        val globalMode = prefsRef.globalMode
        val presetDef = Presets.list.getOrNull(selPreset)

        if (!master || selPreset == Presets.INDEX_OFF) {
            releaseEffects()
            boundSession = UNBOUND
            effectStates = emptyList()
            if (selPreset == Presets.INDEX_OFF) {
                headline = "순정 모드 · 이펙트 우회"
                note = "프리셋이 '순정 (OFF)'입니다. 다른 프리셋을 고르면 바로 켜집니다."
            } else {
                headline = "꺼짐 · 원음 그대로"
                note = "마스터를 켜면 선택한 프리셋이 적용됩니다."
            }
            publish()
            return
        }

        val target: Int = if (globalMode) 0 else sessionId

        if (target < 0) {
            releaseEffects()
            boundSession = UNBOUND
            effectStates = emptyList()
            headline = "세션 대기 중"
            note = "YouTube Music 등에서 음악을 재생하면 자동으로 연결됩니다. 연결되지 않으면 '전역 출력 믹스 (세션 0)'를 켜 보세요."
            publish()
            return
        }

        if (boundSession != target) {
            releaseEffects()
            boundSession = target
        }

        val fx = ArrayList<EffectState>()

        // 1) Virtualizer (공간감) — 슬라이더 최대치라도 안전 상한(VIRTUALIZER_CAP)까지만 적용
        val vVal = prefsRef.virtualizer.coerceIn(0, 1000)
        val vApplied = minOf(vVal, VIRTUALIZER_CAP)
        try {
            val v: Virtualizer = virtualizer ?: Virtualizer(0, target).also { virtualizer = it }
            if (vApplied <= 0) {
                v.setEnabled(false)
                fx.add(EffectState("공간감(Virtualizer)", true, "꺼짐 · ${safeName(v)}"))
            } else {
                v.setEnabled(true)
                v.setStrength(vApplied.toShort())
                val applied = v.getRoundedStrength().toInt()
                val capNote = if (vVal > VIRTUALIZER_CAP) " (안전 상한 ${pct(VIRTUALIZER_CAP)} 적용)" else ""
                fx.add(EffectState("공간감(Virtualizer)", true, "설정 ${pct(vVal)} → 적용 ${pct(applied)}$capNote · ${safeName(v)}"))
            }
        } catch (t: Throwable) {
            try { virtualizer?.release() } catch (_: Throwable) {}
            virtualizer = null
            fx.add(EffectState("공간감(Virtualizer)", false, errText(t)))
        }

        // 2) BassBoost (저음) — 슬라이더 최대치라도 안전 상한(BASS_CAP)까지만 적용
        val bVal = prefsRef.bassBoost.coerceIn(0, 1000)
        val bApplied = minOf(bVal, BASS_CAP)
        try {
            val b: BassBoost = bassBoost ?: BassBoost(0, target).also { bassBoost = it }
            if (bApplied <= 0) {
                b.setEnabled(false)
                fx.add(EffectState("저음(BassBoost)", true, "꺼짐 · ${safeName(b)}"))
            } else {
                b.setEnabled(true)
                b.setStrength(bApplied.toShort())
                val applied = b.getRoundedStrength().toInt()
                val capNote = if (bVal > BASS_CAP) " (안전 상한 ${pct(BASS_CAP)} 적용)" else ""
                fx.add(EffectState("저음(BassBoost)", true, "설정 ${pct(bVal)} → 적용 ${pct(applied)}$capNote · ${safeName(b)}"))
            }
        } catch (t: Throwable) {
            try { bassBoost?.release() } catch (_: Throwable) {}
            bassBoost = null
            fx.add(EffectState("저음(BassBoost)", false, errText(t)))
        }

        // 3) PresetReverb (리버브)
        val rVal = prefsRef.reverb.toShort()
        try {
            val r: PresetReverb = reverb ?: PresetReverb(0, target).also { reverb = it }
            if (rVal == PresetReverb.PRESET_NONE) {
                r.setEnabled(false)
                fx.add(EffectState("리버브(PresetReverb)", true, "없음 · ${safeName(r)}"))
            } else {
                r.setPreset(rVal)
                r.setEnabled(true)
                fx.add(EffectState("리버브(PresetReverb)", true, "${Presets.reverbName(rVal)} · ${safeName(r)}"))
            }
        } catch (t: Throwable) {
            try { reverb?.release() } catch (_: Throwable) {}
            reverb = null
            fx.add(EffectState("리버브(PresetReverb)", false, errText(t)))
        }

        // 4) Equalizer (EQ, 기기 밴드 수 자동 대응)
        try {
            val eq: Equalizer = equalizer ?: Equalizer(0, target).also { equalizer = it }
            if (eqInfo == null) {
                val info = infoFromEqualizer(eq)
                if (info != null) {
                    eqInfo = info
                    eqMessage = ""
                }
            }
            val info = eqInfo ?: throw IllegalStateException("EQ 밴드 정보를 읽지 못함")
            val bands = info.bands
            val minDb = info.minMb / 100f
            val maxDb = info.maxMb / 100f
            val stored = prefsRef.eqGainsCsvNullable()
            val gains = FloatArray(bands) { i ->
                val freq = info.centerFreqsMhz[i] / 1000f
                val raw = if (stored != null) {
                    stored.getOrNull(i) ?: 0f
                } else {
                    presetDef?.eqGainDb(freq) ?: 0f
                }
                raw.coerceIn(minDb, maxDb)
            }
            val anyNonZero = gains.any { abs(it) > 0.05f }
            eq.setEnabled(anyNonZero)
            if (anyNonZero) {
                for (i in 0 until bands) {
                    eq.setBandLevel(i.toShort(), (gains[i] * 100f).roundToInt().toShort())
                }
            }
            val eqDetail = "밴드 ${bands}개 · " + (if (anyNonZero) "적용됨" else "평탄(0dB)") + " · ${safeName(eq)}"
            fx.add(EffectState("이퀄라이저(Equalizer)", true, eqDetail))
        } catch (t: Throwable) {
            try { equalizer?.release() } catch (_: Throwable) {}
            equalizer = null
            fx.add(EffectState("이퀄라이저(Equalizer)", false, errText(t)))
        }

        // 5) 클리핑 방지 리미터 (Android 9 / API 28+ DynamicsProcessing, 선택적 안전장치)
        if (!prefsRef.limiterEnabled) {
            releaseLimiter()
            fx.add(EffectState("클리핑 방지 리미터", true, "꺼짐 (사용자 설정)"))
        } else if (Build.VERSION.SDK_INT < 28) {
            releaseLimiter()
            fx.add(EffectState("클리핑 방지 리미터", false, "Android 9(API 28) 미만이라 건너뜀 — 리미터 없이 동작"))
        } else {
            try {
                val dp: DynamicsProcessing = limiterDp ?: createLimiter(target).also { limiterDp = it }
                dp.setEnabled(true)
                fx.add(
                    EffectState(
                        "클리핑 방지 리미터",
                        true,
                        "DynamicsProcessing · 문턱 ${LIMITER_THRESHOLD_DB}dB · 비율 ${LIMITER_RATIO.toInt()}:1 · ${safeName(dp)}"
                    )
                )
            } catch (t: Throwable) {
                try { limiterDp?.release() } catch (_: Throwable) {}
                limiterDp = null
                fx.add(EffectState("클리핑 방지 리미터", false, "미지원/오류 → 리미터 없이 우회: ${errText(t)}"))
            }
        }

        effectStates = fx

        val okCount = fx.count { it.ok }
        val presetName = if (prefsRef.custom) "사용자 조절" else (presetDef?.name ?: "사용자 조절")
        headline = if (globalMode) {
            "전역 믹스(세션 0) 적용 중 · $presetName"
        } else {
            val src = if (sessionPackage.isNotBlank()) friendlyPkg(sessionPackage) else "세션 $target"
            "연결됨 · $src (세션 $target) · $presetName"
        }
        note = when {
            okCount == 0 && globalMode -> "이 기기에서 전역 믹스(세션 0)에 이펙트를 붙이지 못했습니다. 전역 모드를 끄고 재생 앱 세션 자동 감지를 사용하세요."
            okCount == 0 -> "이 세션에 이펙트를 적용하지 못했습니다. 기기 펌웨어가 AudioEffect를 지원하지 않을 수 있습니다."
            else -> "차량 외부 DSP 설정은 변경하지 않습니다. 소리가 울리거나 찌그러지면 프리셋을 'DSP 호환'으로 낮추세요."
        }
        publish()
    }

    /**
     * API 28+ DynamicsProcessing을 세션에 붙이고 모든 채널의 리미터를 켠다.
     * - 문턱 -1.8dB, 비율 20:1, 빠른 어택(1ms)·짧은 릴리즈(60ms), 후처리 게인 0dB(보수적).
     * - 기기 펌웨어가 지원하지 않으면 예외를 던지고, 호출부에서 catch해 크래시 없이 우회한다.
     */
    @android.annotation.TargetApi(Build.VERSION_CODES.P)
    private fun createLimiter(session: Int): DynamicsProcessing {
        val dp = DynamicsProcessing(0, session)
        val cfg = dp.getConfig() ?: throw IllegalStateException("DynamicsProcessing config 없음")
        val channelCount = cfg.getChannelCount()
        if (channelCount <= 0) throw IllegalStateException("DynamicsProcessing 채널 수 0")
        for (i in 0 until channelCount) {
            val ch = cfg.getChannelByChannelIndex(i) ?: continue
            val lim = DynamicsProcessing.Limiter(
                true,
                true,
                -1,
                LIMITER_ATTACK_MS,
                LIMITER_RELEASE_MS,
                LIMITER_RATIO,
                LIMITER_THRESHOLD_DB,
                0.0f
            )
            ch.setLimiter(lim)
            cfg.setChannelTo(i, ch)
        }
        dp.setConfig(cfg)
        return dp
    }

    // ------------------------------------------------------------- state

    private fun effectiveEqGains(): FloatArray {
        val info = eqInfo ?: return FloatArray(0)
        val minDb = info.minMb / 100f
        val maxDb = info.maxMb / 100f
        val stored = prefsRef.eqGainsCsvNullable()
        val presetDef = Presets.list.getOrNull(prefsRef.selectedPreset)
        val out = FloatArray(info.bands)
        for (i in 0 until info.bands) {
            val freq = info.centerFreqsMhz[i] / 1000f
            val raw = if (stored != null) {
                stored.getOrNull(i) ?: 0f
            } else {
                presetDef?.eqGainDb(freq) ?: 0f
            }
            out[i] = raw.coerceIn(minDb, maxDb)
        }
        return out
    }

    private fun buildState(): EngineState {
        revisionCounter += 1
        val selPreset = prefsRef.selectedPreset
        val custom = prefsRef.custom
        val presetDef = Presets.list.getOrNull(selPreset)
        return EngineState(
            masterOn = prefsRef.masterOn,
            selectedPreset = selPreset,
            custom = custom,
            presetLabel = if (custom) "사용자 조절" else (presetDef?.name ?: "사용자 조절"),
            virtualizer = prefsRef.virtualizer,
            bassBoost = prefsRef.bassBoost,
            reverb = prefsRef.reverb.toShort(),
            limiterEnabled = prefsRef.limiterEnabled,
            globalMode = prefsRef.globalMode,
            sessionId = sessionId,
            sessionPackage = sessionPackage,
            contentType = contentType,
            boundSessionId = if (boundSession == UNBOUND) -1 else boundSession,
            headline = headline,
            note = note,
            effects = effectStates,
            eqInfo = eqInfo,
            eqGains = effectiveEqGains(),
            eqMessage = eqMessage,
            revision = revisionCounter
        )
    }

    private fun publish() {
        val snapshot = buildState()
        main.post {
            currentState = snapshot
            val copy: List<() -> Unit>
            synchronized(listeners) { copy = listeners.toList() }
            for (l in copy) {
                try {
                    l()
                } catch (t: Throwable) {
                    Log.w(TAG, "listener failed", t)
                }
            }
        }
    }

    private fun post(block: () -> Unit) {
        try {
            worker.execute {
                try {
                    block()
                } catch (t: Throwable) {
                    Log.e(TAG, "engine task failed", t)
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "engine post failed", t)
        }
    }

    // ------------------------------------------------------------ helpers

    private fun pct(v: Int): String = "${(v / 10.0).roundToInt()}%"

    private fun friendlyPkg(pkg: String): String = when (pkg) {
        "com.google.android.apps.youtube.music" -> "YouTube Music"
        "com.google.android.youtube" -> "YouTube"
        "com.spotify.music" -> "Spotify"
        "com.sec.android.app.music" -> "Samsung Music"
        else -> pkg
    }

    private fun safeName(effect: AudioEffect): String {
        return try {
            val d = effect.getDescriptor()
            val nm = d?.name
            if (nm.isNullOrBlank()) "효과명 없음" else nm
        } catch (t: Throwable) {
            "효과명 없음"
        }
    }

    private fun errText(t: Throwable): String {
        val cls = t.javaClass.simpleName.ifBlank { t.javaClass.name }
        val msg = t.message?.replace('\n', ' ')?.trim().orEmpty()
        val text = if (msg.isBlank()) cls else "$cls: $msg"
        return if (text.length > 110) text.substring(0, 110) + "…" else text
    }
}
