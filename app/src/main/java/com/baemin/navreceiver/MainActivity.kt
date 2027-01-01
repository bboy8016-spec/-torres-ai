package com.baemin.navreceiver

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.widget.Button
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    companion object {
        @Volatile
        var isVisible: Boolean = false
            private set
    }

    private lateinit var prefs: Prefs
    private lateinit var tvPermissions: TextView
    private lateinit var btnOpenPermissions: Button
    private lateinit var btnBatteryOpt: Button
    private lateinit var tvStatusBt: TextView
    private lateinit var tvStatusRelay: TextView
    private lateinit var tvLast: TextView
    private lateinit var btnStart: Button
    private lateinit var btnStop: Button
    private lateinit var swTransport: CompoundButton
    private lateinit var tvTransportHint: TextView
    private lateinit var editRelayBase: EditText
    private lateinit var editRelayTopic: EditText
    private lateinit var btnCopyTopic: Button
    private lateinit var editRelayPin: EditText
    private lateinit var btnCopyPin: Button
    private lateinit var btnNewTopic: Button
    private lateinit var btnNewPin: Button
    private lateinit var btnSaveRelay: Button
    private lateinit var rgNavMode: RadioGroup
    private lateinit var rbFollow: RadioButton
    private lateinit var rbKakao: RadioButton
    private lateinit var rbTmap: RadioButton
    private lateinit var rbNaver: RadioButton
    private lateinit var swAutoStart: CompoundButton
    private lateinit var btnAccessibility: Button
    private lateinit var tvHistory: TextView

    private val handler = Handler(Looper.getMainLooper())
    private val timeFmt = SimpleDateFormat("MM-dd HH:mm:ss", Locale.KOREA)

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        if (ReceiverService.isRunning) reloadService()
        refreshUi()
    }

    private val ticker = object : Runnable {
        override fun run() {
            refreshUi()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)
        prefs.ensureRelayDefaults()

        tvPermissions = findViewById(R.id.tvPermissions)
        btnOpenPermissions = findViewById(R.id.btnOpenPermissions)
        btnBatteryOpt = findViewById(R.id.btnBatteryOpt)
        tvStatusBt = findViewById(R.id.tvStatusBt)
        tvStatusRelay = findViewById(R.id.tvStatusRelay)
        tvLast = findViewById(R.id.tvLast)
        btnStart = findViewById(R.id.btnStart)
        btnStop = findViewById(R.id.btnStop)
        swTransport = findViewById(R.id.swTransport)
        tvTransportHint = findViewById(R.id.tvTransportHint)
        editRelayBase = findViewById(R.id.editRelayBase)
        editRelayTopic = findViewById(R.id.editRelayTopic)
        btnCopyTopic = findViewById(R.id.btnCopyTopic)
        editRelayPin = findViewById(R.id.editRelayPin)
        btnCopyPin = findViewById(R.id.btnCopyPin)
        btnNewTopic = findViewById(R.id.btnNewTopic)
        btnNewPin = findViewById(R.id.btnNewPin)
        btnSaveRelay = findViewById(R.id.btnSaveRelay)
        rgNavMode = findViewById(R.id.rgNavMode)
        rbFollow = findViewById(R.id.rbFollow)
        rbKakao = findViewById(R.id.rbKakao)
        rbTmap = findViewById(R.id.rbTmap)
        rbNaver = findViewById(R.id.rbNaver)
        swAutoStart = findViewById(R.id.swAutoStart)
        btnAccessibility = findViewById(R.id.btnAccessibility)
        tvHistory = findViewById(R.id.tvHistory)

        editRelayBase.setText(prefs.relayBase)
        editRelayTopic.setText(prefs.relayTopic)
        editRelayPin.setText(prefs.relayPin)

        swTransport.isChecked = prefs.useRelay
        swTransport.setOnCheckedChangeListener { _, checked ->
            prefs.useRelay = checked
            updateTransportHint()
            if (ReceiverService.isRunning) reloadService()
            refreshUi()
        }

        when (prefs.navMode) {
            "kakao" -> rbKakao.isChecked = true
            "tmap" -> rbTmap.isChecked = true
            "naver" -> rbNaver.isChecked = true
            else -> rbFollow.isChecked = true
        }
        rgNavMode.setOnCheckedChangeListener { _, checkedId ->
            prefs.navMode = when (checkedId) {
                R.id.rbKakao -> "kakao"
                R.id.rbTmap -> "tmap"
                R.id.rbNaver -> "naver"
                else -> "follow"
            }
        }

        swAutoStart.isChecked = prefs.autoStart
        swAutoStart.setOnCheckedChangeListener { _, checked ->
            prefs.autoStart = checked
            refreshAccessibilityUi()
        }
        btnAccessibility.setOnClickListener { openAccessibilitySettings() }

        btnStart.setOnClickListener {
            prefs.wantRunning = true
            startReceiverService()
            handler.postDelayed({ refreshUi() }, 300)
        }
        btnStop.setOnClickListener {
            prefs.wantRunning = false
            try {
                stopService(Intent(this, ReceiverService::class.java))
            } catch (_: Throwable) {
            }
            handler.postDelayed({ refreshUi() }, 300)
        }
        btnOpenPermissions.setOnClickListener { openPermissions() }
        btnBatteryOpt.setOnClickListener { requestBatteryExemption() }
        btnSaveRelay.setOnClickListener { saveRelayFieldsWithToast(reload = true) }
        btnNewTopic.setOnClickListener {
            editRelayTopic.setText(prefs.newTopic())
            saveRelayFieldsWithToast(reload = true)
            Toast.makeText(this, "새 주제를 만들었습니다. 송신 앱에도 같은 주제를 입력하세요.", Toast.LENGTH_LONG).show()
        }
        btnNewPin.setOnClickListener {
            editRelayPin.setText(prefs.newPin())
            saveRelayFieldsWithToast(reload = true)
            Toast.makeText(this, "새 PIN을 만들었습니다. 송신 앱에도 같은 PIN을 입력하세요.", Toast.LENGTH_LONG).show()
        }
        btnCopyTopic.setOnClickListener {
            saveRelayFields()
            copyText("주제", editRelayTopic.text.toString())
        }
        btnCopyPin.setOnClickListener {
            saveRelayFields()
            copyText("PIN", editRelayPin.text.toString())
        }

        updateTransportHint()
        refreshAccessibilityUi()
        renderHistory()
        refreshUi()
        requestRuntimePermissionsIfNeeded()
    }

    override fun onResume() {
        super.onResume()
        isVisible = true
        if (prefs.wantRunning && !ReceiverService.isRunning) {
            startReceiverService()
        }
        handler.removeCallbacks(ticker)
        handler.post(ticker)
    }

    override fun onPause() {
        isVisible = false
        handler.removeCallbacks(ticker)
        super.onPause()
    }

    private fun startReceiverService() {
        try {
            val i = Intent(this, ReceiverService::class.java).setAction(ReceiverService.ACTION_START)
            ContextCompat.startForegroundService(this, i)
        } catch (e: Throwable) {
            Toast.makeText(this, "수신 서비스를 시작하지 못했습니다: ${e.javaClass.simpleName}", Toast.LENGTH_LONG).show()
        }
    }

    private fun reloadService() {
        try {
            val i = Intent(this, ReceiverService::class.java).setAction(ReceiverService.ACTION_RELOAD)
            ContextCompat.startForegroundService(this, i)
        } catch (_: Throwable) {
        }
    }

    private fun granted(perm: String): Boolean =
        ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED

    private fun missingRuntimePermissions(): Array<String> {
        val list = ArrayList<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !granted(Manifest.permission.BLUETOOTH_CONNECT)) {
            list.add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !granted(Manifest.permission.POST_NOTIFICATIONS)) {
            list.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        return list.toTypedArray()
    }

    private fun requestRuntimePermissionsIfNeeded() {
        val missing = missingRuntimePermissions()
        if (missing.isNotEmpty()) {
            try {
                permLauncher.launch(missing)
            } catch (_: Throwable) {
            }
        }
    }

    private fun openPermissions() {
        requestRuntimePermissionsIfNeeded()
        if (!Settings.canDrawOverlays(this)) {
            try {
                startActivity(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${packageName}"))
                )
            } catch (_: Throwable) {
                try {
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun openAccessibilitySettings() {
        if (!NavAutoStartService.isEnabled(this)) {
            Toast.makeText(
                this,
                "설정 목록에서 '엠스틱 내비 수신'의 '내비 안내 시작 자동 누르기'를 켜 주세요.",
                Toast.LENGTH_LONG
            ).show()
        }
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        } catch (_: Throwable) {
            try {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            } catch (_: Throwable) {
                Toast.makeText(this, "접근성 설정을 열 수 없습니다.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun refreshAccessibilityUi() {
        if (!::btnAccessibility.isInitialized) return
        val enabled = NavAutoStartService.isEnabled(this)
        if (enabled) {
            btnAccessibility.text = "접근성 허용됨"
            btnAccessibility.setTextColor(ContextCompat.getColor(this, R.color.accent_green))
        } else {
            btnAccessibility.text = "접근성 권한 필요 — 눌러서 켜기"
            btnAccessibility.setTextColor(ContextCompat.getColor(this, R.color.accent_amber))
        }
        val autoOn = prefs.autoStart
        btnAccessibility.alpha = if (autoOn) 1f else 0.5f
    }

    private fun requestBatteryExemption() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            if (pm.isIgnoringBatteryOptimizations(packageName)) {
                Toast.makeText(this, "이미 배터리 최적화 예외 상태입니다.", Toast.LENGTH_SHORT).show()
                return
            }
            startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${packageName}"))
            )
        } catch (_: Throwable) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Throwable) {
            }
        }
    }

    private fun saveRelayFields(): Boolean {
        val topic = editRelayTopic.text.toString().trim()
        val pin = editRelayPin.text.toString().trim()
        if (topic.isNotEmpty() && !NtfyRelay.validateTopic(topic)) {
            Toast.makeText(this, "주제는 영문·숫자·-·_ 1~64자로 입력해 주세요.", Toast.LENGTH_LONG).show()
            return false
        }
        val baseText = editRelayBase.text.toString().trim()
        val base = baseText.ifEmpty { "https://ntfy.sh" }
        if (base != baseText) editRelayBase.setText(base)
        prefs.relayBase = base
        prefs.relayTopic = topic
        prefs.relayPin = pin
        return true
    }

    private fun saveRelayFieldsWithToast(reload: Boolean = true) {
        if (!saveRelayFields()) return
        if (reload && ReceiverService.isRunning) reloadService()
        Toast.makeText(this, "중계 설정을 저장했습니다.", Toast.LENGTH_SHORT).show()
        refreshUi()
    }

    private fun copyText(label: String, value: String) {
        if (value.isBlank()) {
            Toast.makeText(this, "${label} 값이 없습니다.", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText(label, value))
            Toast.makeText(this, "${label}을(를) 복사했습니다. 송신 앱에 붙여넣으세요.", Toast.LENGTH_SHORT).show()
        } catch (_: Throwable) {
        }
    }

    private fun updateTransportHint() {
        if (prefs.useRelay) {
            tvTransportHint.text = "현재: 인터넷 중계 (ntfy) — 폰과 인터넷이 연결되어 있어야 합니다. 목적지는 AES-256-GCM으로 암호화되어 전송됩니다."
        } else {
            tvTransportHint.text = "현재: 블루투스 (기본) — 폰과 페어링된 블루투스로 직접 받습니다. 인터넷이 없어도 됩니다."
        }
    }

    private fun refreshUi() {
        if (!::prefs.isInitialized) return
        val btOk = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || granted(Manifest.permission.BLUETOOTH_CONNECT)
        val notifOk = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || granted(Manifest.permission.POST_NOTIFICATIONS)
        val overlayOk = Settings.canDrawOverlays(this)
        val battOk = try {
            (getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)
        } catch (_: Throwable) {
            false
        }
        fun mark(b: Boolean) = if (b) "✓" else "✗"
        tvPermissions.text = "권한 · 블루투스 ${mark(btOk)} · 알림 ${mark(notifOk)}\n화면 위 표시 ${mark(overlayOk)} · 배터리 예외 ${mark(battOk)}"
        tvPermissions.setTextColor(
            ContextCompat.getColor(this, if (btOk || prefs.useRelay) R.color.text_primary else R.color.accent_amber)
        )

        val running = ReceiverService.isRunning
        btnStart.isEnabled = !running
        btnStop.isEnabled = running

        val relay = prefs.useRelay
        val btFallback = if (running) "준비 중" else "중지됨"
        val relayFallback = if (running) "준비 중" else "중지됨"
        tvStatusBt.text = "블루투스: ${prefs.statusBt.ifBlank { btFallback }}"
        tvStatusRelay.text = "인터넷 중계: ${prefs.statusRelay.ifBlank { relayFallback }}"
        tvStatusBt.setTextColor(ContextCompat.getColor(this, if (running && !relay) R.color.accent_green else R.color.text_secondary))
        tvStatusRelay.setTextColor(ContextCompat.getColor(this, if (running && relay) R.color.accent_green else R.color.text_secondary))

        val lastAt = prefs.lastReceivedAt
        if (lastAt > 0) {
            tvLast.text = "마지막 수신: ${timeFmt.format(Date(lastAt))}\n${prefs.lastReceived}"
        } else {
            tvLast.text = "마지막 수신: 아직 없음"
        }
        refreshAccessibilityUi()
        renderHistory()
    }

    private fun renderHistory() {
        val items = prefs.history()
        if (items.isEmpty()) {
            tvHistory.text = "아직 수신 기록이 없습니다."
            return
        }
        tvHistory.text = items.joinToString("\n") { h ->
            val mark = if (h.ok) "✅" else "❌"
            "${mark} [${timeFmt.format(Date(h.time))}] ${h.transport} · ${h.title}\n   ${h.detail}"
        }
    }
}
