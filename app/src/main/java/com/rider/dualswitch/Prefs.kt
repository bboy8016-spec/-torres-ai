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

    /** 오버레이 버튼 2개 배열 방향: "vertical"(세로, 위·아래) / "horizontal"(가로, 좌·우) */
    const val KEY_ORIENTATION = "orientation"
    const val ORIENTATION_VERTICAL = "vertical"
    const val ORIENTATION_HORIZONTAL = "horizontal"
    const val DEFAULT_ORIENTATION = ORIENTATION_VERTICAL

    /** v1.0.1 자동 탐색 재검사(마이그레이션) 1회 실행 표시 */
    const val KEY_MIGRATED_V101 = "migrated_v101"
    /** v1.0.1 마이그레이션 안내 문구(설정 화면에서 한 번 보여 주고 지움) */
    const val KEY_MIGRATION_NOTE_V101 = "migration_note_v101"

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

    /** 사용자가 앱 목록에서 직접 고른 슬롯인지 표시 (true = 직접 선택, 자동 탐색 결과로 덮어쓰지 않음) */
    fun manualKey(slot: Int): String = "slot_manual_$slot"

    fun isManual(prefs: SharedPreferences, slot: Int): Boolean =
        prefs.getBoolean(manualKey(slot), false)

    /** 저장된 배열 방향. 알 수 없는 값이면 기본값(세로) */
    fun getOrientation(prefs: SharedPreferences): String {
        val v = prefs.getString(KEY_ORIENTATION, DEFAULT_ORIENTATION)
        return if (v == ORIENTATION_HORIZONTAL) ORIENTATION_HORIZONTAL else ORIENTATION_VERTICAL
    }
}
