package com.mstick4.spacetuner

import android.content.Context
import java.util.Locale

/**
 * 앱 설정 저장소 (SharedPreferences).
 * 사운드 조절값 + 백그라운드/부팅/전역 모드 토글을 보관한다.
 */
class Prefs(context: Context) {
    private val sp = context.applicationContext
        .getSharedPreferences("space_tuner_prefs", Context.MODE_PRIVATE)

    private val defaultPreset: Preset get() = Presets.list[Presets.INDEX_DSP]

    var masterOn: Boolean
        get() = sp.getBoolean("master_on", false)
        set(v) { sp.edit().putBoolean("master_on", v).apply() }

    /** 마지막으로 고른 프리셋 (0..4) */
    var selectedPreset: Int
        get() = sp.getInt("selected_preset", Presets.INDEX_DSP).coerceIn(0, Presets.list.size - 1)
        set(v) { sp.edit().putInt("selected_preset", v.coerceIn(0, Presets.list.size - 1)).apply() }

    /** 슬라이더를 직접 만졌는지 (true면 UI에서 '사용자 조절'로 표시) */
    var custom: Boolean
        get() = sp.getBoolean("custom", false)
        set(v) { sp.edit().putBoolean("custom", v).apply() }

    var virtualizer: Int
        get() = sp.getInt("virtualizer", defaultPreset.virtualizer).coerceIn(0, 1000)
        set(v) { sp.edit().putInt("virtualizer", v.coerceIn(0, 1000)).apply() }

    var bassBoost: Int
        get() = sp.getInt("bass_boost", defaultPreset.bassBoost).coerceIn(0, 1000)
        set(v) { sp.edit().putInt("bass_boost", v.coerceIn(0, 1000)).apply() }

    var reverb: Int
        get() = sp.getInt("reverb", defaultPreset.reverb.toInt())
        set(v) { sp.edit().putInt("reverb", v).apply() }

    /** false: 재생 앱 세션 자동 감지, true: 전역 출력 믹스(세션 0) 사용 */
    var globalMode: Boolean
        get() = sp.getBoolean("global_mode", false)
        set(v) { sp.edit().putBoolean("global_mode", v).apply() }

    /** 엠스틱 부팅 시 자동 시작 */
    var bootAutoStart: Boolean
        get() = sp.getBoolean("boot_auto_start", false)
        set(v) { sp.edit().putBoolean("boot_auto_start", v).apply() }

    /** 백그라운드 상시 실행 (포그라운드 서비스 + 조용한 알림) */
    var backgroundAlways: Boolean
        get() = sp.getBoolean("background_always", false)
        set(v) { sp.edit().putBoolean("background_always", v).apply() }

    /** 클리핑(소리 찢어짐) 방지 리미터 (Android 9+ DynamicsProcessing, 기본 켜짐) */
    var limiterEnabled: Boolean
        get() = sp.getBoolean("limiter_enabled", true)
        set(v) { sp.edit().putBoolean("limiter_enabled", v).apply() }

    /** 프리셋 선택: 값 전체를 프리셋으로 맞추고 개별 조절 흔적을 지운다. */
    fun applyPreset(index: Int) {
        val i = index.coerceIn(0, Presets.list.size - 1)
        val p = Presets.list[i]
        sp.edit()
            .putInt("selected_preset", i)
            .putBoolean("custom", false)
            .putInt("virtualizer", p.virtualizer)
            .putInt("bass_boost", p.bassBoost)
            .putInt("reverb", p.reverb.toInt())
            .putString("eq_bands", "")
            .apply()
    }

    /** 저장된 밴드별 이득(dB) CSV. 비어 있으면 null → 프리셋 곡선을 사용한다. */
    fun eqGainsCsvNullable(): FloatArray? {
        val raw = sp.getString("eq_bands", "") ?: ""
        if (raw.isBlank()) return null
        val parts = raw.split(",")
        if (parts.isEmpty()) return null
        val out = FloatArray(parts.size)
        for (i in parts.indices) {
            out[i] = parts[i].trim().toFloatOrNull() ?: 0f
        }
        return out
    }

    fun setEqGainsCsv(gains: FloatArray) {
        val sb = StringBuilder()
        for (i in gains.indices) {
            if (i > 0) sb.append(",")
            sb.append(String.format(Locale.US, "%.2f", gains[i]))
        }
        sp.edit().putString("eq_bands", sb.toString()).apply()
    }
}
