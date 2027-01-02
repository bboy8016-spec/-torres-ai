package com.rider.dualswitch

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import java.util.Locale

/**
 * 설치된 배달/지도 앱을 패키지명 후보 + 앱 라벨(한글 이름) 검색으로 자동 매칭한다.
 * 모든 탐색은 PackageManager 로컬 조회만 사용한다.
 */
object AppDiscovery {

    data class AppEntry(val packageName: String, val label: String)

    /** 슬롯: 0=짝1 A(배민커넥트), 1=짝1 B(카카오맵), 2=짝2 A(쿠팡이츠), 3=짝2 B(카카오내비) */
    val ROLE_NAMES = listOf("배민커넥트", "카카오맵", "쿠팡이츠", "카카오내비")

    val SLOT_HINTS = listOf(
        "짝 1 · A 앱 (기본 배민커넥트)",
        "짝 1 · B 앱 (기본 카카오맵)",
        "짝 2 · A 앱 (기본 쿠팡이츠)",
        "짝 2 · B 앱 (기본 카카오내비)"
    )

    /** 대표 패키지명 후보 (버전별로 다를 수 있어 여러 개를 순서대로 확인) */
    val DEFAULT_CANDIDATES = listOf(
        listOf("com.woowa.baeminconnect", "com.woowahan.rider", "com.sampleapp"),
        listOf("net.daum.android.map"),
        listOf("com.coupang.mobile.eats.courier", "com.coupang.mobile.eats.delivery", "com.coupang.mobile.eats"),
        listOf("com.locnall.KimGiSa")
    )

    /** PackageManager 앱 라벨 검색 키워드 (공백 제거 후 부분 일치) */
    val DEFAULT_KEYWORDS = listOf(
        listOf("배민커넥트", "배민커넥트라이더", "배달의민족커넥트"),
        listOf("카카오맵"),
        listOf("쿠팡이츠배달파트너", "쿠팡이츠커넥트", "쿠팡이츠라이트", "쿠팡이츠"),
        listOf("카카오내비")
    )

    fun isInstalled(ctx: Context, pkg: String): Boolean {
        if (pkg.isBlank()) return false
        return try {
            ctx.packageManager.getPackageInfo(pkg, 0)
            true
        } catch (t: Throwable) {
            false
        }
    }

    /** 패키지명 후보 → 앱 라벨 검색 순으로 실제 설치된 패키지를 찾는다. 없으면 null */
    fun detectForSlot(ctx: Context, slot: Int): String? {
        if (slot !in 0..3) return null
        for (candidate in DEFAULT_CANDIDATES[slot]) {
            if (isInstalled(ctx, candidate)) return candidate
        }
        val pm = ctx.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved: List<ResolveInfo> = try {
            pm.queryIntentActivities(launcherIntent, 0)
        } catch (t: Throwable) {
            emptyList()
        }
        val entries = ArrayList<Pair<String, String>>()
        for (ri in resolved) {
            val pkg = ri.activityInfo?.packageName ?: continue
            if (pkg == ctx.packageName) continue
            val label = try {
                ri.loadLabel(pm).toString()
            } catch (t: Throwable) {
                ""
            }
            entries.add(pkg to label.replace(" ", "").lowercase(Locale.KOREA))
        }
        for (keyword in DEFAULT_KEYWORDS[slot]) {
            val target = keyword.replace(" ", "").lowercase(Locale.KOREA)
            val hit = entries.firstOrNull { it.second.contains(target) }
            if (hit != null) return hit.first
        }
        return null
    }

    /**
     * 슬롯에 설정된 패키지를 돌려준다.
     * - 저장된 패키지가 설치되어 있으면 그대로 사용
     * - 저장값이 없거나 미설치면 자동 탐색 → 찾으면 저장 후 사용
     * - 그래도 못 찾으면 저장값(또는 기본 후보 첫 번째)을 돌려줌(미설치 안내용)
     */
    fun resolveSlot(ctx: Context, prefs: SharedPreferences, slot: Int): String {
        val key = Prefs.slotKey(slot)
        val saved = prefs.getString(key, "") ?: ""
        if (saved.isNotBlank() && isInstalled(ctx, saved)) return saved
        val detected = detectForSlot(ctx, slot)
        if (detected != null) {
            if (detected != saved) prefs.edit().putString(key, detected).apply()
            return detected
        }
        if (saved.isNotBlank()) return saved
        return DEFAULT_CANDIDATES[slot].first()
    }

    /** 실제 앱 라벨. 미설치면 역할 이름(미설치) */
    fun labelForSlot(ctx: Context, slot: Int, pkg: String): String {
        if (isInstalled(ctx, pkg)) {
            val label = appLabel(ctx, pkg)
            if (label.isNotBlank()) return label
        }
        val role = if (slot in ROLE_NAMES.indices) ROLE_NAMES[slot] else "앱"
        return "$role (미설치)"
    }

    fun appLabel(ctx: Context, pkg: String): String {
        return try {
            val pm = ctx.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        } catch (t: Throwable) {
            pkg
        }
    }

    fun loadIconBitmap(ctx: Context, pkg: String, sizePx: Int = 192): Bitmap? {
        if (!isInstalled(ctx, pkg)) return null
        return try {
            val drawable: Drawable = ctx.packageManager.getApplicationIcon(pkg)
            drawableToBitmap(drawable, sizePx)
        } catch (t: Throwable) {
            null
        }
    }

    private fun drawableToBitmap(drawable: Drawable, sizePx: Int): Bitmap {
        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            return drawable.bitmap
        }
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, sizePx, sizePx)
        drawable.draw(canvas)
        return bitmap
    }

    /** 설정 화면 앱 선택 목록: 런처에 나타나는 모든 설치 앱 */
    fun listLaunchableApps(ctx: Context): List<AppEntry> {
        val pm = ctx.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved: List<ResolveInfo> = try {
            pm.queryIntentActivities(launcherIntent, 0)
        } catch (t: Throwable) {
            emptyList()
        }
        val seen = HashSet<String>()
        val out = ArrayList<AppEntry>()
        for (ri in resolved) {
            val pkg = ri.activityInfo?.packageName ?: continue
            if (pkg == ctx.packageName) continue
            if (!seen.add(pkg)) continue
            val label = try {
                ri.loadLabel(pm).toString()
            } catch (t: Throwable) {
                pkg
            }
            out.add(AppEntry(pkg, label))
        }
        out.sortBy { it.label.lowercase(Locale.KOREA) }
        return out
    }
}
