package com.rider.dualswitch

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.util.Locale
import kotlin.math.abs

/**
 * 화면 위에 버튼 2개(짝 1 / 짝 2)를 띄우는 포그라운드 서비스.
 * - 탭: 짝의 두 앱을 A → B → A → B 로 번갈아 실행 (버튼에는 다음에 열릴 앱 아이콘 표시)
 * - 드래그: 두 버튼 묶음을 자유 이동, 위치 저장
 * - 길게 누르기: 설정(MainActivity) 열기
 * - 배달 앱 알림 수신: 다음 앱을 배달 앱(A)으로 리셋 + 고시인성 반짝임 + 진동
 * - 탭으로 반짝임 즉시 종료 (설정에 따라 10초/30초 후 자동 종료)
 */
class OverlayService : Service() {

    companion object {
        private const val CHANNEL_ID = "rider_dual_switch_overlay"
        private const val NOTIF_ID = 1001
        /** 버튼 2개 사이 간격(dp) — 세로면 위아래, 가로면 좌우 */
        private const val GAP_DP = 4

        const val ACTION_START = "com.rider.dualswitch.action.START"
        const val ACTION_STOP = "com.rider.dualswitch.action.STOP"

        @Volatile
        private var instance: OverlayService? = null

        fun isRunning(): Boolean = instance != null

        fun start(ctx: Context) {
            val intent = Intent(ctx, OverlayService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(ctx, intent)
        }

        fun stop(ctx: Context) {
            val intent = Intent(ctx, OverlayService::class.java).setAction(ACTION_STOP)
            try {
                ctx.startService(intent)
            } catch (t: Throwable) {
                // 서비스가 이미 종료됐다면 무시
            }
        }

        /** 설정 변경 즉시 반영 */
        fun refreshIfRunning(ctx: Context) {
            instance?.mainHandler?.post { instance?.applySettings() }
        }

        /** 반짝임 테스트 (pair: 0=1번, 1=2번) */
        fun testFlash(ctx: Context, pair: Int) {
            val svc = instance ?: return
            svc.mainHandler.post { svc.triggerFlash(pair) }
        }

        /** 알림 리스너가 호출 — 패키지명만 전달한다 */
        fun onNotificationFromPackage(ctx: Context, pkg: String) {
            val svc = instance ?: return
            svc.mainHandler.post { svc.handleNotificationPackage(pkg) }
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val prefs: SharedPreferences by lazy { Prefs.get(this) }

    private lateinit var windowManager: WindowManager
    private var root: FrameLayout? = null
    private var panel: LinearLayout? = null
    private val buttons = arrayOfNulls<SwitchButtonView>(2)
    private var layoutParams: WindowManager.LayoutParams? = null
    private var isViewAdded = false

    /** 0 = 다음에 A(배달 앱), 1 = 다음에 B(지도/내비) */
    private val nextTarget = intArrayOf(0, 0)
    private val stopFlashRunnables = arrayOfNulls<Runnable>(2)

    private var applying = false

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == Prefs.KEY_POS_X || key == Prefs.KEY_POS_Y) return@OnSharedPreferenceChangeListener
        mainHandler.post { applySettings() }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        createNotificationChannel()
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
        // v1.0.1: v1.0.0 이 소비자용 앱을 자동 저장했던 슬롯을 한 번만 다시 탐색
        AppDiscovery.migrateV101(this, prefs)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == ACTION_STOP) {
            setOverlayPref(false)
            teardown()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        // 시스템이 재시작시킨 경우(null intent): 사용자가 끈 상태면 종료
        if (intent == null && !prefs.getBoolean(Prefs.KEY_OVERLAY_ON, false)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (action == null && !prefs.getBoolean(Prefs.KEY_OVERLAY_ON, false)) {
            stopSelf()
            return START_NOT_STICKY
        }

        if (!Settings.canDrawOverlays(this)) {
            setOverlayPref(false)
            toast("'다른 앱 위에 표시' 권한이 없어 오버레이를 켤 수 없어요")
            stopSelf()
            return START_NOT_STICKY
        }

        setOverlayPref(true)
        ensureForeground()
        showOverlay()
        return START_STICKY
    }

    override fun onDestroy() {
        try {
            prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
        } catch (t: Throwable) {
        }
        teardown()
        super.onDestroy()
    }

    private fun setOverlayPref(on: Boolean) {
        prefs.edit().putBoolean(Prefs.KEY_OVERLAY_ON, on).apply()
    }

    private fun createNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "듀얼 스위치 오버레이",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "플로팅 버튼이 실행 중임을 알리는 조용한 알림"
            setShowBadge(false)
            enableVibration(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun ensureForeground() {
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            ),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, OverlayService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_dual)
            .setContentTitle("라이더 듀얼 스위치")
            .setContentText("오버레이 실행 중 · 버튼을 길게 눌러 설정 · 탭하여 끄기")
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openApp)
            .addAction(0, "끄기", stopIntent)
            .build()

        val fgsType = if (Build.VERSION.SDK_INT >= 34) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        try {
            ServiceCompat.startForeground(this, NOTIF_ID, notification, fgsType)
        } catch (t: Throwable) {
            // 4-인자 호출이 실패하면 타입을 매니페스트 선언에 맡긴다
            startForeground(NOTIF_ID, notification)
        }
    }

    // ---------------------------------------------------------------- overlay

    private fun showOverlay() {
        if (isViewAdded) return
        instance = this

        val rootView = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
        }
        val horizontal = isHorizontal()
        val panelView = LinearLayout(this).apply {
            orientation = if (horizontal) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            clipChildren = false
            clipToPadding = false
            setPadding(dp(2), dp(2), dp(2), dp(2))
        }

        val sizePx = dp(prefs.getInt(Prefs.KEY_SIZE_DP, Prefs.DEFAULT_SIZE_DP))
        for (pair in 0..1) {
            val v = SwitchButtonView(this)
            attachTouch(v, pair)
            buttons[pair] = v
            panelView.addView(v, LinearLayout.LayoutParams(sizePx, sizePx).apply {
                if (pair == 1) {
                    if (horizontal) leftMargin = dp(GAP_DP) else topMargin = dp(GAP_DP)
                }
            })
        }
        rootView.addView(
            panelView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val savedX = prefs.getInt(Prefs.KEY_POS_X, -1)
        val savedY = prefs.getInt(Prefs.KEY_POS_Y, -1)

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = if (savedX >= 0) savedX else 0
            y = if (savedY >= 0) savedY else dp(120)
        }

        layoutParams = lp
        root = rootView
        panel = panelView

        try {
            windowManager.addView(rootView, lp)
            isViewAdded = true
        } catch (t: Throwable) {
            toast("오버레이를 표시하지 못했어요: ${t.message ?: "권한 확인 필요"}")
            teardown()
            stopSelf()
            return
        }

        applySettings()

        rootView.post {
            if (savedX < 0 || savedY < 0) {
                placeDefault()
            } else {
                clampAndUpdate()
            }
        }
    }

    private fun placeDefault() {
        val lp = layoutParams ?: return
        val rv = root ?: return
        val dm = resources.displayMetrics
        val w = if (rv.width > 0) rv.width else dp(110)
        val h = if (rv.height > 0) rv.height else dp(200)
        lp.x = (dm.widthPixels - w).coerceAtLeast(0)
        lp.y = (dm.heightPixels * 0.30f).toInt().coerceIn(0, (dm.heightPixels - h).coerceAtLeast(0))
        updateLayout()
        savePosition()
    }

    /** force=true 면 좌표가 같아도 WindowManager.updateViewLayout 로 크기·방향 변경을 반영한다 */
    private fun clampAndUpdate(force: Boolean = false) {
        val lp = layoutParams ?: return
        val rv = root ?: return
        val dm = resources.displayMetrics
        val w = if (rv.width > 0) rv.width else dp(110)
        val h = if (rv.height > 0) rv.height else dp(200)
        val newX = lp.x.coerceIn(0, (dm.widthPixels - w).coerceAtLeast(0))
        val newY = lp.y.coerceIn(0, (dm.heightPixels - h).coerceAtLeast(0))
        if (force || newX != lp.x || newY != lp.y) {
            val moved = newX != lp.x || newY != lp.y
            lp.x = newX
            lp.y = newY
            updateLayout()
            if (moved) savePosition()
        }
    }

    private fun updateLayout() {
        val rv = root ?: return
        val lp = layoutParams ?: return
        if (!isViewAdded) return
        try {
            windowManager.updateViewLayout(rv, lp)
        } catch (t: Throwable) {
        }
    }

    private fun savePosition() {
        val lp = layoutParams ?: return
        prefs.edit().putInt(Prefs.KEY_POS_X, lp.x).putInt(Prefs.KEY_POS_Y, lp.y).apply()
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        mainHandler.post { clampAndUpdate() }
    }

    // ---------------------------------------------------------------- settings

    private fun isHorizontal(): Boolean =
        Prefs.getOrientation(prefs) == Prefs.ORIENTATION_HORIZONTAL

    private fun applySettings() {
        if (applying) return
        val rv = root ?: return
        applying = true
        try {
            val horizontal = isHorizontal()
            var layoutChanged = false

            // 배열 방향(세로/가로) 즉시 전환 — 서비스 재시작 없이 LinearLayout 방향을 바꾼다
            val pv = panel
            val wantOrientation = if (horizontal) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            if (pv != null && pv.orientation != wantOrientation) {
                pv.orientation = wantOrientation
                layoutChanged = true
            }

            val sizePx = dp(
                prefs.getInt(Prefs.KEY_SIZE_DP, Prefs.DEFAULT_SIZE_DP)
                    .coerceIn(Prefs.MIN_SIZE_DP, Prefs.MAX_SIZE_DP)
            )
            val gapPx = dp(GAP_DP)
            for (pair in 0..1) {
                val v = buttons[pair] ?: continue
                val lp = v.layoutParams
                if (lp != null && (lp.width != sizePx || lp.height != sizePx)) {
                    lp.width = sizePx
                    lp.height = sizePx
                    layoutChanged = true
                }
                if (lp is LinearLayout.LayoutParams) {
                    val wantLeft = if (horizontal && pair == 1) gapPx else 0
                    val wantTop = if (!horizontal && pair == 1) gapPx else 0
                    if (lp.leftMargin != wantLeft || lp.topMargin != wantTop) {
                        lp.leftMargin = wantLeft
                        lp.topMargin = wantTop
                        layoutChanged = true
                    }
                }
                if (lp != null) v.layoutParams = lp
                v.setAccent(SwitchButtonView.PAIR_ACCENT[pair])
                v.setFlashColors(SwitchButtonView.PAIR_FLASH_1[pair], SwitchButtonView.PAIR_FLASH_2[pair])
                refreshButton(pair)
            }

            if (!isFlashingAny()) {
                rv.alpha = idleAlpha()
            }
            // 방향·크기가 바뀌면 새 크기로 다시 배치하고, 화면 밖으로 나가면 안쪽으로 당긴다
            if (layoutChanged) {
                rv.post {
                    updateLayout()
                    rv.requestLayout()
                    // 재배치(measure/layout) 후 실제 크기 기준으로 다시 안쪽으로 clamp
                    rv.post { clampAndUpdate() }
                }
            } else {
                rv.post { clampAndUpdate() }
            }
        } finally {
            applying = false
        }
    }

    private fun idleAlpha(): Float {
        val pct = prefs.getInt(Prefs.KEY_ALPHA, Prefs.DEFAULT_ALPHA)
            .coerceIn(Prefs.MIN_ALPHA, 100)
        return pct / 100f
    }

    private fun refreshButton(pair: Int) {
        val v = buttons[pair] ?: return
        val slot = pair * 2 + nextTarget[pair]
        val pkg = AppDiscovery.resolveSlot(this, prefs, slot)
        v.setIcon(AppDiscovery.loadIconBitmap(this, pkg, 256))
        val label = AppDiscovery.labelForSlot(this, slot, pkg)
        v.contentDescription = "짝 ${pair + 1} 버튼, 다음 앱: $label"
        v.invalidate()
    }

    private fun isFlashingAny(): Boolean {
        return (buttons[0]?.isFlashing == true) || (buttons[1]?.isFlashing == true)
    }

    // ---------------------------------------------------------------- touch

    private fun attachTouch(v: SwitchButtonView, pair: Int) {
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        val longPressTimeout = ViewConfiguration.getLongPressTimeout().toLong()

        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var dragging = false
        var longPressed = false

        val longPressRunnable = Runnable {
            longPressed = true
            dragging = false
            openSettings()
        }

        v.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    startX = layoutParams?.x ?: 0
                    startY = layoutParams?.y ?: 0
                    dragging = false
                    longPressed = false
                    mainHandler.postDelayed(longPressRunnable, longPressTimeout)
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downRawX
                    val dy = ev.rawY - downRawY
                    if (!longPressed && (abs(dx) > slop || abs(dy) > slop)) {
                        dragging = true
                        mainHandler.removeCallbacks(longPressRunnable)
                        val lp = layoutParams
                        val rv = root
                        if (lp != null && rv != null) {
                            val dm = resources.displayMetrics
                            val w = if (rv.width > 0) rv.width else 0
                            val h = if (rv.height > 0) rv.height else 0
                            val maxX = (dm.widthPixels - w).coerceAtLeast(0)
                            val maxY = (dm.heightPixels - h).coerceAtLeast(0)
                            lp.x = (startX + dx.toInt()).coerceIn(0, maxX)
                            lp.y = (startY + dy.toInt()).coerceIn(0, maxY)
                            updateLayout()
                        }
                    }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    mainHandler.removeCallbacks(longPressRunnable)
                    if (ev.actionMasked == MotionEvent.ACTION_UP) {
                        if (longPressed) {
                            // 이미 설정 화면이 열림
                        } else if (dragging) {
                            savePosition()
                        } else {
                            onButtonTapped(pair)
                        }
                    }
                    dragging = false
                    true
                }

                else -> false
            }
        }
    }

    private fun openSettings() {
        stopFlash(0)
        stopFlash(1)
        val intent = Intent(this, MainActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_CLEAR_TOP
        )
        try {
            startActivity(intent)
        } catch (t: Throwable) {
            toast("설정 화면을 열 수 없어요")
        }
    }

    // ---------------------------------------------------------------- actions

    private fun onButtonTapped(pair: Int) {
        // 반짝이는 중이면 탭 즉시 반짝임 종료
        if (buttons[pair]?.isFlashing == true) {
            stopFlash(pair)
        }
        val target = nextTarget[pair]
        val slot = pair * 2 + target
        val pkg = AppDiscovery.resolveSlot(this, prefs, slot)
        val label = AppDiscovery.labelForSlot(this, slot, pkg)

        if (launchPackage(pkg)) {
            nextTarget[pair] = 1 - target
            refreshButton(pair)
        } else {
            toast("$label 앱이 설치되어 있지 않아요. 설정에서 앱을 골라 주세요.")
        }
    }

    private fun launchPackage(pkg: String): Boolean {
        val pm = packageManager
        var intent: Intent? = try {
            pm.getLaunchIntentForPackage(pkg)
        } catch (t: Throwable) {
            null
        }
        if (intent == null) {
            try {
                val q = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                val ri = pm.queryIntentActivities(q, 0).firstOrNull {
                    it.activityInfo?.packageName == pkg
                }
                val info = ri?.activityInfo
                if (info != null) {
                    intent = Intent(Intent.ACTION_MAIN)
                        .addCategory(Intent.CATEGORY_LAUNCHER)
                        .setClassName(info.packageName, info.name)
                }
            } catch (t: Throwable) {
            }
        }
        val launch = intent ?: return false
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return try {
            startActivity(launch)
            true
        } catch (t: Throwable) {
            false
        }
    }

    // ------------------------------------------------------- notification flash

    private fun handleNotificationPackage(pkg: String) {
        if (!isViewAdded) return
        for (pair in 0..1) {
            val aSlot = pair * 2 // 이 짝의 배달 앱(App A)
            val aPkg = AppDiscovery.resolveSlot(this, prefs, aSlot)
            if (matchesDeliveryApp(pkg, aSlot, aPkg)) {
                nextTarget[pair] = 0
                triggerFlash(pair)
            }
        }
    }

    private fun matchesDeliveryApp(pkg: String, slot: Int, resolvedPkg: String): Boolean {
        // 소비자용 앱(배달의민족/쿠팡이츠 주문 앱) 알림은 배달 앱 알림으로 보지 않는다
        if (AppDiscovery.isExcluded(pkg)) return false
        if (pkg == resolvedPkg) return true
        // 자동 매칭이 실패해 기본 후보(미설치)로 남아 있을 때만 앱 라벨로 한 번 더 확인
        if (!AppDiscovery.isInstalled(this, resolvedPkg)) {
            val label = AppDiscovery.appLabel(this, pkg).replace(" ", "").lowercase(Locale.KOREA)
            for (kw in AppDiscovery.DEFAULT_KEYWORDS[slot]) {
                if (label.contains(kw.replace(" ", "").lowercase(Locale.KOREA))) return true
            }
        }
        return false
    }

    private fun triggerFlash(pair: Int) {
        val v = buttons[pair] ?: return
        val rv = root ?: return

        // 1) 다음 전환 대상을 무조건 배달 앱(A)으로 리셋 + 아이콘 갱신
        nextTarget[pair] = 0
        refreshButton(pair)

        // 2) 평소 투명도를 무시하고 불투명도 100% 즉시 상승 + 반짝임 시작
        stopFlashRunnables[pair]?.let { mainHandler.removeCallbacks(it) }
        v.startFlash()
        rv.alpha = 1f

        // 3) 자동 중지 시간 예약 (0 = 탭할 때까지)
        val durationMs = prefs.getInt(Prefs.KEY_FLASH_DURATION, Prefs.DEFAULT_FLASH_MS)
        if (durationMs > 0) {
            val r = Runnable { stopFlash(pair) }
            stopFlashRunnables[pair] = r
            mainHandler.postDelayed(r, durationMs.toLong())
        } else {
            stopFlashRunnables[pair] = null
        }

        // 4) 짧은 진동 패턴
        if (prefs.getBoolean(Prefs.KEY_VIBRATE, true)) {
            vibrateOnce()
        }
    }

    private fun stopFlash(pair: Int) {
        stopFlashRunnables[pair]?.let { mainHandler.removeCallbacks(it) }
        stopFlashRunnables[pair] = null
        buttons[pair]?.stopFlash()

        if (!isFlashingAny()) {
            root?.alpha = idleAlpha()
        }
    }

    private fun vibrateOnce() {
        try {
            val vibrator = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
            if (!vibrator.hasVibrator()) return
            // 짧게-짧게-길게 (ON/OFF 스위치 느낌)
            val pattern = longArrayOf(0, 140, 90, 140, 90, 220)
            vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
        } catch (t: Throwable) {
        }
    }

    // ---------------------------------------------------------------- teardown

    private fun teardown() {
        mainHandler.removeCallbacksAndMessages(null)
        for (pair in 0..1) {
            stopFlashRunnables[pair] = null
            buttons[pair]?.stopFlash()
            buttons[pair] = null
        }
        val rv = root
        if (isViewAdded && rv != null) {
            try {
                windowManager.removeView(rv)
            } catch (t: Throwable) {
            }
        }
        isViewAdded = false
        root = null
        panel = null
        layoutParams = null
        if (instance === this) instance = null
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun toast(msg: String) {
        try {
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        } catch (t: Throwable) {
        }
    }
}
