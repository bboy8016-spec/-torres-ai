package com.mstick4.spacetuner

import android.media.audiofx.PresetReverb

/** EQ 곡선의 기준점: (중심 주파수 Hz, 이득 dB) */
data class EqPoint(val hz: Float, val db: Float)

/**
 * 사운드 프리셋 하나.
 * - virtualizer / bassBoost: 0..1000 (Android AudioEffect 강도 단위)
 * - reverb: PresetReverb.PRESET_* 상수
 * - eqPoints: 밴드 중심 주파수별 목표 이득(dB). 선형 보간해서 기기의 밴드 수와 무관하게 적용한다.
 */
data class Preset(
    val id: Int,
    val name: String,
    val summary: String,
    val virtualizer: Int,
    val bassBoost: Int,
    val reverb: Short,
    val eqPoints: List<EqPoint>
) {
    fun eqGainDb(freqHz: Float): Float {
        if (eqPoints.isEmpty()) return 0f
        if (freqHz <= eqPoints.first().hz) return eqPoints.first().db
        if (freqHz >= eqPoints.last().hz) return eqPoints.last().db
        for (i in 0 until eqPoints.size - 1) {
            val a = eqPoints[i]
            val b = eqPoints[i + 1]
            if (freqHz >= a.hz && freqHz <= b.hz) {
                val span = b.hz - a.hz
                val ratio = if (span <= 0f) 0f else (freqHz - a.hz) / span
                return a.db + (b.db - a.db) * ratio
            }
        }
        return 0f
    }
}

object Presets {
    const val INDEX_OFF = 0
    const val INDEX_DSP = 1
    const val INDEX_CONCERT = 2
    const val INDEX_BASS = 3
    const val INDEX_VOCAL = 4

    private fun pt(hz: Float, db: Float) = EqPoint(hz, db)

    val list: List<Preset> = listOf(
        Preset(
            id = INDEX_OFF,
            name = "순정 (OFF)",
            summary = "모든 이펙트를 끄고 원음 그대로 재생합니다.",
            virtualizer = 0,
            bassBoost = 0,
            reverb = PresetReverb.PRESET_NONE,
            eqPoints = emptyList()
        ),
        Preset(
            id = INDEX_DSP,
            name = "DSP 호환 (미세 공간감)",
            summary = "차량 DSP 장착 상태에서도 울림·클리핑이 적은 기본 프리셋. 약한 공간감 + 아주 낮은 저음 보강 + 리버브 없음 + 저역을 살짝 덜어 헤드룸을 남긴 EQ(최대 부스트 +0.8dB).",
            virtualizer = 220,
            bassBoost = 70,
            reverb = PresetReverb.PRESET_NONE,
            eqPoints = listOf(
                pt(60f, -2.0f),
                pt(120f, -1.5f),
                pt(300f, -0.8f),
                pt(700f, 0.0f),
                pt(1500f, 0.4f),
                pt(3500f, 0.8f),
                pt(7000f, 0.6f),
                pt(12000f, 0.3f)
            )
        ),
        Preset(
            id = INDEX_CONCERT,
            name = "공간감 콘서트",
            summary = "넓은 가상 서라운드 + 미디엄 홀 리버브로 공연장 같은 입체감. 저역을 덜고 고역 부스트를 1.2dB 이내로 제한해 찢어짐을 줄였습니다.",
            virtualizer = 780,
            bassBoost = 180,
            reverb = PresetReverb.PRESET_MEDIUMHALL,
            eqPoints = listOf(
                pt(60f, -1.0f),
                pt(150f, -1.0f),
                pt(400f, -0.8f),
                pt(900f, -0.2f),
                pt(2000f, 0.5f),
                pt(4500f, 1.2f),
                pt(9000f, 1.2f),
                pt(14000f, 0.8f)
            )
        ),
        Preset(
            id = INDEX_BASS,
            name = "묵직한 저음",
            summary = "강한 저음 보강 + 저역대 강조 EQ. 저역 부스트를 1.5dB로 제한하고 중저역을 덜어 헤드룸을 남깁니다.",
            virtualizer = 140,
            bassBoost = 720,
            reverb = PresetReverb.PRESET_NONE,
            eqPoints = listOf(
                pt(60f, 1.5f),
                pt(110f, 1.5f),
                pt(200f, 0.5f),
                pt(450f, -0.8f),
                pt(1000f, -0.3f),
                pt(2500f, 0.0f),
                pt(6000f, 0.3f),
                pt(12000f, 0.0f)
            )
        ),
        Preset(
            id = INDEX_VOCAL,
            name = "보컬 또렷",
            summary = "중고음·보컬 대역 강조 + 리버브 없음 + 약한 공간감. 저역을 덜어내고 보컬 부스트를 2.0dB 이내로 제한했습니다.",
            virtualizer = 160,
            bassBoost = 120,
            reverb = PresetReverb.PRESET_NONE,
            eqPoints = listOf(
                pt(60f, -1.5f),
                pt(160f, -1.5f),
                pt(400f, -1.0f),
                pt(900f, 0.0f),
                pt(2000f, 1.5f),
                pt(3800f, 2.0f),
                pt(7500f, 1.0f),
                pt(13000f, 0.3f)
            )
        )
    )

    /** (PresetReverb 상수, 화면 표시 이름) */
    val reverbLabels: List<Pair<Short, String>> = listOf(
        PresetReverb.PRESET_NONE to "없음",
        PresetReverb.PRESET_SMALLROOM to "스몰룸",
        PresetReverb.PRESET_MEDIUMROOM to "미디엄룸",
        PresetReverb.PRESET_LARGEROOM to "라지룸",
        PresetReverb.PRESET_MEDIUMHALL to "미디엄홀",
        PresetReverb.PRESET_LARGEHALL to "대형홀",
        PresetReverb.PRESET_PLATE to "플레이트"
    )

    fun reverbName(value: Short): String {
        for (item in reverbLabels) {
            if (item.first == value) return item.second
        }
        return "없음"
    }
}
