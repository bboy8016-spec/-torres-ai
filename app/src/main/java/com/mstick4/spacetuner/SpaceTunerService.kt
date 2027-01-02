package com.mstick4.spacetuner

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

/**
 * 백그라운드 상시 실행 서비스.
 * - 조용한(무음·낮은 중요도) 상단 알림에 마스터 ON/OFF 토글 버튼을 포함한다.
 * - START_STICKY로 시스템이 종료해도 되살아나게 한다.
 * - Android 14(targetSdk 34) 규정에 맞게 foregroundServiceType="mediaPlayback"을 사용한다.
 */
class SpaceTunerService : Service() {

    companion object {
        private const val TAG = "SpaceTunerSvc"
        const val CHANNEL_ID = "space_tuner_service"
        const val NOTIF_ID = 4101

        const val ACTION_START = "com.mstick4.spacetuner.action.START"
        const val ACTION_STOP = "com.mstick4.spacetuner.action.STOP"
        const val ACTION_TOGGLE = "com.mstick4.spacetuner.action.TOGGLE_MASTER"

        @Volatile
        var running: Boolean = false
            private set

        fun start(context: Context) {
            try {
                val i = Intent(context, SpaceTunerService::class.java)
                i.setAction(ACTION_START)
                ContextCompat.startForegroundService(context, i)
            } catch (t: Throwable) {
                Log.w(TAG, "service start failed", t)
            }
        }

        fun stop(context: Context) {
            try {
                val i = Intent(context, SpaceTunerService::class.java)
                i.setAction(ACTION_STOP)
                context.startService(i)
            } catch (t: Throwable) {
                Log.w(TAG, "service stop request failed", t)
                try {
                    context.stopService(Intent(context, SpaceTunerService::class.java))
                } catch (_: Throwable) {
                }
            }
        }
    }

    private var foregroundStarted = false

    private val engineListener: () -> Unit = {
        updateNotification()
    }

    override fun onCreate() {
        super.onCreate()
        running = true
        AudioEngine.init(applicationContext)
        createChannel()
        AudioEngine.addListener(engineListener)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        AudioEngine.init(applicationContext)
        val action = intent?.action

        if (action == ACTION_STOP) {
            try {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            } catch (_: Throwable) {
            }
            foregroundStarted = false
            stopSelf()
            return START_NOT_STICKY
        }

        if (!foregroundStarted) {
            val notification = buildNotification()
            try {
                val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                } else {
                    0
                }
                ServiceCompat.startForeground(this, NOTIF_ID, notification, type)
                foregroundStarted = true
            } catch (t: Throwable) {
                Log.e(TAG, "ServiceCompat.startForeground failed", t)
                try {
                    startForeground(NOTIF_ID, notification)
                    foregroundStarted = true
                } catch (t2: Throwable) {
                    Log.e(TAG, "startForeground failed", t2)
                }
            }
        }

        if (action == ACTION_TOGGLE) {
            AudioEngine.toggleMaster()
        }

        updateNotification()
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        foregroundStarted = false
        AudioEngine.removeListener(engineListener)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val ch = NotificationChannel(
                    CHANNEL_ID,
                    "공간감 사운드 상시 실행",
                    NotificationManager.IMPORTANCE_LOW
                )
                ch.description = "엠스틱에서 공간감 사운드가 백그라운드로 동작할 때 표시되는 조용한 알림"
                ch.setShowBadge(false)
                ch.enableVibration(false)
                ch.setSound(null, null)
                ch.lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                nm.createNotificationChannel(ch)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "channel failed", t)
        }
    }

    private fun buildNotification(): Notification {
        val st = AudioEngine.state()
        val openIntent = PendingIntent.getActivity(
            this,
            1,
            Intent(this, MainActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            ),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val toggleIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, SpaceTunerService::class.java).setAction(ACTION_TOGGLE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val on = st.masterOn && st.selectedPreset != Presets.INDEX_OFF
        val title = "토레스 공간감 사운드 · ${if (on) "ON" else "OFF"}"
        val text = buildString {
            append(st.headline)
            if (st.note.isNotBlank()) append(" · ").append(st.note)
            append(" · 프리셋: ").append(st.presetLabel)
        }
        val toggleLabel = if (st.masterOn) "이펙트 OFF" else "이펙트 ON"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_space)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(0, toggleLabel, toggleIntent)
            .build()
    }

    private fun updateNotification() {
        if (!foregroundStarted) return
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIF_ID, buildNotification())
        } catch (t: Throwable) {
            Log.w(TAG, "notify failed", t)
        }
    }
}
