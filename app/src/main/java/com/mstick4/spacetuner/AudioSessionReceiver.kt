package com.mstick4.spacetuner

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 매니페스트에 등록된 세션 브로드캐스트 수신기.
 * 재생 앱(YouTube Music 등)이 오디오 이펙트 세션을 열고 닫을 때 쏘는 방송을 받아
 * AudioEngine에 세션 ID를 전달한다.
 */
class AudioSessionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        if (intent == null) return
        try {
            val ctx = context ?: return
            AudioEngine.init(ctx)
            AudioEngine.handleIntent(intent)
        } catch (_: Throwable) {
            // 브로드캐스트 수신 중 예외로 프로세스가 죽지 않도록 보호
        }
    }
}
