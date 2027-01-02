package com.rider.dualswitch

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.LinearInterpolator

/**
 * 플로팅 버튼 1개를 직접 그리는 커스텀 뷰.
 * - 평소: 어두운 원 + 짝 색상 얇은 링 + 다음에 열릴 앱의 실제 아이콘 + 짝 구분 점 배지
 * - 반짝임: 불투명 100% 가정 하에 두꺼운 네온 외곽 링 + 화이트 글로우가
 *   약 280ms 간격으로 색이 번갈아 깜빡이고, 원이 1.0 ↔ 1.20 으로 커졌다 작아진다.
 */
class SwitchButtonView(context: Context) : View(context) {

    private var icon: Bitmap? = null
    private var accentColor: Int = 0xFF00F5D4.toInt()
    private var flashColor1: Int = 0xFF00F5D4.toInt()
    private var flashColor2: Int = 0xFFFFFF00.toInt()

    private var flashColor: Int = Color.WHITE
    private var pulseScale: Float = 1f

    private var flashColorAnim: ValueAnimator? = null
    private var pulseAnim: ValueAnimator? = null

    var isFlashing: Boolean = false
        private set

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        // BlurMaskFilter 글로우가 하드웨어 가속에서도 보이도록 소프트웨어 레이어 사용 (작은 뷰라 부담 없음)
        setLayerType(LAYER_TYPE_SOFTWARE, null)
        iconPaint.isFilterBitmap = true
        textPaint.isFakeBoldText = true
        textPaint.textAlign = Paint.Align.CENTER
    }

    fun setIcon(bitmap: Bitmap?) {
        icon = bitmap
        invalidate()
    }

    fun setAccent(color: Int) {
        accentColor = color
        invalidate()
    }

    fun setFlashColors(c1: Int, c2: Int) {
        flashColor1 = c1
        flashColor2 = c2
        if (!isFlashing) invalidate()
    }

    /** 반짝임 시작 (이미 반짝이는 중이면 처음부터 다시) */
    fun startFlash() {
        flashColorAnim?.cancel()
        pulseAnim?.cancel()
        isFlashing = true

        val colorAnim = ValueAnimator.ofArgb(flashColor1, flashColor2).apply {
            duration = FLASH_HALF_PERIOD_MS
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                flashColor = anim.animatedValue as Int
                invalidate()
            }
        }
        val scaleAnim = ValueAnimator.ofFloat(1.0f, 1.20f).apply {
            duration = FLASH_HALF_PERIOD_MS + 10
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { anim ->
                pulseScale = anim.animatedValue as Float
                invalidate()
            }
        }
        flashColorAnim = colorAnim
        pulseAnim = scaleAnim
        colorAnim.start()
        scaleAnim.start()
        invalidate()
    }

    /** 반짝임 즉시 종료 */
    fun stopFlash() {
        flashColorAnim?.cancel()
        flashColorAnim = null
        pulseAnim?.cancel()
        pulseAnim = null
        isFlashing = false
        pulseScale = 1f
        invalidate()
    }

    override fun onDetachedFromWindow() {
        stopFlash()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val s = minOf(w, h)
        val cx = w / 2f
        val cy = h / 2f
        // 펄스 1.2배를 해도 뷰 밖으로 넘치지 않도록 기본 반지름을 여유 있게 잡는다.
        val baseR = s * 0.355f
        val r = baseR * pulseScale

        if (isFlashing) {
            // 1) 넓은 네온 글로우 (블러)
            glowPaint.style = Paint.Style.STROKE
            glowPaint.strokeWidth = s * 0.13f
            glowPaint.color = withAlpha(flashColor, 120)
            glowPaint.maskFilter = BlurMaskFilter(s * 0.055f, BlurMaskFilter.Blur.NORMAL)
            canvas.drawCircle(cx, cy, r, glowPaint)

            // 2) 두꺼운 네온 외곽 링
            ringPaint.style = Paint.Style.STROKE
            ringPaint.strokeWidth = s * 0.062f
            ringPaint.color = flashColor
            ringPaint.maskFilter = null
            canvas.drawCircle(cx, cy, r, ringPaint)

            // 3) 화이트 핫 이너 림
            ringPaint.strokeWidth = s * 0.02f
            ringPaint.color = Color.WHITE
            canvas.drawCircle(cx, cy, r - s * 0.036f, ringPaint)
        } else {
            glowPaint.maskFilter = null
            ringPaint.maskFilter = null

            // 어두운 반투명 원판 (평소 투명도는 서비스가 window 루트 alpha 로 조절)
            fillPaint.style = Paint.Style.FILL
            fillPaint.color = 0xE60E131C.toInt()
            fillPaint.maskFilter = null
            canvas.drawCircle(cx, cy, r, fillPaint)

            // 짝 색상 얇은 링
            ringPaint.style = Paint.Style.STROKE
            ringPaint.strokeWidth = s * 0.028f
            ringPaint.color = accentColor
            canvas.drawCircle(cx, cy, r, ringPaint)
        }

        // 아이콘 뒤 원형 바탕: 평소엔 흰색, 반짝일 땐 플래시 색을 흰색 쪽으로 밝게
        val innerR = r * 0.775f
        fillPaint.style = Paint.Style.FILL
        fillPaint.color = if (isFlashing) blendWithWhite(flashColor, 0.72f) else Color.WHITE
        fillPaint.maskFilter = null
        canvas.drawCircle(cx, cy, innerR, fillPaint)

        // 다음에 열릴 앱의 실제 아이콘 (원형 클립)
        val bmp = icon
        if (bmp != null) {
            val save = canvas.save()
            val clipPath = Path().apply { addCircle(cx, cy, innerR * 0.94f, Path.Direction.CW) }
            canvas.clipPath(clipPath)
            val d = innerR * 2f * 0.94f
            val left = cx - d / 2f
            val top = cy - d / 2f
            canvas.drawBitmap(bmp, null, RectF(left, top, left + d, top + d), iconPaint)
            canvas.restoreToCount(save)
        } else {
            // 미설치/아이콘 없음 → 물음표
            textPaint.color = if (isFlashing) Color.BLACK else 0xFF667085.toInt()
            textPaint.textSize = innerR * 1.15f
            val fm = textPaint.fontMetrics
            canvas.drawText("?", cx, cy - (fm.ascent + fm.descent) / 2f, textPaint)
        }

        // 짝 구분 점 배지 (1번=민트, 2번=시안) — 우상단
        val bx = cx + r * 0.72f
        val by = cy - r * 0.72f
        val badgeR = s * 0.068f
        fillPaint.color = 0xFF0E1117.toInt()
        canvas.drawCircle(bx, by, badgeR * 1.30f, fillPaint)
        fillPaint.color = if (isFlashing) flashColor else accentColor
        canvas.drawCircle(bx, by, badgeR, fillPaint)
        fillPaint.color = Color.WHITE
        canvas.drawCircle(bx, by, badgeR * 0.34f, fillPaint)
    }

    private fun withAlpha(color: Int, alpha: Int): Int {
        return (color and 0x00FFFFFF) or (alpha.coerceIn(0, 255) shl 24)
    }

    private fun blendWithWhite(color: Int, t: Float): Int {
        val r = (Color.red(color) * (1f - t) + 255f * t).toInt().coerceIn(0, 255)
        val g = (Color.green(color) * (1f - t) + 255f * t).toInt().coerceIn(0, 255)
        val b = (Color.blue(color) * (1f - t) + 255f * t).toInt().coerceIn(0, 255)
        return Color.rgb(r, g, b)
    }

    companion object {
        /** 깜빡임 반주기 — 약 250~300ms 간격 */
        const val FLASH_HALF_PERIOD_MS = 280L

        val PAIR_ACCENT = intArrayOf(0xFF00F5D4.toInt(), 0xFF00B0FF.toInt())
        // 1번(배민): 형광 민트 ↔ 화이트/네온 옐로우
        val PAIR_FLASH_1 = intArrayOf(0xFF00F5D4.toInt(), 0xFFFFFF00.toInt())
        // 2번(쿠팡): 형광 시안/블루 ↔ 화이트/오렌지
        val PAIR_FLASH_2 = intArrayOf(0xFF00B0FF.toInt(), 0xFFFF9800.toInt())
    }
}
