package com.baemin.navsender

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private lateinit var swTransport: CompoundButton
    private lateinit var tvModeInfo: TextView
    private lateinit var spinnerBt: Spinner
    private lateinit var btnRefreshBt: Button
    private lateinit var tvBtInfo: TextView
    private lateinit var editRelayBase: EditText
    private lateinit var editRelayTopic: EditText
    private lateinit var editRelayPin: EditText
    private lateinit var btnSaveRelay: Button
    private lateinit var editDestination: EditText
    private lateinit var btnPasteSend: Button
    private lateinit var btnTextSend: Button
    private lateinit var btnTestSend: Button
    private lateinit var tvStatus: TextView
    private lateinit var tvHistory: TextView

    private val btDevices = ArrayList<BluetoothDevice>()
    private val btLabels = ArrayList<String>()
    private var btAdapter: ArrayAdapter<String>? = null
    private var suppressSpinnerSave = false
    private var pendingAutoSend: DestParser.Parsed? = null

    private val timeFmt = SimpleDateFormat("MM-dd HH:mm:ss", Locale.KOREA)

    private val btPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            refreshBonded(selectSaved = true)
            val pending = pendingAutoSend
            if (pending != null) {
                pendingAutoSend = null
                sendParsed(pending, "자동 수신")
            }
        } else {
            tvBtInfo.text = "블루투스 권한이 거부되었습니다. 설정에서 권한을 허용하거나 인터넷 중계를 켜세요."
        }
        updateModeInfo()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)

        swTransport = findViewById(R.id.swTransport)
        tvModeInfo = findViewById(R.id.tvModeInfo)
        spinnerBt = findViewById(R.id.spinnerBt)
        btnRefreshBt = findViewById(R.id.btnRefreshBt)
        tvBtInfo = findViewById(R.id.tvBtInfo)
        editRelayBase = findViewById(R.id.editRelayBase)
        editRelayTopic = findViewById(R.id.editRelayTopic)
        editRelayPin = findViewById(R.id.editRelayPin)
        btnSaveRelay = findViewById(R.id.btnSaveRelay)
        editDestination = findViewById(R.id.editDestination)
        btnPasteSend = findViewById(R.id.btnPasteSend)
        btnTextSend = findViewById(R.id.btnTextSend)
        btnTestSend = findViewById(R.id.btnTestSend)
        tvStatus = findViewById(R.id.tvStatus)
        tvHistory = findViewById(R.id.tvHistory)

        editRelayBase.setText(prefs.relayBase)
        editRelayTopic.setText(prefs.relayTopic)
        editRelayPin.setText(prefs.relayPin)

        btAdapter = ArrayAdapter(this, R.layout.item_spinner, btLabels).also {
            it.setDropDownViewResource(R.layout.item_spinner)
        }
        spinnerBt.adapter = btAdapter
        spinnerBt.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            @SuppressLint("MissingPermission")
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressSpinnerSave) return
                if (position in btDevices.indices) {
                    val d = btDevices[position]
                    prefs.btMac = d.address
                    prefs.btName = safeDeviceName(d)
                    updateModeInfo()
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        swTransport.isChecked = prefs.useRelay
        swTransport.setOnCheckedChangeListener { _, checked ->
            prefs.useRelay = checked
            saveRelayFields()
            updateModeInfo()
        }

        btnRefreshBt.setOnClickListener {
            if (ensureBtPermission()) refreshBonded(selectSaved = true)
        }
        btnSaveRelay.setOnClickListener {
            saveRelayFields()
            Toast.makeText(this, "중계 설정을 저장했습니다.", Toast.LENGTH_SHORT).show()
            updateModeInfo()
        }
        btnPasteSend.setOnClickListener { pasteAndSend() }
        btnTextSend.setOnClickListener { sendFromInput() }
        btnTestSend.setOnClickListener { sendPayload(NavPayload.test(), "테스트") }

        refreshBonded(selectSaved = true)
        updateModeInfo()
        renderHistory()
        handleIncomingIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        if (::prefs.isInitialized) {
            renderHistory()
            updateModeInfo()
        }
    }

    private fun saveRelayFields() {
        if (!::editRelayBase.isInitialized) return
        prefs.relayBase = editRelayBase.text.toString().trim().ifEmpty { "https://ntfy.sh" }
        prefs.relayTopic = editRelayTopic.text.toString().trim()
        prefs.relayPin = editRelayPin.text.toString().trim()
    }

    private fun updateModeInfo() {
        if (prefs.useRelay) {
            val topicText = prefs.relayTopic.ifBlank { "미설정" }
            val pinText = if (prefs.relayPin.isBlank()) "미설정" else "설정됨"
            tvModeInfo.text = "현재 전송 방식: 인터넷 중계 (ntfy)\n주제: ${topicText} · PIN: ${pinText}\n수신 앱과 주제·PIN이 같아야 합니다. (내용은 AES-256-GCM으로 암호화되어 전송됩니다)"
        } else {
            val target = prefs.btName.ifBlank { "미선택" }
            tvModeInfo.text = "현재 전송 방식: 블루투스 (기본)\n대상 기기: ${target}\n폰과 엠스틱 4가 블루투스로 페어링되어 있어야 합니다."
        }
        tvBtInfo.text = when {
            !hasBtPermission() -> "블루투스 권한이 필요합니다. 권한을 허용하면 페어링된 기기가 표시됩니다."
            btDevices.isEmpty() -> "페어링된 블루투스 기기가 없습니다. 먼저 시스템 설정에서 엠스틱 4와 페어링하세요."
            else -> "페어링된 기기 ${btDevices.size}개 · 선택: ${prefs.btName.ifBlank { "미선택" }}"
        }
    }

    private fun hasBtPermission(): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    }

    private fun ensureBtPermission(): Boolean {
        if (hasBtPermission()) return true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                btPermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
            } catch (_: Throwable) {
            }
        }
        return false
    }

    @SuppressLint("MissingPermission")
    private fun safeDeviceName(d: BluetoothDevice): String {
        return try {
            d.name?.takeIf { it.isNotBlank() } ?: d.address
        } catch (_: Throwable) {
            d.address
        }
    }

    private fun refreshBonded(selectSaved: Boolean) {
        if (!hasBtPermission()) {
            btDevices.clear()
            btLabels.clear()
            btAdapter?.notifyDataSetChanged()
            updateModeInfo()
            return
        }
        val bonded = BluetoothSpp.bondedDevices(this)
        btDevices.clear()
        btLabels.clear()
        for (d in bonded) {
            btDevices.add(d)
            btLabels.add("${safeDeviceName(d)}  (${d.address})")
        }
        if (btLabels.isEmpty()) btLabels.add("페어링된 기기 없음")
        suppressSpinnerSave = true
        btAdapter?.notifyDataSetChanged()
        val savedMac = prefs.btMac
        val idx = btDevices.indexOfFirst { it.address == savedMac }
        if (selectSaved && idx >= 0) {
            spinnerBt.setSelection(idx, false)
        }
        suppressSpinnerSave = false
        updateModeInfo()
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val action = intent.action ?: return
        if (action != Intent.ACTION_VIEW && action != Intent.ACTION_SEND) return
        val parsed = DestParser.fromIntent(intent)
        if (parsed == null) {
            tvStatus.text = "받은 링크/주소에서 목적지를 읽지 못했습니다. 주소를 직접 입력해 보내 주세요."
            tvStatus.setTextColor(ContextCompat.getColor(this, R.color.accent_amber))
            return
        }
        val label = parsed.name.ifBlank { parsed.addr }
        editDestination.setText(label)
        if (!prefs.useRelay && !hasBtPermission()) {
            pendingAutoSend = parsed
            tvStatus.text = "블루투스 권한을 허용하면 '${label}' 목적지를 자동으로 보냅니다."
            tvStatus.setTextColor(ContextCompat.getColor(this, R.color.accent_amber))
            ensureBtPermission()
            return
        }
        sendParsed(parsed, "길찾기 수신")
    }

    private fun pasteAndSend() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val text = try {
            cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString() ?: ""
        } catch (_: Throwable) {
            ""
        }
        if (text.isBlank()) {
            Toast.makeText(this, "클립보드가 비어 있습니다.", Toast.LENGTH_SHORT).show()
            return
        }
        editDestination.setText(text.trim())
        val parsed = DestParser.fromText(text)
        if (parsed.name.isBlank() && parsed.addr.isBlank()) {
            Toast.makeText(this, "클립보드에서 주소를 읽지 못했습니다.", Toast.LENGTH_SHORT).show()
            return
        }
        sendParsed(parsed, "클립보드")
    }

    private fun sendFromInput() {
        val text = editDestination.text.toString().trim()
        if (text.isEmpty()) {
            Toast.makeText(this, "보낼 주소나 링크를 입력해 주세요.", Toast.LENGTH_SHORT).show()
            return
        }
        sendParsed(DestParser.fromText(text), "직접 입력")
    }

    private fun sendParsed(parsed: DestParser.Parsed, origin: String) {
        val payload = NavPayload(
            id = NavPayload.newId(),
            ts = System.currentTimeMillis(),
            kind = "dest",
            name = parsed.name,
            addr = parsed.addr,
            lat = parsed.lat,
            lng = parsed.lng,
            hint = parsed.hint
        )
        sendPayload(payload, origin)
    }

    private fun sendPayload(payload: NavPayload, origin: String) {
        saveRelayFields()
        val relay = prefs.useRelay
        val transportLabel = if (relay) "인터넷 중계" else "블루투스"
        tvStatus.text = "전송 중... (${transportLabel})"
        tvStatus.setTextColor(ContextCompat.getColor(this, R.color.accent_amber))
        val appContext = applicationContext
        Thread {
            val result = try {
                if (relay) {
                    val topic = prefs.relayTopic
                    val pin = prefs.relayPin
                    if (topic.isEmpty() || pin.isEmpty()) {
                        "인터넷 중계 설정 필요: 주제와 공유 PIN을 입력하고 저장해 주세요."
                    } else if (!NtfyRelay.validateTopic(topic)) {
                        "주제 형식이 올바르지 않습니다. (영문·숫자·-·_ 1~64자)"
                    } else {
                        val plain = payload.toJson()
                        val enc = Crypto.encrypt(plain, topic, pin)
                        NtfyRelay.publish(prefs.relayBase, topic, enc)
                    }
                } else {
                    val mac = prefs.btMac
                    if (mac.isEmpty()) {
                        "블루투스 대상 기기가 선택되지 않았습니다. 페어링된 엠스틱 4를 선택해 주세요."
                    } else {
                        BluetoothSpp.send(appContext, mac, payload.toJson())
                    }
                }
            } catch (e: Throwable) {
                "전송 오류: ${e.javaClass.simpleName}"
            }
            val ok = result.startsWith("전송 성공")
            val now = System.currentTimeMillis()
            val title = when {
                payload.kind == "test" -> "테스트 전송"
                payload.name.isNotBlank() -> payload.name
                payload.addr.isNotBlank() -> payload.addr
                else -> "목적지"
            }
            val coordText = if (payload.lat != null && payload.lng != null) " · 좌표 ${payload.lat}, ${payload.lng}" else ""
            prefs.addHistory(HistoryItem(now, transportLabel, title, "${result}${coordText}", ok))
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                val mark = if (ok) "✅" else "❌"
                tvStatus.text = "${mark} ${transportLabel} (${origin}): ${result}"
                tvStatus.setTextColor(ContextCompat.getColor(this, if (ok) R.color.accent_green else R.color.accent_red))
                renderHistory()
            }
        }.start()
    }

    private fun renderHistory() {
        val items = prefs.history()
        if (items.isEmpty()) {
            tvHistory.text = "아직 전송 기록이 없습니다."
            return
        }
        tvHistory.text = items.joinToString("\n") { h ->
            val mark = if (h.ok) "✅" else "❌"
            "${mark} [${timeFmt.format(Date(h.time))}] ${h.transport} · ${h.title}\n   ${h.detail}"
        }
    }
}
