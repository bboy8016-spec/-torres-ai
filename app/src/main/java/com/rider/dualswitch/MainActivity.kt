package com.rider.dualswitch

import android.Manifest
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.app.NotificationManagerCompat

/**
 * 설정 화면(MainActivity)
 * - 큰 오버레이 켜기/끄기 마스터 스위치
 * - 권한 상태 카드 3개 (다른 앱 위에 표시 / 알림 접근 권한 / 배터리 최적화 제외)
 * - 짝 1·2 앱 선택기 (설치된 앱 목록, 실제 아이콘 표시)
 * - 버튼 크기·평소 투명도 슬라이더
 * - 반짝임 유지 시간(10초/30초/탭할 때까지), 진동 ON/OFF
 * - 반짝임 테스트 버튼 (1번/2번)
 */
class MainActivity : AppCompatActivity() {

    companion object {
        private val COLOR_BG = 0xFF0E1117.toInt()
        private val COLOR_CARD = 0xFF171C26.toInt()
        private val COLOR_CARD_STROKE = 0xFF263042.toInt()
        private val COLOR_SLOT_BG = 0xFF10151E.toInt()
        private val COLOR_TEXT = 0xFFF2F5FA.toInt()
        private val COLOR_SUBTEXT = 0xFF9AA6B8.toInt()
        private val COLOR_MINT = 0xFF00F5D4.toInt()
        private val COLOR_CYAN = 0xFF00B0FF.toInt()
        private val COLOR_ORANGE = 0xFFFFB020.toInt()
        private val COLOR_DARK_TEXT = 0xFF07110F.toInt()
        private val COLOR_CHIP_OFF = 0xFF222936.toInt()

        private val DURATIONS = intArrayOf(Prefs.FLASH_10S, Prefs.FLASH_30S, Prefs.FLASH_UNTIL_TAP)
        private val DURATION_LABELS = arrayOf("10초", "30초", "탭할 때까지")

        private val ORIENTATIONS = arrayOf(Prefs.ORIENTATION_VERTICAL, Prefs.ORIENTATION_HORIZONTAL)
        private val ORIENTATION_LABELS = arrayOf("세로 ↕", "가로 ↔")
    }

    private val prefs by lazy { Prefs.get(this) }

    private lateinit var masterButton: TextView
    private val permStatus = arrayOfNulls<TextView>(3)
    private val slotIcons = arrayOfNulls<ImageView>(4)
    private val slotLabels = arrayOfNulls<TextView>(4)
    private val slotPkgs = arrayOfNulls<TextView>(4)
    private lateinit var sizeSeek: SeekBar
    private lateinit var sizeLabel: TextView
    private lateinit var alphaSeek: SeekBar
    private lateinit var alphaLabel: TextView
    private val durationChips = arrayOfNulls<TextView>(3)
    private val orientationChips = arrayOfNulls<TextView>(2)
    private lateinit var vibrateSwitch: SwitchCompat
    private var refreshingUi = false

    private val notifPermLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val scroll = ScrollView(this).apply {
            setBackgroundColor(COLOR_BG)
            isFillViewport = true
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(18), dp(16), dp(36))
        }
        scroll.addView(content)
        setContentView(scroll)

        // v1.0.1: v1.0.0 이 소비자용 앱(배달의민족/쿠팡이츠)을 자동 저장했던 경우 먼저 다시 탐색 (refreshUi 보다 먼저!)
        AppDiscovery.migrateV101(this, prefs)
        buildUi(content)
        refreshUi()
        showMigrationNoteIfAny()
    }

    override fun onResume() {
        super.onResume()
        // 오버레이가 켜진 상태로 저장돼 있는데 서비스가 죽어 있으면 자동 복구
        if (prefs.getBoolean(Prefs.KEY_OVERLAY_ON, false) &&
            Settings.canDrawOverlays(this) &&
            !OverlayService.isRunning()
        ) {
            try {
                OverlayService.start(this)
            } catch (t: Throwable) {
            }
        }
        refreshUi()
        masterButton.postDelayed({ refreshUi() }, 450)
    }

    // ---------------------------------------------------------------- UI build

    private fun buildUi(content: LinearLayout) {
        // 헤더
        content.addView(textView("🛵 라이더 듀얼 스위치", 24f, COLOR_TEXT, true))
        content.addView(
            textView(
                "배민커넥트 ↔ 카카오맵 · 쿠팡이츠 ↔ 카카오내비\n버튼 두 개로 최근 앱 화면 없이 0.1초 전환",
                13f, COLOR_SUBTEXT
            ).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(6) }
            }
        )

        // 마스터 스위치
        masterButton = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 20f
            setTypeface(typeface, Typeface.BOLD)
            includeFontPadding = false
            setPadding(dp(16), dp(22), dp(16), dp(22))
            isClickable = true
            setOnClickListener { toggleMaster() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(18) }
        }
        content.addView(masterButton)
        content.addView(
            textView(
                "탭 = 다음 앱 실행 · 드래그 = 위치 이동 · 길게 누르기 = 설정\n" +
                    "버튼에는 지금 누르면 열릴 '다음 앱'의 실제 아이콘이 표시됩니다.",
                12f, COLOR_SUBTEXT
            ).apply {
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            }
        )

        // 권한 상태
        content.addView(sectionTitle("권한 상태 (탭하면 설정으로 이동)"))
        content.addView(
            buildPermCard(
                0,
                "다른 앱 위에 표시",
                "플로팅 버튼 2개를 화면에 띄우는 권한"
            )
        )
        content.addView(
            buildPermCard(
                1,
                "알림 접근 권한",
                "배달 앱 새 알림 감지 → 자동 리셋 + 반짝임"
            )
        )
        content.addView(
            buildPermCard(
                2,
                "배터리 최적화 제외",
                "운전 중 오버레이가 꺼지지 않게 유지"
            )
        )

        // 짝 1 / 짝 2
        content.addView(sectionTitle("짝 1 · 버튼 1 (기본: 배민커넥트 ↔ 카카오맵)"))
        content.addView(buildPairCard(0))

        content.addView(sectionTitle("짝 2 · 버튼 2 (기본: 쿠팡이츠 ↔ 카카오내비)"))
        content.addView(buildPairCard(1))

        // 버튼 모양
        content.addView(sectionTitle("버튼 모양"))
        content.addView(buildShapeCard())

        // 알림 반짝임
        content.addView(sectionTitle("알림 반짝임"))
        content.addView(buildFlashCard())

        // 안내
        content.addView(sectionTitle("안전·개인정보"))
        content.addView(buildInfoCard())
    }

    private fun buildPermCard(index: Int, title: String, desc: String): LinearLayout {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(COLOR_CARD, 16, COLOR_CARD_STROKE)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            isClickable = true
            setOnClickListener { openPermission(index) }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        left.addView(textView(title, 15f, COLOR_TEXT, true))
        left.addView(
            textView(desc, 12f, COLOR_SUBTEXT),
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(2) }
        )
        val st = textView("확인 중", 13f, COLOR_ORANGE, true).apply { gravity = Gravity.END }
        c.addView(left, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        c.addView(
            st,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = dp(10) }
        )
        permStatus[index] = st
        return c
    }

    private fun buildPairCard(pair: Int): LinearLayout {
        val card = card()
        val accent = if (pair == 0) COLOR_MINT else COLOR_CYAN

        val legend = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        legend.addView(
            textView("A · 배달 앱 (알림 감지)", 11f, COLOR_SUBTEXT),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        legend.addView(textView("B · 지도·내비", 11f, COLOR_SUBTEXT))
        card.addView(legend)

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(
            buildSlotCard(pair * 2),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        val arrow = textView("⇄", 24f, accent, true).apply { gravity = Gravity.CENTER }
        row.addView(arrow, LinearLayout.LayoutParams(dp(38), LinearLayout.LayoutParams.WRAP_CONTENT))
        row.addView(
            buildSlotCard(pair * 2 + 1),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        card.addView(
            row,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        )

        card.addView(
            textView(
                "A 앱에서 새 알림이 오면 다음 실행 앱이 자동으로 A로 리셋되고 버튼이 반짝입니다. " +
                    "탭을 눌러 앱을 바꿀 수 있어요.",
                11f, COLOR_SUBTEXT
            ),
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        )
        return card
    }

    private fun buildSlotCard(slot: Int): LinearLayout {
        val accent = if (slot < 2) COLOR_MINT else COLOR_CYAN
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = rounded(COLOR_SLOT_BG, 14, accent)
            setPadding(dp(8), dp(12), dp(8), dp(12))
            isClickable = true
            setOnClickListener { showAppPicker(slot) }
        }
        val icon = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        }
        val label = textView("", 13f, COLOR_TEXT, true).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val pkg = textView("", 10f, COLOR_SUBTEXT).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.MIDDLE
        }
        c.addView(icon)
        c.addView(
            label,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        )
        c.addView(
            pkg,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(2) }
        )
        slotIcons[slot] = icon
        slotLabels[slot] = label
        slotPkgs[slot] = pkg
        return c
    }

    private fun buildShapeCard(): LinearLayout {
        val card = card()

        // 배열 방향: 세로(위·아래) / 가로(좌·우)
        card.addView(textView("배열 방향", 15f, COLOR_TEXT, true))
        val orientRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (i in 0..1) {
            val chip = textView(ORIENTATION_LABELS[i], 13f, COLOR_SUBTEXT, true).apply {
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(11), dp(4), dp(11))
                isClickable = true
                setOnClickListener { setOrientation(ORIENTATIONS[i]) }
            }
            val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            if (i > 0) lp.leftMargin = dp(6)
            orientRow.addView(chip, lp)
            orientationChips[i] = chip
        }
        card.addView(
            orientRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        )
        card.addView(
            textView(
                "세로 = 버튼 2개가 위·아래로, 가로 = 좌·우로 붙습니다. 누르면 오버레이에 바로 적용됩니다.",
                11f, COLOR_SUBTEXT
            ),
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        )

        val sizeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        card.addView(
            sizeRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(16) }
        )
        sizeRow.addView(
            textView("버튼 크기", 15f, COLOR_TEXT, true),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        sizeLabel = textView("72 dp", 14f, COLOR_MINT, true)
        sizeRow.addView(sizeLabel)

        sizeSeek = SeekBar(this).apply {
            max = Prefs.MAX_SIZE_DP - Prefs.MIN_SIZE_DP
            progressTintList = ColorStateList.valueOf(COLOR_MINT)
            thumbTintList = ColorStateList.valueOf(COLOR_MINT)
            progressBackgroundTintList = ColorStateList.valueOf(0xFF2A3344.toInt())
        }
        card.addView(
            sizeSeek,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
        sizeSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val v = Prefs.MIN_SIZE_DP + progress
                sizeLabel.text = "$v dp"
                if (fromUser) {
                    prefs.edit().putInt(Prefs.KEY_SIZE_DP, v).apply()
                    OverlayService.refreshIfRunning(this@MainActivity)
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}

            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        val alphaRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        alphaRow.addView(
            textView("평소 투명도", 15f, COLOR_TEXT, true),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        alphaLabel = textView("80%", 14f, COLOR_CYAN, true)
        alphaRow.addView(alphaLabel)
        card.addView(
            alphaRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        )

        alphaSeek = SeekBar(this).apply {
            max = 100 - Prefs.MIN_ALPHA
            progressTintList = ColorStateList.valueOf(COLOR_CYAN)
            thumbTintList = ColorStateList.valueOf(COLOR_CYAN)
            progressBackgroundTintList = ColorStateList.valueOf(0xFF2A3344.toInt())
        }
        card.addView(
            alphaSeek,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
        alphaSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val v = Prefs.MIN_ALPHA + progress
                alphaLabel.text = "$v%"
                if (fromUser) {
                    prefs.edit().putInt(Prefs.KEY_ALPHA, v).apply()
                    OverlayService.refreshIfRunning(this@MainActivity)
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}

            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        card.addView(
            textView(
                "평소엔 설정한 투명도로 흐리게 떠 있고, 배달 알림이 오면 순간적으로 불투명도 100%로 반짝입니다.",
                11f, COLOR_SUBTEXT
            ),
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        )
        return card
    }

    private fun buildFlashCard(): LinearLayout {
        val card = card()

        card.addView(textView("반짝임 유지 시간", 15f, COLOR_TEXT, true))

        val chipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (i in 0..2) {
            val chip = textView(DURATION_LABELS[i], 13f, COLOR_SUBTEXT, true).apply {
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(11), dp(4), dp(11))
                isClickable = true
                setOnClickListener { setFlashDuration(DURATIONS[i]) }
            }
            val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            if (i > 0) lp.leftMargin = dp(6)
            chipRow.addView(chip, lp)
            durationChips[i] = chip
        }
        card.addView(
            chipRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        )

        val vibRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        vibRow.addView(
            textView("진동 (알림 시 짧게)", 15f, COLOR_TEXT, true),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        vibrateSwitch = SwitchCompat(this).apply {
            setOnCheckedChangeListener { _, isChecked ->
                if (!refreshingUi) {
                    prefs.edit().putBoolean(Prefs.KEY_VIBRATE, isChecked).apply()
                }
            }
        }
        vibRow.addView(vibrateSwitch)
        card.addView(
            vibRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(14) }
        )

        card.addView(
            textView("반짝임 테스트 (실제 알림 없이 바로 확인)", 15f, COLOR_TEXT, true),
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(16) }
        )

        val testRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val test1 = testButton("1번 반짝임 테스트", COLOR_MINT) { testFlash(0) }
        val test2 = testButton("2번 반짝임 테스트", COLOR_CYAN) { testFlash(1) }
        testRow.addView(
            test1,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = dp(5)
            }
        )
        testRow.addView(
            test2,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = dp(5)
            }
        )
        card.addView(
            testRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        )

        card.addView(
            textView(
                "1번: 형광 민트 ↔ 네온 옐로우 · 2번: 시안/블루 ↔ 오렌지\n" +
                    "약 0.28초 간격으로 깜빡이며 1.0 ↔ 1.20배로 커졌다 작아집니다.\n" +
                    "버튼을 탭하면 반짝임이 즉시 멈추고 배달 앱이 열립니다.",
                11f, COLOR_SUBTEXT
            ),
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        )
        return card
    }

    private fun testButton(label: String, accent: Int, onClick: () -> Unit): TextView {
        return textView(label, 13f, accent, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(4), dp(13), dp(4), dp(13))
            background = rounded(COLOR_CHIP_OFF, 14, accent)
            isClickable = true
            setOnClickListener { onClick() }
        }
    }

    private fun buildInfoCard(): LinearLayout {
        val card = card()
        card.addView(
            textView(
                "· 광고 없음 · 인터넷(INTERNET) 권한 없음 — 완전 오프라인\n" +
                    "· 화면 읽기·자동 클릭·자동 수락(AccessibilityService) 없음\n" +
                    "· 알림 접근은 배달 앱 패키지명 감지에만 사용\n" +
                    "· 버튼 조작은 사용자가 탭할 때만 실행됩니다 (약관 안전)",
                12f, COLOR_SUBTEXT
            )
        )
        return card
    }

    private fun sectionTitle(text: String): TextView {
        return textView(text, 15f, COLOR_SUBTEXT, true).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(22)
                bottomMargin = dp(8)
                leftMargin = dp(4)
            }
        }
    }

    private fun card(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(COLOR_CARD, 18, COLOR_CARD_STROKE)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
    }

    private fun textView(text: String, sizeSp: Float, color: Int, bold: Boolean = false): TextView {
        return TextView(this).apply {
            this.text = text
            textSize = sizeSp
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            includeFontPadding = false
        }
    }

    private fun rounded(
        fill: Int,
        radiusDp: Int,
        strokeColor: Int? = null,
        strokeDp: Int = 1
    ): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(fill)
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeColor != null) setStroke(dp(strokeDp), strokeColor)
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    // ---------------------------------------------------------------- UI refresh

    private fun refreshUi() {
        if (!::masterButton.isInitialized) return
        refreshingUi = true
        try {
            val on = OverlayService.isRunning() || prefs.getBoolean(Prefs.KEY_OVERLAY_ON, false)
            if (on) {
                masterButton.text = "● 오버레이 켜짐\n탭해서 끄기"
                masterButton.setTextColor(COLOR_MINT)
                masterButton.background = rounded(COLOR_CARD, 20, COLOR_MINT, 2)
            } else {
                masterButton.text = "▶ 오버레이 켜기"
                masterButton.setTextColor(COLOR_DARK_TEXT)
                masterButton.background = rounded(COLOR_MINT, 20)
            }

            val overlayOk = try {
                Settings.canDrawOverlays(this)
            } catch (t: Throwable) {
                false
            }
            setPermStatus(0, overlayOk)

            val listenerOk = try {
                NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)
            } catch (t: Throwable) {
                false
            }
            setPermStatus(1, listenerOk)

            val batteryOk = try {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                pm.isIgnoringBatteryOptimizations(packageName)
            } catch (t: Throwable) {
                false
            }
            setPermStatus(2, batteryOk)

            refreshSlotViews()

            val size = prefs.getInt(Prefs.KEY_SIZE_DP, Prefs.DEFAULT_SIZE_DP)
                .coerceIn(Prefs.MIN_SIZE_DP, Prefs.MAX_SIZE_DP)
            sizeSeek.progress = size - Prefs.MIN_SIZE_DP
            sizeLabel.text = "$size dp"

            val alpha = prefs.getInt(Prefs.KEY_ALPHA, Prefs.DEFAULT_ALPHA)
                .coerceIn(Prefs.MIN_ALPHA, 100)
            alphaSeek.progress = alpha - Prefs.MIN_ALPHA
            alphaLabel.text = "$alpha%"

            styleChips(
                prefs.getInt(Prefs.KEY_FLASH_DURATION, Prefs.DEFAULT_FLASH_MS)
            )
            styleOrientationChips(Prefs.getOrientation(prefs))
            vibrateSwitch.isChecked = prefs.getBoolean(Prefs.KEY_VIBRATE, true)
        } finally {
            refreshingUi = false
        }
    }

    private fun setPermStatus(index: Int, ok: Boolean) {
        val tv = permStatus[index] ?: return
        if (ok) {
            tv.text = "✓ 허용됨"
            tv.setTextColor(COLOR_MINT)
        } else {
            tv.text = "✕ 필요 · 탭"
            tv.setTextColor(COLOR_ORANGE)
        }
    }

    private fun refreshSlotViews() {
        for (slot in 0..3) {
            val pkg = AppDiscovery.resolveSlot(this, prefs, slot)
            val installed = AppDiscovery.isInstalled(this, pkg)
            val icon = slotIcons[slot]
            val label = slotLabels[slot]
            val pkgTv = slotPkgs[slot]
            if (icon != null) {
                if (installed) {
                    icon.visibility = View.VISIBLE
                    icon.setImageBitmap(AppDiscovery.loadIconBitmap(this, pkg, 144))
                } else {
                    icon.visibility = View.GONE
                }
            }
            label?.text = if (installed) {
                AppDiscovery.appLabel(this, pkg)
            } else {
                "${AppDiscovery.ROLE_NAMES[slot]} (미설치)"
            }
            pkgTv?.text = if (installed) pkg else "탭해서 앱 선택"
        }
    }

    private fun styleChips(selectedMs: Int) {
        for (i in 0..2) {
            val selected = DURATIONS[i] == selectedMs
            val chip = durationChips[i] ?: continue
            chip.background = rounded(
                if (selected) COLOR_MINT else COLOR_CHIP_OFF,
                12,
                if (selected) null else COLOR_CARD_STROKE
            )
            chip.setTextColor(if (selected) COLOR_DARK_TEXT else COLOR_SUBTEXT)
        }
    }

    private fun setFlashDuration(ms: Int) {
        prefs.edit().putInt(Prefs.KEY_FLASH_DURATION, ms).apply()
        styleChips(ms)
    }

    private fun styleOrientationChips(selected: String) {
        for (i in ORIENTATIONS.indices) {
            val isSelected = ORIENTATIONS[i] == selected
            val chip = orientationChips[i] ?: continue
            chip.background = rounded(
                if (isSelected) COLOR_CYAN else COLOR_CHIP_OFF,
                12,
                if (isSelected) null else COLOR_CARD_STROKE
            )
            chip.setTextColor(if (isSelected) COLOR_DARK_TEXT else COLOR_SUBTEXT)
        }
    }

    /** 배열 방향을 저장하고 실행 중인 오버레이에 즉시 반영한다 (서비스 재시작 없음) */
    private fun setOrientation(value: String) {
        val v = if (value == Prefs.ORIENTATION_HORIZONTAL) Prefs.ORIENTATION_HORIZONTAL else Prefs.ORIENTATION_VERTICAL
        prefs.edit().putString(Prefs.KEY_ORIENTATION, v).apply()
        styleOrientationChips(v)
        OverlayService.refreshIfRunning(this)
        toast(if (v == Prefs.ORIENTATION_HORIZONTAL) "버튼 배열을 가로로 바꿨어요" else "버튼 배열을 세로로 바꿨어요")
    }

    /** v1.0.1 첫 실행 안내: 소비자용 앱으로 잘못 잡혔던 슬롯을 어떻게 고쳤는지 한 번 보여 줌 */
    private fun showMigrationNoteIfAny() {
        val note = prefs.getString(Prefs.KEY_MIGRATION_NOTE_V101, "") ?: ""
        if (note.isBlank()) return
        prefs.edit().remove(Prefs.KEY_MIGRATION_NOTE_V101).apply()
        try {
            AlertDialog.Builder(this)
                .setTitle("앱 자동 탐색을 다시 확인했어요")
                .setMessage(
                    note + "\n\n이전 버전(v1.0.0)이 소비자용 주문 앱(배달의민족·쿠팡이츠)을 배달 앱 자리로 " +
                        "잘못 잡던 버그를 고쳤습니다."
                )
                .setPositiveButton("확인", null)
                .show()
        } catch (t: Throwable) {
            toast(note)
        }
    }

    // ---------------------------------------------------------------- actions

    private fun toggleMaster() {
        val on = OverlayService.isRunning() || prefs.getBoolean(Prefs.KEY_OVERLAY_ON, false)
        if (on) {
            prefs.edit().putBoolean(Prefs.KEY_OVERLAY_ON, false).apply()
            OverlayService.stop(this)
            toast("오버레이를 껐어요")
            masterButton.postDelayed({ refreshUi() }, 350)
        } else {
            if (!Settings.canDrawOverlays(this)) {
                toast("'다른 앱 위에 표시' 권한을 먼저 허용해 주세요")
                openPermission(0)
                return
            }
            requestNotificationPermissionIfNeeded()
            prefs.edit().putBoolean(Prefs.KEY_OVERLAY_ON, true).apply()
            try {
                OverlayService.start(this)
                toast("오버레이를 켰어요. 화면 가장자리의 버튼 2개를 확인하세요")
            } catch (t: Throwable) {
                prefs.edit().putBoolean(Prefs.KEY_OVERLAY_ON, false).apply()
                toast("오버레이 시작 실패: ${t.message ?: "알 수 없는 오류"}")
            }
            masterButton.postDelayed({ refreshUi() }, 450)
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            try {
                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } catch (t: Throwable) {
            }
        }
    }

    private fun testFlash(pair: Int) {
        if (!Settings.canDrawOverlays(this)) {
            toast("'다른 앱 위에 표시' 권한을 먼저 허용해 주세요")
            openPermission(0)
            return
        }
        if (!OverlayService.isRunning()) {
            if (!prefs.getBoolean(Prefs.KEY_OVERLAY_ON, false)) {
                toast("먼저 위에서 '오버레이 켜기'를 눌러 주세요")
                return
            }
            try {
                OverlayService.start(this)
            } catch (t: Throwable) {
            }
            masterButton.postDelayed({ OverlayService.testFlash(this, pair) }, 800)
        } else {
            OverlayService.testFlash(this, pair)
        }
        toast(if (pair == 0) "1번 버튼 반짝임 테스트!" else "2번 버튼 반짝임 테스트!")
    }

    private fun openPermission(index: Int) {
        when (index) {
            0 -> openOverlayPermission()
            1 -> openNotificationListenerSettings()
            2 -> openBatterySettings()
        }
    }

    private fun openOverlayPermission() {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
            )
        } catch (t: Throwable) {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
            } catch (t2: Throwable) {
                toast("설정 화면을 열 수 없어요")
            }
        }
    }

    private fun openNotificationListenerSettings() {
        try {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        } catch (t: Throwable) {
            try {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            } catch (t2: Throwable) {
                toast("설정 화면을 열 수 없어요")
            }
        }
    }

    private fun openBatterySettings() {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:$packageName")
                )
            )
        } catch (t: Throwable) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (t2: Throwable) {
                try {
                    startActivity(
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:$packageName")
                        )
                    )
                } catch (t3: Throwable) {
                    toast("설정 화면을 열 수 없어요")
                }
            }
        }
    }

    private fun showAppPicker(slot: Int) {
        val apps = AppDiscovery.listLaunchableApps(this)
        if (apps.isEmpty()) {
            toast("설치된 앱 목록을 불러오지 못했어요")
            return
        }
        val adapter = AppListAdapter(this, apps)
        AlertDialog.Builder(this)
            .setTitle(AppDiscovery.SLOT_HINTS.getOrElse(slot) { "앱 선택" })
            .setAdapter(adapter) { _, which ->
                val app = apps[which]
                // 직접 고른 앱은 manual=true 로 표시해 자동 탐색이 덮어쓰지 않게 한다
                prefs.edit()
                    .putString(Prefs.slotKey(slot), app.packageName)
                    .putBoolean(Prefs.manualKey(slot), true)
                    .apply()
                refreshUi()
                OverlayService.refreshIfRunning(this)
            }
            .setNeutralButton("자동 탐색") { _, _ ->
                prefs.edit()
                    .remove(Prefs.slotKey(slot))
                    .remove(Prefs.manualKey(slot))
                    .apply()
                AppDiscovery.resolveSlot(this, prefs, slot)
                refreshUi()
                OverlayService.refreshIfRunning(this)
            }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    // ---------------------------------------------------------------- app picker adapter

    private class AppListAdapter(
        context: Context,
        private val items: List<AppDiscovery.AppEntry>
    ) : ArrayAdapter<AppDiscovery.AppEntry>(context, 0, items) {

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val ctx = context
            val d = ctx.resources.displayMetrics.density
            fun dp(v: Int) = (v * d).toInt()
            val item = items[position]

            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(18), dp(10), dp(18), dp(10))
            }
            val icon = ImageView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
                setImageBitmap(AppDiscovery.loadIconBitmap(ctx, item.packageName, 96))
            }
            val texts = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), 0, 0, 0)
            }
            texts.addView(TextView(ctx).apply {
                text = item.label
                textSize = 15f
                setTextColor(0xFFF2F5FA.toInt())
            })
            texts.addView(TextView(ctx).apply {
                text = item.packageName
                textSize = 11f
                setTextColor(0xFF9AA6B8.toInt())
            })
            row.addView(icon)
            row.addView(
                texts,
                LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f
                )
            )
            return row
        }
    }
}
