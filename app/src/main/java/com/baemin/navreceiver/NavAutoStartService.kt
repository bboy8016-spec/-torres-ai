package com.baemin.navreceiver

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.Locale

/**
 * 내비 앱(티맵·카카오내비·네이버지도)이 목적지와 함께 열린 직후,
 * 화면에 나타난 '안내 시작' 버튼을 정확히 한 번만 자동으로 눌러 주는 접근성 서비스.
 *
 * 안전장치:
 * - ReceiverService가 내비 앱을 실행할 때 prefs.autoStart가 켜져 있고 접근성 권한이 있을 때만
 *   arm(pkg, 15초)으로 무장한다.
 * - 대상 패키지(티맵·카카오내비·네이버지도)의 창 이벤트만 본다.
 * - 문구가 '안내 시작'·'길안내 시작'·'바로 안내'에 해당하고 취소/닫기 등 부정 문구가 없는
 *   클릭 가능한 노드만 누른다. 누르는 즉시 무장 해제(armedUntil = 0)되어 다시 누르지 않는다.
 * - 15초 안에 찾지 못하면 자동으로 무장 해제된다.
 */
class NavAutoStartService : AccessibilityService() {

    companion object {
        const val DEFAULT_WINDOW_MS = 15_000L

        val SUPPORTED_PACKAGES = listOf(
            "com.skt.tmap.ku",
            "com.skt.skaf.l001mtm091",
            "com.locnall.KimGiSa",
            "com.nhn.android.nmap"
        )

        private val START_TARGETS = listOf("안내시작", "길안내시작", "바로안내")
        private val NEGATIVE_WORDS = listOf("취소", "닫기", "그만", "종료", "중단", "해제", "삭제", "거절")

        @Volatile
        private var armedUntil: Long = 0L

        @Volatile
        private var targetPackage: String = ""

        @Volatile
        private var resultListener: ((Boolean, String) -> Unit)? = null

        @Volatile
        private var instance: NavAutoStartService? = null

        /** 접근성 설정에서 이 서비스가 켜져 있는지 확인 */
        fun isEnabled(context: Context): Boolean {
            return try {
                val raw = Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                ) ?: return false
                val full = "${context.packageName}/${NavAutoStartService::class.java.name}"
                val short = "${context.packageName}/.${NavAutoStartService::class.java.simpleName}"
                raw.split(':').any { it.equals(full, true) || it.equals(short, true) }
            } catch (_: Throwable) {
                false
            }
        }

        fun isArmed(): Boolean = armedUntil > 0L

        /** 내비 앱 실행 직전에 호출. pkg가 지원 대상이 아니면 아무 것도 하지 않는다. */
        fun arm(pkg: String, windowMs: Long = DEFAULT_WINDOW_MS, onResult: ((Boolean, String) -> Unit)? = null) {
            if (pkg !in SUPPORTED_PACKAGES) {
                disarm()
                return
            }
            val until = System.currentTimeMillis() + windowMs
            targetPackage = pkg
            resultListener = onResult
            armedUntil = until
            try {
                instance?.scheduleTimeout(until, windowMs)
            } catch (_: Throwable) {
            }
        }

        fun disarm() {
            armedUntil = 0L
            targetPackage = ""
            resultListener = null
            try {
                instance?.cancelTimeout()
            } catch (_: Throwable) {
            }
        }

        private fun complete(ok: Boolean, message: String) {
            val listener = resultListener
            disarm()
            try {
                listener?.invoke(ok, message)
            } catch (_: Throwable) {
            }
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    private val timeoutRunnable = Runnable {
        val until = armedUntil
        if (until != 0L && System.currentTimeMillis() >= until) {
            complete(false, "15초 안에 '안내 시작' 버튼을 찾지 못했습니다")
        }
    }

    fun scheduleTimeout(until: Long, delayMs: Long) {
        mainHandler.removeCallbacks(timeoutRunnable)
        mainHandler.postDelayed(timeoutRunnable, delayMs.coerceAtLeast(0L))
    }

    fun cancelTimeout() {
        mainHandler.removeCallbacks(timeoutRunnable)
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        try {
            val info = serviceInfo ?: AccessibilityServiceInfo()
            info.packageNames = SUPPORTED_PACKAGES.toTypedArray()
            info.eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
                AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
            info.feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
            info.notificationTimeout = 100L
            info.flags = info.flags or
                AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS or
                AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            serviceInfo = info
        } catch (_: Throwable) {
        }
        val until = armedUntil
        if (until != 0L) {
            val remain = until - System.currentTimeMillis()
            if (remain > 0) {
                scheduleTimeout(until, remain)
            } else {
                complete(false, "15초 안에 '안내 시작' 버튼을 찾지 못했습니다")
            }
        }
    }

    override fun onInterrupt() {
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        instance = null
        cancelTimeout()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        cancelTimeout()
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val until = armedUntil
        if (until == 0L) return
        if (System.currentTimeMillis() > until) {
            complete(false, "15초 안에 '안내 시작' 버튼을 찾지 못했습니다")
            return
        }
        val pkg = targetPackage
        if (pkg.isBlank()) return
        val eventPkg = try {
            event.packageName?.toString()
        } catch (_: Throwable) {
            null
        } ?: return
        if (eventPkg != pkg) return
        val root = try {
            rootInActiveWindow
        } catch (_: Throwable) {
            null
        } ?: return
        val hit = try {
            findStartNode(root)
        } catch (_: Throwable) {
            null
        } ?: return
        val clicked = try {
            hit.node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        } catch (_: Throwable) {
            false
        }
        if (clicked) {
            complete(true, "'${hit.label}' 자동 클릭 완료")
        } else {
            complete(false, "'${hit.label}' 버튼을 찾았지만 클릭하지 못했습니다")
        }
    }

    private data class Hit(val node: AccessibilityNodeInfo, val label: String)

    private fun findStartNode(root: AccessibilityNodeInfo): Hit? {
        val stack = ArrayList<AccessibilityNodeInfo>()
        stack.add(root)
        var visited = 0
        while (stack.isNotEmpty() && visited < 600) {
            val node = stack.removeAt(stack.size - 1)
            visited++
            val label = labelOf(node)
            if (label.isNotEmpty() && isStartLabel(label)) {
                val clickable = clickableNode(node)
                if (clickable != null) return Hit(clickable, label)
            }
            val count = try {
                node.childCount
            } catch (_: Throwable) {
                0
            }
            for (i in 0 until count) {
                val child = try {
                    node.getChild(i)
                } catch (_: Throwable) {
                    null
                }
                if (child != null) stack.add(child)
            }
        }
        return null
    }

    private fun labelOf(node: AccessibilityNodeInfo): String {
        val text = try {
            node.text?.toString()?.trim().orEmpty()
        } catch (_: Throwable) {
            ""
        }
        val desc = try {
            node.contentDescription?.toString()?.trim().orEmpty()
        } catch (_: Throwable) {
            ""
        }
        return when {
            text.isEmpty() -> desc
            desc.isEmpty() -> text
            else -> "$text $desc"
        }
    }

    private fun normalize(raw: String): String {
        return raw.replace(Regex("\\s+"), "")
            .replace("\u200B", "")
            .replace("\uFEFF", "")
            .lowercase(Locale.ROOT)
    }

    private fun isStartLabel(label: String): Boolean {
        val n = normalize(label)
        if (n.isEmpty()) return false
        for (neg in NEGATIVE_WORDS) {
            if (n.contains(neg)) return false
        }
        for (t in START_TARGETS) {
            if (n.contains(t)) return true
        }
        return false
    }

    private fun clickableNode(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth < 6) {
            val ok = try {
                cur.isClickable && cur.isEnabled
            } catch (_: Throwable) {
                false
            }
            if (ok) return cur
            cur = try {
                cur.parent
            } catch (_: Throwable) {
                null
            }
            depth++
        }
        return null
    }
}
