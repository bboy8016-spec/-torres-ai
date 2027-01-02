package com.mstick4.spacetuner

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 엠스틱 부팅 완료 시 '부팅 시 자동 시작' 설정이 켜져 있으면
 * 백그라운드 서비스(포그라운드 서비스)를 자동으로 시작한다.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        val ctx = context ?: return
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != "android.intent.action.QUICKBOOT_POWERON") return
        try {
            AudioEngine.init(ctx)
            if (AudioEngine.prefs().bootAutoStart) {
                SpaceTunerService.start(ctx)
            }
        } catch (_: Throwable) {
            // 부팅 브로드캐스트에서 예외가 나도 시스템에 영향을 주지 않도록 보호
        }
    }
}
