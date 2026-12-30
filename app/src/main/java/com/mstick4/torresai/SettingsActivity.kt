package com.mstick4.torresai

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.mstick4.torresai.cloud.GeminiBrainClient
import com.mstick4.torresai.cloud.GroqSttClient
import com.mstick4.torresai.data.AppPrefs
import com.mstick4.torresai.databinding.ActivitySettingsBinding
import com.mstick4.torresai.local.LocalCommandRouter
import com.mstick4.torresai.nav.NavLauncher
import com.mstick4.torresai.service.TorresAccessibilityService
import com.mstick4.torresai.service.VoiceAssistantService
import com.mstick4.torresai.wake.VoskWakeWordDetector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private lateinit var prefs: AppPrefs

    private val micPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { refreshPermissions() }

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { refreshPermissions() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        prefs = AppPrefs.get(this)

        loadPrefsIntoUi()
        setupSliders()
        setupPermissionButtons()
        setupTestButtons()

        binding.btnSave.setOnClickListener { saveAll() }
    }

    override fun onResume() {
        super.onResume()
        refreshPermissions()
    }

    private fun loadPrefsIntoUi() {
        binding.etGroqKey.setText(prefs.groqApiKey)
        binding.etGeminiKey.setText(prefs.geminiApiKey)
        binding.etGeminiModel.setText(prefs.geminiModel)
        binding.etWakeWord.setText(prefs.wakeWord)
        binding.etAliases.setText(prefs.wakeAliasesRaw)
        when (prefs.wakeEngine) {
            AppPrefs.ENGINE_SPEECH -> binding.rgEngine.check(R.id.rbSpeech)
            AppPrefs.ENGINE_BUTTON -> binding.rgEngine.check(R.id.rbButton)
            else -> binding.rgEngine.check(R.id.rbVosk)
        }
        when (prefs.defaultNavApp) {
            AppPrefs.NAV_KAKAO -> binding.rgNavApp.check(R.id.rbNavKakao)
            AppPrefs.NAV_NAVER -> binding.rgNavApp.check(R.id.rbNavNaver)
            else -> binding.rgNavApp.check(R.id.rbNavTmap)
        }
        binding.sbSensitivity.max = 100
        binding.sbSensitivity.progress = prefs.sensitivity
        binding.sbCooldown.max = 60
        binding.sbCooldown.progress = (prefs.cooldownMs / 100).coerceIn(3, 60)
        binding.sbSilence.max = 40
        binding.sbSilence.progress = (prefs.silenceTimeoutMs / 100).coerceIn(4, 40)
        binding.sbTtsSpeed.max = 110
        binding.sbTtsSpeed.progress = (prefs.ttsSpeed * 100).toInt().coerceIn(50, 160) - 50
        binding.swPaused.isChecked = prefs.paused
        binding.swAutoStart.isChecked = prefs.autoStart
        binding.swLocalTts.isChecked = prefs.localTts
        updateSliderLabels()
    }

    private fun setupSliders() {
        val listener = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                updateSliderLabels()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        }
        binding.sbSensitivity.setOnSeekBarChangeListener(listener)
        binding.sbCooldown.setOnSeekBarChangeListener(listener)
        binding.sbSilence.setOnSeekBarChangeListener(listener)
        binding.sbTtsSpeed.setOnSeekBarChangeListener(listener)
    }

    private fun updateSliderLabels() {
        binding.tvSensitivityLabel.text =
            "마이크 감도: ${binding.sbSensitivity.progress} (높을수록 작은 소리도 말로 인식)"
        binding.tvCooldownLabel.text =
            "재호출 쿨다운: ${"%.1f".format(binding.sbCooldown.progress / 10.0)}초"
        binding.tvSilenceLabel.text =
            "말 끝 침묵 대기: ${"%.1f".format(binding.sbSilence.progress / 10.0)}초"
        val speed = (binding.sbTtsSpeed.progress + 50) / 100f
        binding.tvTtsSpeedLabel.text = "TTS 말하기 속도: ${"%.2f".format(speed)}배"
    }

    private fun setupPermissionButtons() {
        binding.btnMic.setOnClickListener {
            if (isMicGranted()) {
                Toast.makeText(this, "마이크 권한이 이미 허용되어 있습니다.", Toast.LENGTH_SHORT).show()
            } else {
                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
        binding.btnOverlay.setOnClickListener {
            startActivitySafely(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
        }
        binding.btnAccess.setOnClickListener {
            startActivitySafely(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        binding.btnBattery.setOnClickListener {
            val direct = Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:$packageName")
            )
            if (!startActivitySafely(direct)) {
                startActivitySafely(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }
        binding.btnNotif.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                openAppNotificationSettings()
            }
        }
    }

    private fun setupTestButtons() {
        binding.btnTestConnection.setOnClickListener {
            val groqKey = binding.etGroqKey.text.toString().trim()
            val geminiKey = binding.etGeminiKey.text.toString().trim()
            val model = binding.etGeminiModel.text.toString().trim().ifBlank { AppPrefs.DEFAULT_MODEL }
            binding.tvTestResult.text = "연결 테스트 중..."
            binding.btnTestConnection.isEnabled = false
            lifecycleScope.launch {
                val result = withContext(Dispatchers.IO) {
                    val sb = StringBuilder()
                    if (groqKey.isBlank()) {
                        sb.append("Groq: 키 없음 (건너뜀)")
                    } else {
                        sb.append(
                            try {
                                "Groq: " + GroqSttClient(groqKey).testConnection()
                            } catch (t: Throwable) {
                                "Groq 실패: " + (t.message ?: "오류")
                            }
                        )
                    }
                    sb.append("\n")
                    if (geminiKey.isBlank()) {
                        sb.append("Gemini: 키 없음 (건너뜀)")
                    } else {
                        sb.append(
                            try {
                                "Gemini($model): " + GeminiBrainClient(geminiKey, model).testConnection()
                            } catch (t: Throwable) {
                                "Gemini 실패: " + (t.message ?: "오류")
                            }
                        )
                    }
                    sb.toString()
                }
                binding.tvTestResult.text = result
                binding.btnTestConnection.isEnabled = true
            }
        }

        binding.btnTestLocal.setOnClickListener {
            val sample = binding.etLocalTest.text.toString().trim().ifBlank { "볼륨 올려" }
            val result = LocalCommandRouter.route(sample)
            binding.tvTestResult.text = if (result == null) {
                "'$sample' → 로컬 매칭 없음 → Gemini AI로 전송됩니다."
            } else {
                "'$sample' → 로컬 즉시 실행\naction=${result.action}\ntarget=${result.target}\nreply=${result.reply}"
            }
        }

        binding.btnTestNav.setOnClickListener {
            val navApp = selectedNavApp()
            val result = NavLauncher.launchByQuery(this, "청주시청", navApp)
            binding.tvTestResult.text = "내비 테스트(${NavLauncher.labelOf(navApp)}): ${result.message}"
        }
    }

    private fun selectedNavApp(): String = when (binding.rgNavApp.checkedRadioButtonId) {
        R.id.rbNavKakao -> AppPrefs.NAV_KAKAO
        R.id.rbNavNaver -> AppPrefs.NAV_NAVER
        else -> AppPrefs.NAV_TMAP
    }

    private fun saveAll() {
        prefs.groqApiKey = binding.etGroqKey.text.toString()
        prefs.geminiApiKey = binding.etGeminiKey.text.toString()
        prefs.geminiModel = binding.etGeminiModel.text.toString()
        prefs.wakeWord = binding.etWakeWord.text.toString()
        prefs.wakeAliasesRaw = binding.etAliases.text.toString()
        prefs.wakeEngine = when (binding.rgEngine.checkedRadioButtonId) {
            R.id.rbSpeech -> AppPrefs.ENGINE_SPEECH
            R.id.rbButton -> AppPrefs.ENGINE_BUTTON
            else -> AppPrefs.ENGINE_VOSK
        }
        prefs.defaultNavApp = selectedNavApp()
        prefs.sensitivity = binding.sbSensitivity.progress
        prefs.cooldownMs = (binding.sbCooldown.progress * 100).coerceIn(300, 6000)
        prefs.silenceTimeoutMs = (binding.sbSilence.progress * 100).coerceIn(400, 4000)
        prefs.ttsSpeed = (binding.sbTtsSpeed.progress + 50) / 100f
        prefs.paused = binding.swPaused.isChecked
        prefs.autoStart = binding.swAutoStart.isChecked
        prefs.localTts = binding.swLocalTts.isChecked

        if (VoiceAssistantService.running.value) {
            try {
                ContextCompat.startForegroundService(
                    this,
                    Intent(this, VoiceAssistantService::class.java).setAction(VoiceAssistantService.ACTION_RELOAD)
                )
            } catch (t: Throwable) {
                // 서비스가 꺼져 있으면 다음 시작 때 적용됩니다.
            }
        }
        val storageNote = if (prefs.usingFallbackStorage) " (이 기기는 암호화 저장소 대신 일반 저장소 사용)" else ""
        Toast.makeText(this, "설정을 저장했습니다.$storageNote", Toast.LENGTH_LONG).show()
    }

    private fun refreshPermissions() {
        val mic = isMicGranted()
        binding.tvMicStatus.text = "마이크: ${if (mic) "허용됨 ✓" else "필요 — 허용해 주세요"}"
        binding.btnMic.text = if (mic) "허용됨" else "허용"

        val overlay = Settings.canDrawOverlays(this)
        binding.tvOverlayStatus.text =
            "다른 앱 위에 표시(떠 있는 마이크 버튼): ${if (overlay) "허용됨 ✓" else "필요"}"

        val access = TorresAccessibilityService.isEnabled(this)
        binding.tvAccessStatus.text =
            "접근성 서비스(화면 제어): ${if (access) "켜짐 ✓" else "꺼짐 — 켜 주세요"}"

        val batteryOk = isIgnoringBatteryOptimizations()
        binding.tvBatteryStatus.text =
            "배터리 최적화 제외(백그라운드 유지): ${if (batteryOk) "제외됨 ✓" else "필요"}"
        binding.btnBattery.text = if (batteryOk) "제외됨" else "요청"

        val notifOk = NotificationManagerCompat.from(this).areNotificationsEnabled()
        binding.tvNotifStatus.text = "알림(상시 대기 표시): ${if (notifOk) "허용됨 ✓" else "꺼짐"}"
        binding.btnNotif.text = if (notifOk) "설정" else "허용"

        val voskDir = VoskWakeWordDetector.findModelDir(this)
        binding.tvTestResult.text =
            "Vosk 모델: ${if (voskDir != null) "발견 (${voskDir.name}) ✓" else "없음 — SpeechRecognizer 모드로 자동 대체됨"}"
    }

    private fun isMicGranted(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private fun isIgnoringBatteryOptimizations(): Boolean {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(packageName)
    }

    private fun openAppNotificationSettings() {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        }
        startActivitySafely(intent)
    }

    private fun startActivitySafely(intent: Intent): Boolean {
        return try {
            startActivity(intent)
            true
        } catch (t: Throwable) {
            Toast.makeText(this, "설정 화면을 열 수 없습니다.", Toast.LENGTH_SHORT).show()
            false
        }
    }
}
