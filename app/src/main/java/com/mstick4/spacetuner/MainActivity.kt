package com.mstick4.spacetuner

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * 토레스 공간감 사운드 메인 화면.
 * 가로 큰 화면(엠스틱 4)에 맞춘 2열 레이아웃 + 다크 네온 테마 + 큰 터치 버튼.
 * 레이아웃은 XML 대신 코드로 구성해 기기 EQ 밴드 수에 따라 슬라이더를 동적으로 만든다.
 */
class MainActivity : Activity() {

    companion object {
        private const val REQ_NOTIFICATION = 2001
    }

    private lateinit var prefs: Prefs

    private lateinit var masterButton: Button
    private lateinit var statusHeadline: TextView
    private lateinit var statusNote: TextView
    private lateinit var statusSession: TextView
    private lateinit var statusEffects: TextView
    private val presetButtons = mutableListOf<Button>()
    private lateinit var presetDesc: TextView
    private lateinit var globalSwitch: Switch

    private lateinit var virtValue: TextView
    private lateinit var virtBar: SeekBar
    private lateinit var bassValue: TextView
    private lateinit var bassBar: SeekBar
    private lateinit var limiterSwitch: Switch
    private val reverbButtons = mutableListOf<Pair<Short, Button>>()

    private lateinit var eqMessage: TextView
    private lateinit var eqContainer: LinearLayout
    private val eqRows = mutableListOf<EqRow>()
    private var renderedEqBands = 0

    private lateinit var resetButton: Button
    private lateinit var bootSwitch: Switch
    private lateinit var bgSwitch: Switch
    private lateinit var batteryButton: Button
    private lateinit var notifStatus: TextView

    private var updatingUi = false

    private data class EqRow(
        val root: LinearLayout,
        val label: TextView,
        val bar: SeekBar,
        val value: TextView
    )

    private val engineListener: () -> Unit = {
        if (!isFinishing && !isDestroyed) render()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AudioEngine.init(applicationContext)
        prefs = AudioEngine.prefs()
        buildUi()
        AudioEngine.addListener(engineListener)
        render()
        AudioEngine.refresh()
        if (prefs.bootAutoStart || prefs.backgroundAlways) {
            SpaceTunerService.start(this)
        }
    }

    override fun onResume() {
        super.onResume()
        if ((prefs.bootAutoStart || prefs.backgroundAlways) && !SpaceTunerService.running) {
            SpaceTunerService.start(this)
        }
        render()
        AudioEngine.refresh()
    }

    override fun onDestroy() {
        AudioEngine.removeListener(engineListener)
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        render()
    }

    // ------------------------------------------------------------- styling

    private fun color(res: Int): Int = getColor(res)

    private fun dp(v: Float): Float = v * resources.displayMetrics.density

    private fun dpInt(v: Float): Int = dp(v).roundToInt()

    private fun pill(bg: Int, stroke: Int, strokeDp: Float, radiusDp: Float): GradientDrawable {
        val d = GradientDrawable()
        d.shape = GradientDrawable.RECTANGLE
        d.cornerRadius = dp(radiusDp)
        d.setColor(bg)
        d.setStroke(dpInt(strokeDp).coerceAtLeast(1), stroke)
        return d
    }

    private fun styleButton(b: Button, active: Boolean, activeColorRes: Int) {
        if (active) {
            b.setBackground(pill(Color.parseColor("#102A3C"), color(activeColorRes), 2.5f, 14f))
            b.setTextColor(color(activeColorRes))
        } else {
            b.setBackground(pill(color(R.color.bg_input), color(R.color.bg_card_stroke), 1.5f, 14f))
            b.setTextColor(color(R.color.text_primary))
        }
    }

    private fun makeButton(label: String, sizeSp: Float, heightDp: Float): Button {
        val b = Button(this)
        b.setText(label)
        b.setTextSize(sizeSp)
        b.setTypeface(Typeface.DEFAULT_BOLD)
        b.setAllCaps(false)
        b.setGravity(Gravity.CENTER)
        b.setMinWidth(0)
        b.setMinHeight(0)
        b.setMinimumHeight(0)
        b.setPadding(dpInt(10f), 0, dpInt(10f), 0)
        b.setStateListAnimator(null)
        b.setLayoutParams(
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dpInt(heightDp)
            ).apply { topMargin = dpInt(8f) }
        )
        b.setBackground(pill(color(R.color.bg_input), color(R.color.bg_card_stroke), 1.5f, 14f))
        b.setTextColor(color(R.color.text_primary))
        return b
    }

    private fun makeSwitch(label: String): Switch {
        val s = Switch(this)
        s.setText(label)
        s.setTextSize(15.5f)
        s.setTypeface(Typeface.DEFAULT_BOLD)
        s.setTextColor(color(R.color.text_primary))
        s.setShowText(false)
        s.setPadding(0, dpInt(6f), 0, dpInt(6f))
        s.setLayoutParams(
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dpInt(4f) }
        )
        val states = arrayOf(
            intArrayOf(android.R.attr.state_checked),
            intArrayOf(-android.R.attr.state_checked)
        )
        s.setThumbTintList(ColorStateList(states, intArrayOf(color(R.color.accent_cyan), color(R.color.text_hint))))
        s.setTrackTintList(
            ColorStateList(
                states,
                intArrayOf(Color.parseColor("#1C5A73"), Color.parseColor("#223246"))
            )
        )
        return s
    }

    private fun makeCard(parent: LinearLayout): LinearLayout {
        val card = LinearLayout(this)
        card.setOrientation(LinearLayout.VERTICAL)
        card.setBackground(pill(color(R.color.bg_card), color(R.color.bg_card_stroke), 1.2f, 18f))
        card.setPadding(dpInt(14f), dpInt(12f), dpInt(14f), dpInt(12f))
        card.setLayoutParams(
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dpInt(12f) }
        )
        parent.addView(card)
        return card
    }

    private fun makeText(
        parent: LinearLayout,
        initial: String,
        sizeSp: Float,
        colorRes: Int,
        bold: Boolean
    ): TextView {
        val tv = TextView(this)
        tv.setText(initial)
        tv.setTextSize(sizeSp)
        tv.setTextColor(color(colorRes))
        if (bold) tv.setTypeface(Typeface.DEFAULT_BOLD)
        tv.setLineSpacing(0f, 1.12f)
        tv.setLayoutParams(
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dpInt(4f) }
        )
        parent.addView(tv)
        return tv
    }

    private fun makeSliderRow(
        parent: LinearLayout,
        label: String,
        maxValue: Int,
        onChange: (Int) -> Unit
    ): Pair<SeekBar, TextView> {
        val row = LinearLayout(this)
        row.setOrientation(LinearLayout.HORIZONTAL)
        row.setGravity(Gravity.CENTER_VERTICAL)
        row.setLayoutParams(
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dpInt(8f) }
        )

        val name = TextView(this)
        name.setText(label)
        name.setTextSize(15f)
        name.setTextColor(color(R.color.text_primary))
        name.setTypeface(Typeface.DEFAULT_BOLD)
        name.setLayoutParams(
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )

        val value = TextView(this)
        value.setText("0%")
        value.setTextSize(16f)
        value.setTextColor(color(R.color.accent_cyan))
        value.setTypeface(Typeface.DEFAULT_BOLD)
        value.setGravity(Gravity.END)
        value.setLayoutParams(LinearLayout.LayoutParams(dpInt(96f), ViewGroup.LayoutParams.WRAP_CONTENT))

        row.addView(name)
        row.addView(value)
        parent.addView(row)

        val bar = SeekBar(this)
        bar.setMax(maxValue)
        bar.setProgress(0)
        bar.setProgressTintList(ColorStateList.valueOf(color(R.color.accent_cyan)))
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(Color.parseColor("#22344A")))
        bar.setThumbTintList(ColorStateList.valueOf(color(R.color.accent_cyan)))
        bar.setLayoutParams(
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser || updatingUi) return
                onChange(progress)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar) {}

            override fun onStopTrackingTouch(seekBar: SeekBar) {}
        })
        parent.addView(bar)
        return bar to value
    }

    // ------------------------------------------------------------------ UI

    private fun buildUi() {
        val root = LinearLayout(this)
        root.setOrientation(LinearLayout.VERTICAL)
        root.setBackgroundColor(color(R.color.bg_dark))
        root.setPadding(dpInt(16f), dpInt(12f), dpInt(16f), dpInt(12f))

        // 헤더: 제목 + 마스터 ON/OFF 큰 버튼
        val header = LinearLayout(this)
        header.setOrientation(LinearLayout.HORIZONTAL)
        header.setGravity(Gravity.CENTER_VERTICAL)
        header.setLayoutParams(
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        val titleBox = LinearLayout(this)
        titleBox.setOrientation(LinearLayout.VERTICAL)
        titleBox.setLayoutParams(LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val title = TextView(this)
        title.setText("토레스 공간감 사운드")
        title.setTextSize(24f)
        title.setTypeface(Typeface.create("sans-serif-black", Typeface.NORMAL))
        title.setTextColor(color(R.color.accent_cyan))

        val sub = TextView(this)
        sub.setText("M-Stick 4 · 내장 AudioEffect(공간감·저음·리버브·EQ) · 차량 외부 DSP 설정은 건드리지 않음")
        sub.setTextSize(12f)
        sub.setTextColor(color(R.color.text_secondary))

        titleBox.addView(title)
        titleBox.addView(sub)
        header.addView(titleBox)

        masterButton = makeButton("이펙트 ON", 18f, 64f)
        masterButton.setLayoutParams(LinearLayout.LayoutParams(dpInt(240f), dpInt(64f)))
        masterButton.setOnClickListener { AudioEngine.toggleMaster() }
        header.addView(masterButton)
        root.addView(header)

        // 2열 본문 (가로 큰 화면)
        val cols = LinearLayout(this)
        cols.setOrientation(LinearLayout.HORIZONTAL)
        cols.setLayoutParams(LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val leftScroll = ScrollView(this)
        leftScroll.setLayoutParams(LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        leftScroll.setFillViewport(true)
        val left = LinearLayout(this)
        left.setOrientation(LinearLayout.VERTICAL)
        left.setPadding(0, 0, dpInt(6f), 0)
        leftScroll.addView(
            left,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )

        val rightScroll = ScrollView(this)
        rightScroll.setLayoutParams(LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        rightScroll.setFillViewport(true)
        val right = LinearLayout(this)
        right.setOrientation(LinearLayout.VERTICAL)
        right.setPadding(dpInt(6f), 0, 0, 0)
        rightScroll.addView(
            right,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )

        cols.addView(leftScroll)
        cols.addView(rightScroll)
        root.addView(cols)
        setContentView(root)

        // ---------------- 왼쪽 열: 상태 / 프리셋 / 전역 모드 ----------------

        val statusCard = makeCard(left)
        makeText(statusCard, "실시간 연결 상태", 15f, R.color.accent_cyan, true)
        statusHeadline = makeText(statusCard, "대기 중", 18f, R.color.accent_green, true)
        statusNote = makeText(statusCard, "", 12.5f, R.color.accent_amber, false)
        statusSession = makeText(statusCard, "", 13f, R.color.text_secondary, false)
        statusEffects = makeText(statusCard, "", 13f, R.color.text_primary, false)

        val presetCard = makeCard(left)
        makeText(presetCard, "프리셋 (누르면 바로 적용)", 15f, R.color.accent_cyan, true)
        for ((i, p) in Presets.list.withIndex()) {
            val b = makeButton("${i + 1}. ${p.name}", 16f, 56f)
            b.setOnClickListener { AudioEngine.selectPreset(i) }
            presetCard.addView(b)
            presetButtons.add(b)
        }
        presetDesc = makeText(presetCard, "", 12.5f, R.color.text_secondary, false)
        presetDesc.setPadding(0, dpInt(8f), 0, 0)

        val globalCard = makeCard(left)
        makeText(globalCard, "세션 연결 방식", 15f, R.color.accent_cyan, true)
        globalSwitch = makeSwitch("전역 출력 믹스 (세션 0) 사용")
        globalSwitch.setOnCheckedChangeListener { _, checked ->
            if (!updatingUi) AudioEngine.setGlobalMode(checked)
        }
        globalCard.addView(globalSwitch)
        makeText(
            globalCard,
            "끄면(기본) YouTube Music 등 재생 앱이 여는 세션을 자동 감지해 연결합니다. 자동 감지가 안 되는 기기에서만 켜세요. 일부 펌웨어는 세션 0 부착을 막습니다.",
            12f,
            R.color.text_hint,
            false
        )

        // ---------------- 오른쪽 열: 개별 조절 / EQ / 시스템 ----------------

        val levelCard = makeCard(right)
        makeText(levelCard, "개별 조절", 15f, R.color.accent_cyan, true)
        val vPair = makeSliderRow(levelCard, "공간감 (Virtualizer)", 1000) { p ->
            AudioEngine.setVirtualizer(p)
        }
        virtBar = vPair.first
        virtValue = vPair.second
        val bPair = makeSliderRow(levelCard, "저음 (Bass Boost)", 1000) { p ->
            AudioEngine.setBassBoost(p)
        }
        bassBar = bPair.first
        bassValue = bPair.second

        // 클리핑(소리 찢어짐) 방지 리미터 토글 (기본 ON)
        limiterSwitch = makeSwitch("클리핑 방지 리미터 (기본 ON)")
        limiterSwitch.setOnCheckedChangeListener { _, checked ->
            if (!updatingUi) AudioEngine.setLimiterEnabled(checked)
        }
        levelCard.addView(limiterSwitch)
        makeText(
            levelCard,
            "소리 찢어짐 방지: 큰 소리를 -1.8dB 선에서 눌러 주는 리미터(Android 9+ DynamicsProcessing, 기기 미지원 시 자동 우회)와 함께, 공간감은 최대 80%·저음은 최대 75%까지만 실제 반영됩니다.",
            12f,
            R.color.text_hint,
            false
        )

        val revCard = makeCard(right)
        makeText(revCard, "리버브 (공간 울림)", 15f, R.color.accent_cyan, true)
        val revRow1 = LinearLayout(this)
        revRow1.setOrientation(LinearLayout.HORIZONTAL)
        revRow1.setLayoutParams(
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dpInt(4f) }
        )
        val revRow2 = LinearLayout(this)
        revRow2.setOrientation(LinearLayout.HORIZONTAL)
        revRow2.setLayoutParams(
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        for ((idx, item) in Presets.reverbLabels.withIndex()) {
            val b = Button(this)
            b.setText(item.second)
            b.setTextSize(13.5f)
            b.setTypeface(Typeface.DEFAULT_BOLD)
            b.setAllCaps(false)
            b.setGravity(Gravity.CENTER)
            b.setMinWidth(0)
            b.setMinHeight(0)
            b.setMinimumHeight(0)
            b.setPadding(dpInt(4f), 0, dpInt(4f), 0)
            b.setStateListAnimator(null)
            b.setLayoutParams(
                LinearLayout.LayoutParams(0, dpInt(52f), 1f).apply {
                    setMargins(dpInt(3f), dpInt(6f), dpInt(3f), 0)
                }
            )
            val value = item.first
            b.setOnClickListener { AudioEngine.setReverb(value) }
            if (idx < 4) revRow1.addView(b) else revRow2.addView(b)
            reverbButtons.add(value to b)
        }
        revCard.addView(revRow1)
        revCard.addView(revRow2)

        val eqCard = makeCard(right)
        makeText(eqCard, "이퀄라이저 (EQ)", 15f, R.color.accent_cyan, true)
        eqMessage = makeText(eqCard, "EQ 정보 확인 중…", 12f, R.color.text_hint, false)
        eqContainer = LinearLayout(this)
        eqContainer.setOrientation(LinearLayout.VERTICAL)
        eqContainer.setLayoutParams(
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        eqCard.addView(eqContainer)

        resetButton = makeButton("설정 초기화 (DSP 호환 기본값)", 15f, 54f)
        resetButton.setOnClickListener {
            AudioEngine.resetTuning()
            Toast.makeText(this, "사운드 설정을 DSP 호환 기본값으로 초기화했습니다", Toast.LENGTH_SHORT).show()
        }
        eqCard.addView(resetButton)

        val sysCard = makeCard(right)
        makeText(sysCard, "백그라운드 · 자동 시작", 15f, R.color.accent_cyan, true)
        bootSwitch = makeSwitch("엠스틱 부팅 시 자동 시작")
        bootSwitch.setOnCheckedChangeListener { _, checked ->
            if (!updatingUi) {
                prefs.bootAutoStart = checked
                applyServicePolicy()
            }
        }
        sysCard.addView(bootSwitch)

        bgSwitch = makeSwitch("백그라운드 상시 실행 (조용한 알림)")
        bgSwitch.setOnCheckedChangeListener { _, checked ->
            if (!updatingUi) {
                prefs.backgroundAlways = checked
                applyServicePolicy()
            }
        }
        sysCard.addView(bgSwitch)

        batteryButton = makeButton("배터리 최적화 제외 설정 열기", 15f, 54f)
        batteryButton.setOnClickListener { requestIgnoreBattery() }
        sysCard.addView(batteryButton)

        notifStatus = makeText(sysCard, "", 12f, R.color.text_hint, false)
    }

    // ------------------------------------------------------------- actions

    private fun applyServicePolicy() {
        val p = AudioEngine.prefs()
        if (p.bootAutoStart || p.backgroundAlways) {
            SpaceTunerService.start(this)
            ensureNotificationPermission()
        } else {
            SpaceTunerService.stop(this)
        }
        render()
    }

    private fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            try {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFICATION)
            } catch (_: Throwable) {
            }
        }
    }

    private fun requestIgnoreBattery() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val ignoring = try {
            pm.isIgnoringBatteryOptimizations(packageName)
        } catch (_: Throwable) {
            false
        }
        if (ignoring) {
            openBatterySettings()
            return
        }
        try {
            val i = android.content.Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:$packageName")
            )
            startActivity(i)
        } catch (t: Throwable) {
            openBatterySettings()
        }
    }

    private fun openBatterySettings() {
        try {
            startActivity(android.content.Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        } catch (_: Throwable) {
            try {
                startActivity(android.content.Intent(Settings.ACTION_SETTINGS))
            } catch (_: Throwable) {
            }
        }
    }

    // -------------------------------------------------------------- render

    private fun freqLabel(mhz: Int): String {
        val hz = mhz / 1000f
        if (hz < 1000f) return "${hz.roundToInt()}Hz"
        val khz = hz / 1000f
        return if (abs(khz - khz.roundToInt()) < 0.05f) {
            "${khz.roundToInt()}kHz"
        } else {
            String.format(Locale.US, "%.1fkHz", khz)
        }
    }

    private fun friendlyPkg(pkg: String): String {
        if (pkg.isBlank()) return "알 수 없는 앱"
        return when (pkg) {
            "com.google.android.apps.youtube.music" -> "YouTube Music"
            "com.google.android.youtube" -> "YouTube"
            "com.spotify.music" -> "Spotify"
            "com.sec.android.app.music" -> "Samsung Music"
            else -> pkg
        }
    }

    private fun rebuildEqRows(info: EqInfo) {
        eqContainer.removeAllViews()
        eqRows.clear()
        val minDb = floor(info.minMb / 100f)
        val maxDb = ceil(info.maxMb / 100f)
        val maxProgress = ((maxDb - minDb).coerceAtLeast(1f) * 2f).roundToInt()
        val bands = info.bands

        for (i in 0 until bands) {
            val row = LinearLayout(this)
            row.setOrientation(LinearLayout.HORIZONTAL)
            row.setGravity(Gravity.CENTER_VERTICAL)
            row.setLayoutParams(
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dpInt(3f) }
            )

            val label = TextView(this)
            label.setText(freqLabel(info.centerFreqsMhz[i]))
            label.setTextSize(13f)
            label.setTextColor(color(R.color.text_secondary))
            label.setTypeface(Typeface.DEFAULT_BOLD)
            label.setLayoutParams(LinearLayout.LayoutParams(dpInt(78f), ViewGroup.LayoutParams.WRAP_CONTENT))

            val bar = SeekBar(this)
            bar.setMax(maxProgress)
            bar.setProgressTintList(ColorStateList.valueOf(color(R.color.accent_magenta)))
            bar.setProgressBackgroundTintList(ColorStateList.valueOf(Color.parseColor("#22344A")))
            bar.setThumbTintList(ColorStateList.valueOf(color(R.color.accent_magenta)))
            bar.setLayoutParams(LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

            val value = TextView(this)
            value.setText("+0.0 dB")
            value.setTextSize(13f)
            value.setTextColor(color(R.color.text_primary))
            value.setGravity(Gravity.END)
            value.setLayoutParams(LinearLayout.LayoutParams(dpInt(78f), ViewGroup.LayoutParams.WRAP_CONTENT))

            val bandIndex = i
            bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                    if (!fromUser || updatingUi) return
                    if (eqRows.size != bands) return
                    val gains = FloatArray(bands) { idx ->
                        val p = if (idx == bandIndex) progress else eqRows[idx].bar.getProgress()
                        minDb + p / 2f
                    }
                    AudioEngine.setEqGains(gains)
                }

                override fun onStartTrackingTouch(seekBar: SeekBar) {}

                override fun onStopTrackingTouch(seekBar: SeekBar) {}
            })

            row.addView(label)
            row.addView(bar)
            row.addView(value)
            eqContainer.addView(row)
            eqRows.add(EqRow(row, label, bar, value))
        }
        renderedEqBands = bands
    }

    private fun render() {
        val st = AudioEngine.state()
        updatingUi = true
        try {
            // 마스터 버튼
            val effectOn = st.masterOn && st.selectedPreset != Presets.INDEX_OFF
            masterButton.setText(if (effectOn) "이펙트 ON" else "이펙트 OFF")
            if (effectOn) {
                masterButton.setBackground(pill(Color.parseColor("#0E3227"), color(R.color.accent_green), 2.5f, 16f))
                masterButton.setTextColor(color(R.color.accent_green))
            } else {
                masterButton.setBackground(pill(Color.parseColor("#2A1620"), color(R.color.accent_red), 2f, 16f))
                masterButton.setTextColor(Color.parseColor("#FF9AA3"))
            }

            // 상태 카드
            statusHeadline.setText(st.headline.ifBlank { "대기 중" })
            statusHeadline.setTextColor(if (effectOn) color(R.color.accent_green) else color(R.color.text_secondary))
            statusNote.setText(st.note)
            statusNote.setVisibility(if (st.note.isBlank()) View.GONE else View.VISIBLE)

            val modeText = if (st.globalMode) "전역 믹스(세션 0)" else "재생 세션 자동 감지"
            val sessionText = buildString {
                append("모드: ").append(modeText)
                append(" · 프리셋: ").append(st.presetLabel)
                append("\n세션: ")
                if (st.sessionId > 0) {
                    append(friendlyPkg(st.sessionPackage))
                    append(" (ID ").append(st.sessionId).append(")")
                } else {
                    append("없음 (재생 대기)")
                }
                append(" · 연결 대상: ")
                if (st.boundSessionId >= 0) {
                    append("세션 ").append(st.boundSessionId)
                } else {
                    append("없음")
                }
            }
            statusSession.setText(sessionText)

            if (st.effects.isEmpty()) {
                statusEffects.setText(
                    if (effectOn) "적용된 이펙트가 아직 없습니다." else "이펙트 우회 중 (원음 그대로)"
                )
                statusEffects.setTextColor(color(R.color.text_hint))
            } else {
                val sb = StringBuilder()
                for ((i, e) in st.effects.withIndex()) {
                    if (i > 0) sb.append("\n")
                    sb.append(if (e.ok) "● " else "✕ ")
                    sb.append(e.name).append(": ").append(e.detail)
                }
                statusEffects.setText(sb.toString())
                statusEffects.setTextColor(color(R.color.text_primary))
            }

            // 프리셋 버튼
            for (i in presetButtons.indices) {
                val active = !st.custom && st.selectedPreset == i
                val cRes = if (i == 0) R.color.accent_red else R.color.accent_cyan
                styleButton(presetButtons[i], active, cRes)
            }
            val curPreset = Presets.list.getOrNull(st.selectedPreset)
            presetDesc.setText(
                when {
                    st.custom -> "사용자 조절 — 슬라이더를 직접 바꾼 상태입니다. (EQ 기준 곡선: ${curPreset?.name ?: "없음"})"
                    curPreset != null -> "${curPreset.name}: ${curPreset.summary}"
                    else -> ""
                }
            )

            // 전역 모드 스위치
            globalSwitch.setChecked(st.globalMode)

            // 공간감 / 저음
            virtBar.setProgress(st.virtualizer.coerceIn(0, 1000))
            virtValue.setText("${Math.round(st.virtualizer / 10.0)}%")
            bassBar.setProgress(st.bassBoost.coerceIn(0, 1000))
            bassValue.setText("${Math.round(st.bassBoost / 10.0)}%")
            limiterSwitch.setChecked(st.limiterEnabled)

            // 리버브 버튼
            for ((value, btn) in reverbButtons) {
                styleButton(btn, value == st.reverb, R.color.accent_magenta)
            }

            // EQ
            val info = st.eqInfo
            if (info == null || info.bands <= 0) {
                eqContainer.setVisibility(View.GONE)
                eqMessage.setText(
                    if (st.eqMessage.isNotBlank()) st.eqMessage
                    else "EQ 밴드 정보를 확인 중입니다. 세션이 연결되면 자동으로 표시됩니다."
                )
            } else {
                if (renderedEqBands != info.bands || eqRows.size != info.bands) {
                    rebuildEqRows(info)
                }
                eqContainer.setVisibility(View.VISIBLE)
                val minDb = info.minMb / 100f
                val maxDb = info.maxMb / 100f
                eqMessage.setText(
                    if (st.eqMessage.isNotBlank()) st.eqMessage
                    else "기기 지원 밴드 ${info.bands}개 · 조절 범위 ${minDb.toInt()} ~ +${maxDb.toInt()} dB"
                )
                val minDbFloor = floor(minDb)
                for (i in 0 until minOf(eqRows.size, st.eqGains.size)) {
                    val db = st.eqGains[i]
                    val prog = ((db - minDbFloor) * 2f).roundToInt().coerceIn(0, eqRows[i].bar.getMax())
                    eqRows[i].bar.setProgress(prog)
                    eqRows[i].value.setText(String.format(Locale.US, "%+.1f dB", db))
                }
            }

            // 시스템 스위치
            bootSwitch.setChecked(prefs.bootAutoStart)
            bgSwitch.setChecked(prefs.backgroundAlways)

            // 배터리 최적화 상태
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            val ignoring = try {
                pm.isIgnoringBatteryOptimizations(packageName)
            } catch (_: Throwable) {
                false
            }
            batteryButton.setText(
                if (ignoring) "배터리 최적화 제외됨 ✓ (눌러서 설정 열기)"
                else "배터리 최적화 제외 설정 열기"
            )
            styleButton(batteryButton, ignoring, R.color.accent_green)

            val notifOk = Build.VERSION.SDK_INT < 33 ||
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            notifStatus.setText(
                buildString {
                    append("알림 권한: ").append(if (notifOk) "허용" else "거부됨(Android 13+ 알림 허용 필요)")
                    append(" · 백그라운드 서비스: ").append(if (SpaceTunerService.running) "실행 중" else "꺼짐")
                }
            )
        } catch (t: Throwable) {
            // 렌더 중 예외로 화면이 죽지 않도록 보호
        } finally {
            updatingUi = false
        }
    }
}
