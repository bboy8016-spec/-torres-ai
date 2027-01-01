package com.baemin.navreceiver

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothServerSocket
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

class ReceiverService : Service() {

    companion object {
        const val ACTION_START = "com.baemin.navreceiver.ACTION_START"
        const val ACTION_STOP = "com.baemin.navreceiver.ACTION_STOP"
        const val ACTION_RELOAD = "com.baemin.navreceiver.ACTION_RELOAD"
        const val CHANNEL_STATUS = "nav_receiver_status"
        const val CHANNEL_ALERT = "nav_receiver_alert"
        const val NOTIF_ID = 4201
        private const val OPEN_NOTIF_BASE = 4300

        @Volatile
        var isRunning: Boolean = false
            private set
    }

    private lateinit var prefs: Prefs
    private val dedupLock = Any()
    private val seenIds = ArrayList<String>()

    @Volatile
    private var generation = 0

    @Volatile
    private var serverSocket: BluetoothServerSocket? = null

    @Volatile
    private var httpConn: HttpURLConnection? = null

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        prefs.ensureRelayDefaults()
        createChannels()
        isRunning = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action ?: ACTION_START) {
            ACTION_STOP -> {
                prefs.wantRunning = false
                shutdownWorker()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_RELOAD -> {
                startForegroundCompat(buildForegroundNotification(currentSummary()))
                restartWorker()
            }
            else -> {
                prefs.wantRunning = true
                startForegroundCompat(buildForegroundNotification(currentSummary()))
                restartWorker()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        shutdownWorker()
        isRunning = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannels() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val status = NotificationChannel(CHANNEL_STATUS, "수신 상태", NotificationManager.IMPORTANCE_LOW).apply {
            description = "엠스틱 내비 수신 서비스 상태"
            setShowBadge(false)
        }
        val alert = NotificationChannel(CHANNEL_ALERT, "목적지 도착", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "목적지가 도착했을 때 내비를 여는 알림"
        }
        nm.createNotificationChannel(status)
        nm.createNotificationChannel(alert)
    }

    private fun buildForegroundNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this,
            1,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_STATUS)
            .setSmallIcon(R.drawable.ic_stat_nav)
            .setContentTitle("엠스틱 내비 수신 중")
            .setContentText(text)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(open)
            .build()
    }

    private fun startForegroundCompat(notification: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(NOTIF_ID, notification)
            }
        } catch (_: Throwable) {
            try {
                startForeground(NOTIF_ID, notification)
            } catch (_: Throwable) {
            }
        }
    }

    private fun currentSummary(): String {
        return if (prefs.useRelay) {
            "인터넷 중계 · ${prefs.statusRelay.ifBlank { "준비 중" }}"
        } else {
            "블루투스 · ${prefs.statusBt.ifBlank { "준비 중" }}"
        }
    }

    private fun updateNotification() {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIF_ID, buildForegroundNotification(currentSummary()))
        } catch (_: Throwable) {
        }
    }

    private fun setBtStatus(text: String) {
        prefs.statusBt = text
        updateNotification()
    }

    private fun setRelayStatus(text: String) {
        prefs.statusRelay = text
        updateNotification()
    }

    private fun restartWorker() {
        generation += 1
        val gen = generation
        closeCurrentSockets()
        if (prefs.useRelay) {
            prefs.statusRelay = "연결 준비 중..."
            updateNotification()
            Thread { relayLoop(gen) }.start()
        } else {
            prefs.statusBt = "블루투스 대기 준비 중..."
            updateNotification()
            Thread { btLoop(gen) }.start()
        }
    }

    private fun shutdownWorker() {
        generation += 1
        closeCurrentSockets()
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Throwable) {
        }
    }

    private fun closeCurrentSockets() {
        try {
            serverSocket?.close()
        } catch (_: Throwable) {
        }
        serverSocket = null
        try {
            httpConn?.disconnect()
        } catch (_: Throwable) {
        }
        httpConn = null
    }

    @SuppressLint("MissingPermission")
    private fun btLoop(gen: Int) {
        while (gen == generation) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
            ) {
                setBtStatus("블루투스 권한 필요 — 권한 설정에서 허용해 주세요")
                sleepQuiet(3000)
                continue
            }
            val adapter = BluetoothSpp.adapter(this)
            if (adapter == null) {
                setBtStatus("이 기기에는 블루투스가 없습니다")
                sleepQuiet(5000)
                continue
            }
            if (!adapter.isEnabled) {
                setBtStatus("블루투스가 꺼져 있습니다 — 켜면 자동으로 대기합니다")
                sleepQuiet(3000)
                continue
            }
            var server: BluetoothServerSocket? = null
            try {
                val srv = adapter.listenUsingRfcommWithServiceRecord(BluetoothSpp.SPP_NAME, BluetoothSpp.SERVICE_UUID)
                server = srv
                serverSocket = srv
                val waitingText = "대기 중 — 페어링된 폰의 전송을 기다립니다"
                setBtStatus(waitingText)
                while (gen == generation) {
                    val socket = try {
                        srv.accept()
                    } catch (e: Throwable) {
                        if (gen != generation) break
                        throw e
                    }
                    try {
                        socket.use { s ->
                            val line = BufferedReader(InputStreamReader(s.inputStream, Charsets.UTF_8)).readLine()
                            if (!line.isNullOrBlank()) {
                                setBtStatus("데이터 수신됨")
                                handlePlainPayload(line, "블루투스")
                                if (gen == generation) setBtStatus(waitingText)
                            }
                        }
                    } catch (_: Throwable) {
                        if (gen == generation) setBtStatus(waitingText)
                    }
                }
            } catch (e: SecurityException) {
                if (gen == generation) setBtStatus("블루투스 권한이 없습니다")
                sleepQuiet(3000)
            } catch (e: Throwable) {
                if (gen == generation) setBtStatus("블루투스 오류: ${e.javaClass.simpleName} — 다시 시도 중")
                sleepQuiet(2000)
            } finally {
                try {
                    server?.close()
                } catch (_: Throwable) {
                }
                if (serverSocket === server) serverSocket = null
            }
        }
    }

    private fun relayLoop(gen: Int) {
        var backoff = 1000L
        while (gen == generation) {
            val topic = prefs.relayTopic.trim()
            val pin = prefs.relayPin.trim()
            if (topic.isEmpty() || pin.isEmpty() || !NtfyRelay.validateTopic(topic)) {
                setRelayStatus("설정 필요 — 주제와 PIN을 확인해 주세요")
                sleepQuiet(3000)
                continue
            }
            val base = NtfyRelay.normalizeBase(prefs.relayBase)
            var conn: HttpURLConnection? = null
            var retryDelay = backoff
            try {
                val url = URL("$base/$topic/json")
                val c = url.openConnection() as HttpURLConnection
                conn = c
                httpConn = c
                c.connectTimeout = 10000
                c.readTimeout = 90000
                c.setRequestProperty("Accept", "application/json")
                c.setRequestProperty("Cache-Control", "no-cache")
                val code = c.responseCode
                if (code != 200) {
                    setRelayStatus("중계 서버 오류 HTTP ${code} — 재시도 중")
                    retryDelay = (backoff * 2).coerceAtMost(15000)
                } else {
                    setRelayStatus("연결됨 — 새 목적지를 기다리는 중")
                    backoff = 1000L
                    retryDelay = backoff
                    val reader = BufferedReader(InputStreamReader(c.inputStream, Charsets.UTF_8))
                    while (gen == generation) {
                        val line = reader.readLine() ?: break
                        if (line.isBlank()) continue
                        try {
                            val o = JSONObject(line)
                            if (o.optString("event") == "message") {
                                val msg = o.optString("message")
                                if (msg.isNotBlank()) {
                                    val plain = Crypto.decrypt(msg, topic, pin)
                                    if (plain == null) {
                                        setRelayStatus("복호화 실패 — 주제/PIN이 송신 앱과 같은지 확인")
                                    } else {
                                        handlePlainPayload(plain, "인터넷 중계")
                                        if (gen == generation) setRelayStatus("연결됨 — 새 목적지를 기다리는 중")
                                    }
                                }
                            }
                        } catch (_: Throwable) {
                        }
                    }
                    if (gen == generation) setRelayStatus("연결이 끊겨 다시 연결합니다")
                }
            } catch (e: Throwable) {
                if (gen == generation) setRelayStatus("연결 오류: ${e.javaClass.simpleName} — 재시도 중")
                retryDelay = (backoff * 2).coerceAtMost(15000)
            } finally {
                try {
                    conn?.disconnect()
                } catch (_: Throwable) {
                }
                if (httpConn === conn) httpConn = null
            }
            sleepQuiet(retryDelay)
            backoff = if (backoff < 15000) backoff * 2 else backoff
        }
    }

    private fun handlePlainPayload(plain: String, via: String) {
        val payload = NavPayload.fromJson(plain)
        if (payload == null) {
            prefs.lastReceived = "받은 데이터 형식이 올바르지 않습니다"
            prefs.lastReceivedAt = System.currentTimeMillis()
            return
        }
        if (payload.id.isNotEmpty()) {
            var duplicate = false
            synchronized(dedupLock) {
                if (seenIds.contains(payload.id)) {
                    duplicate = true
                } else {
                    seenIds.add(payload.id)
                    if (seenIds.size > 50) seenIds.removeAt(0)
                }
            }
            if (duplicate) return
        }
        val now = System.currentTimeMillis()
        if (payload.kind == "test") {
            prefs.addHistory(HistoryItem(now, via, "테스트 신호 수신", "수신 성공", true))
            prefs.lastReceived = "테스트 신호 수신 성공"
            prefs.lastReceivedAt = now
            return
        }
        var receivedName = payload.name.trim()
        var receivedAddr = payload.addr.trim()
        val mode = prefs.navMode
        val appPref: String? = when (mode) {
            "kakao" -> NavLauncher.APP_KAKAO
            "tmap" -> NavLauncher.APP_TMAP
            "naver" -> NavLauncher.APP_NAVER
            else -> when (payload.hint) {
                "kakao" -> NavLauncher.APP_KAKAO
                "tmap" -> NavLauncher.APP_TMAP
                "naver" -> NavLauncher.APP_NAVER
                else -> null
            }
        }

        // 좌표가 없으면 주소 → 이름 순으로 최대 1건 지오코딩(최대 3초)해서 좌표를 확보한다.
        // 이 루프는 btLoop/relayLoop 백그라운드 스레드에서 실행된다.
        var lat: Double? = payload.lat
        var lng: Double? = payload.lng
        val coordNote: String
        if (payload.lat != null && payload.lng != null) {
            val baseNote = "좌표수신(${NavLauncher.formatCoords(payload.lat, payload.lng)})"
            if (receivedName.isBlank() && receivedAddr.isBlank()) {
                // 배민의 kakaomap:// 링크처럼 이름·주소가 비어 오면 좌표를 주소로 역변환한다.
                // (카카오내비는 destination.name이 비면 길안내 인텐트를 무시하므로 비면 안 됨)
                val rev = AddressGeocoder.reverse(this, payload.lat, payload.lng)
                if (!rev.isNullOrBlank()) {
                    receivedName = rev
                    receivedAddr = rev
                    coordNote = "${baseNote} · 역변환성공(${rev})"
                } else {
                    receivedName = "목적지"
                    receivedAddr = "목적지"
                    coordNote = "${baseNote} · 역변환실패→'목적지'"
                }
            } else {
                coordNote = baseNote
            }
        } else {
            lat = null
            lng = null
            val partial = payload.lat != null || payload.lng != null
            val partialNote = if (partial) "(일부만수신)" else ""
            var resolved: Pair<Double, Double>? = null
            var resolvedFrom = ""
            if (receivedAddr.isNotBlank()) {
                val hit = AddressGeocoder.resolve(this, receivedAddr)
                if (hit != null) {
                    resolved = hit
                    resolvedFrom = "주소"
                }
            }
            if (resolved == null && receivedName.isNotBlank() && receivedName != receivedAddr) {
                val hit = AddressGeocoder.resolve(this, receivedName)
                if (hit != null) {
                    resolved = hit
                    resolvedFrom = "이름"
                }
            }
            val hit = resolved
            if (hit != null) {
                lat = hit.first
                lng = hit.second
                coordNote = "좌표없음${partialNote}→변환성공(${resolvedFrom}:${NavLauncher.formatCoords(hit.first, hit.second)})"
            } else {
                coordNote = "좌표없음${partialNote}→변환실패(검색어전달)"
            }
        }
        val name = receivedName.ifBlank { receivedAddr }.ifBlank { "목적지" }
        val receivedNameText = receivedName.ifBlank { "-" }
        val receivedAddrText = receivedAddr.ifBlank { "-" }
        val recvNote = "수신[이름='${receivedNameText}', 주소='${receivedAddrText}'] · ${coordNote}"

        val plan = NavLauncher.buildPlan(this, receivedName, receivedAddr, lat, lng, appPref)
        if (plan == null) {
            prefs.addHistory(HistoryItem(now, via, name, "${recvNote} · 실행할 주소 정보가 없습니다", false))
            prefs.lastReceived = "${name} — ${recvNote} · 주소 정보 없음"
            prefs.lastReceivedAt = now
            return
        }
        val canLaunchNow = MainActivity.isVisible ||
            Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            Settings.canDrawOverlays(this)
        if (canLaunchNow) {
            armAutoStartIfNeeded(plan, name, via)
            val result = NavLauncher.launch(this, plan)
            if (!result.launched || result.message.contains("대체 실행")) {
                NavAutoStartService.disarm()
            }
            val detail = "${recvNote} · 방식=${plan.method} · ${plan.description} ${result.message}"
            prefs.addHistory(HistoryItem(now, via, name, detail, result.launched))
            prefs.lastReceived = "${name} — ${coordNote} · ${plan.description} ${result.message}"
            prefs.lastReceivedAt = now
        } else {
            postOpenNotification(name, plan)
            val detail = "알림을 누르면 내비가 열립니다 (자동 실행 권한 없음: '화면 위 표시' 허용 권장)"
            prefs.addHistory(
                HistoryItem(now, via, name, "${recvNote} · 방식=${plan.method} · ${plan.description} · ${detail}", true)
            )
            prefs.lastReceived = "${name} — ${coordNote} · ${plan.description} · ${detail}"
            prefs.lastReceivedAt = now
        }
    }

    /**
     * 내비 앱을 직접 실행할 때만 '안내 시작' 자동 클릭을 15초간 무장한다.
     * pref 스위치 OFF 또는 접근성 권한 미허용이면 무장하지 않는다.
     */
    private fun armAutoStartIfNeeded(plan: NavLauncher.LaunchPlan, name: String, via: String) {
        try {
            if (!prefs.autoStart) return
            if (!NavAutoStartService.isEnabled(this)) return
            val pkg = plan.intent.`package` ?: return
            if (pkg !in NavAutoStartService.SUPPORTED_PACKAGES) return
            NavAutoStartService.arm(pkg, NavAutoStartService.DEFAULT_WINDOW_MS) { ok, message ->
                try {
                    val now = System.currentTimeMillis()
                    val detail = "자동 시작: ${message}"
                    prefs.addHistory(HistoryItem(now, via, name, detail, ok))
                    prefs.lastReceived = "${name} — ${detail}"
                    prefs.lastReceivedAt = now
                } catch (_: Throwable) {
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun postOpenNotification(name: String, plan: NavLauncher.LaunchPlan) {
        try {
            val reqCode = 5000 + (name.hashCode() and 0x0FFF)
            val pi = PendingIntent.getActivity(
                this,
                reqCode,
                plan.intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notif = NotificationCompat.Builder(this, CHANNEL_ALERT)
                .setSmallIcon(R.drawable.ic_stat_nav)
                .setContentTitle("목적지 도착: ${name}")
                .setContentText("눌러서 ${plan.description}")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build()
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(OPEN_NOTIF_BASE + (name.hashCode() and 0x0FFF), notif)
        } catch (_: Throwable) {
        }
    }

    private fun sleepQuiet(ms: Long) {
        try {
            Thread.sleep(ms)
        } catch (_: InterruptedException) {
        }
    }
}
