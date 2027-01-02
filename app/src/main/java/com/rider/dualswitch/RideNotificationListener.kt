package com.rider.dualswitch

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * 배달 앱(배민커넥트 / 쿠팡이츠)의 새 알림이 왔는지만 패키지명으로 감지한다.
 * - 화면 내용 읽기 없음, 자동 클릭 없음, AccessibilityService 아님
 * - 알림이 왔을 때 하는 일: (1) 해당 버튼의 다음 앱을 배달 앱으로 리셋 (2) 버튼 반짝임 + 진동
 *   → 실제 앱 전환은 사용자가 버튼을 탭할 때만 일어난다.
 */
class RideNotificationListener : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        try {
            val pkg = sbn.packageName ?: return
            if (pkg == packageName) return

            val notification = sbn.notification ?: return
            val flags = notification.flags
            // 상시 표시(포그라운드 서비스 등) 알림은 새 주문 알림이 아니므로 무시
            if ((flags and Notification.FLAG_ONGOING_EVENT) != 0) return

            // 제목·본문이 모두 비어 있는 조용한 알림은 무시
            val extras = notification.extras
            val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
            val text = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
            if (title.isBlank() && text.isBlank()) return

            OverlayService.onNotificationFromPackage(this, pkg)
        } catch (t: Throwable) {
            // 알림 감지 중 어떤 예외도 크래시로 이어지지 않게 한다.
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        // 사용하지 않음
    }
}
