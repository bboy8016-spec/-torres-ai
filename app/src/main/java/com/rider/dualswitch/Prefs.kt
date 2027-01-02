package com.rider.dualswitch

import android.content.Context
import android.content.SharedPreferences

/** 앱 설정 저장소. 모든 값은 로컬 SharedPreferences에만 저장됩니다(네트워크 없음). */
object Prefs {
    const val NAME = "rider_dual_switch"

    const val KEY_OVERLAY_ON = "overlay_on"
    const val KEY_SIZE_DP = "btn_size_dp"
    const val KEY_ALPHA = "idle_alpha"
    const val KEY_FLASH_DURATION = "flash_duration"
    const val KEY_VIBRATE = "vibrate_on"
    const val KEY_POS_X = "pos_x"
    const val KEY_POS_Y = "pos_y"

    const val DEFAULT_SIZE_DP = 72
    const val MIN_SIZE_DP = 44
    const val MAX_SIZE_DP = 104

    /** 평소 투명도(%) — 100 = 완전 불투명, 20 = 아주 흐리게 */
    const val DEFAULT_ALPHA = 80
    const val MIN_ALPHA = 20

    /** 반짝임 자동 중지 시간(ms). 0 = 탭할 때까지 계속 */
    const val DEFAULT_FLASH_MS = 30_000
    const val FLASH_10S = 10_000
    const val FLASH_30S = 30_000
    const val FLASH_UNTIL_TAP = 0

    fun get(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    /** slot 0=짝1 A, 1=짝1 B, 2=짝2 A, 3=짝2 B */
    fun slotKey(slot: Int): String = "slot_pkg_$slot"
}
