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
 *
 * v1.0.1 수정:
 * - 소비자용 주문 앱(배달의민족 com.sampleapp, 쿠팡이츠 com.coupang.mobile.eats)은
 *   자동 탐색에서 명시적으로 제외한다. (절대 자동 선택되지 않음)
 * - 배민커넥트는 공식 패키지명 com.woowahan.bros 를 최우선 후보로 확인하고,
 *   라벨 검색도 "배민커넥트 / baeminconnect / 커넥트" 가 들어간 앱만 매칭한다.
 * - 쿠팡이츠 배달파트너는 "쿠팡이츠 배달파트너 / 배달파트너 / courier" 로만 엄격 매칭한다.
 * - v1.0.0 에서 소비자 앱이 자동 저장돼 있었다면 첫 실행 시 한 번 다시 탐색한다.
 */
object AppDiscovery {

    data class AppEntry(val packageName: String, val label: String)

    /** 슬롯: 0=짝1 A(배민커넥트), 1=짝1 B(카카오맵), 2=짝2 A(쿠팡이츠 배달파트너), 3=짝2 B(카카오내비) */
    val ROLE_NAMES = listOf("배민커넥트", "카카오맵", "쿠팡이츠 배달파트너", "카카오내비")

    val SLOT_HINTS = listOf(
        "짝 1 · A 앱 (기본 배민커넥트)",
        "짝 1 · B 앱 (기본 카카오맵)",
        "짝 2 · A 앱 (기본 쿠팡이츠 배달파트너)",
        "짝 2 · B 앱 (기본 카카오내비)"
    )

    /**
     * 자동 탐색에서 절대 잡으면 안 되는 소비자용 앱 패키지 (명시적 제외 목록).
     * - com.sampleapp : 배달의민족 (소비자 주문 앱)
     * - com.coupang.mobile.eats : 쿠팡이츠 (소비자 주문 앱)
     * (쿠팡이츠 배달파트너는 com.coupang.mobile.eats.courier 로, 정확히 일치하는 것만 제외한다)
     */
    val EXCLUDED_PACKAGES = setOf(
        "com.sampleapp",
        "com.coupang.mobile.eats"
    )

    /** 소비자 앱의 앱 이름(공백 제거) — 라벨이 이것과 정확히 같으면 자동 매칭하지 않는다 */
    private val CONSUMER_LABELS = setOf("배달의민족", "쿠팡이츠", "배민")

    /** 대표 패키지명 후보 (버전별로 다를 수 있어 여러 개를 순서대로 확인) */
    val DEFAULT_CANDIDATES = listOf(
        // 배민커넥트(라이더용) — Google Play 공식 패키지명은 com.woowahan.bros
        listOf("com.woowahan.bros", "com.woowa.baeminconnect", "com.woowahan.rider"),
        listOf("net.daum.android.map"),
        // 쿠팡이츠 배달파트너(라이더용) — 소비자용 com.coupang.mobile.eats 는 제외
        listOf("com.coupang.mobile.eats.courier", "com.coupang.mobile.eats.delivery"),
        listOf("com.locnall.KimGiSa")
    )

    /**
     * PackageManager 앱 라벨 검색 키워드 (공백 제거 후 부분 일치, 앞선 키워드 우선).
     * 라틴 문자 키워드(baeminconnect, courier)는 패키지명에서도 확인한다.
     */
    val DEFAULT_KEYWORDS = listOf(
        // 배민커넥트만 매칭. "배달의민족" 같은 소비자 앱 키워드는 넣지 않는다.
        listOf("배민커넥트", "baeminconnect", "커넥트"),
        listOf("카카오맵"),
        // 쿠팡이츠 배달파트너만 매칭. 단순 "쿠팡이츠"(소비자 앱)는 넣지 않는다.
        listOf("쿠팡이츠배달파트너", "배달파트너", "courier", "쿠팡이츠커넥트", "쿠팡이츠라이트"),
        listOf("카카오내비")
    )

    fun isExcluded(pkg: String): Boolean = EXCLUDED_PACKAGES.contains(pkg)

    fun isInstalled(ctx: Context, pkg: String): Boolean {
        if (pkg.isBlank()) return false
        return try {
            ctx.packageManager.getPackageInfo(pkg, 0)
            true
        } catch (t: Throwable) {
            false
        }
    }

    private fun normalize(s: String): String = s.replace(" ", "").lowercase(Locale.KOREA)

    private fun isAscii(s: String): Boolean = s.all { it.code < 128 }

    /** 패키지명 후보 → 앱 라벨 검색 순으로 실제 설치된 패키지를 찾는다. 없으면 null */
    fun detectForSlot(ctx: Context, slot: Int): String? {
        if (slot !in 0..3) return null
        for (candidate in DEFAULT_CANDIDATES[slot]) {
            if (isExcluded(candidate)) continue
            if (isInstalled(ctx, candidate)) return candidate
        }
        val pm = ctx.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved: List<ResolveInfo> = try {
            pm.queryIntentActivities(launcherIntent, 0)
        } catch (t: Throwable) {
            emptyList()
        }
        // (패키지명, 공백 제거 소문자 라벨, 소문자 패키지명)
        val entries = ArrayList<Triple<String, String, String>>()
        for (ri in resolved) {
            val pkg = ri.activityInfo?.packageName ?: continue
            if (pkg == ctx.packageName) continue
            if (isExcluded(pkg)) continue
            val label = try {
                ri.loadLabel(pm).toString()
            } catch (t: Throwable) {
                ""
            }
            val normLabel = normalize(label)
            // 소비자용 주문 앱 라벨은 키워드와 무관하게 건너뛴다
            if (CONSUMER_LABELS.contains(normLabel)) continue
            entries.add(Triple(pkg, normLabel, pkg.lowercase(Locale.KOREA)))
        }
        for (keyword in DEFAULT_KEYWORDS[slot]) {
            val target = normalize(keyword)
            if (target.isBlank()) continue
            val hit = entries.firstOrNull { e ->
                e.second.contains(target) || (isAscii(target) && e.third.contains(target))
            }
            if (hit != null) return hit.first
        }
        return null
    }

    /**
     * 슬롯에 설정된 패키지를 돌려준다.
     * - 사용자가 직접 고른 앱(manual=true)은 그대로 사용 (소비자 앱을 일부러 고른 경우도 존중)
     * - 저장된 패키지가 설치되어 있고 제외 목록에 없으면 그대로 사용
     * - 저장값이 없거나, 미설치거나, 제외 목록(소비자 앱)이면 자동 탐색 → 찾으면 저장 후 사용
     * - 그래도 못 찾으면 저장값(제외 목록이 아닌 경우) 또는 기본 후보 첫 번째를 돌려줌(미설치 안내용)
     */
    fun resolveSlot(ctx: Context, prefs: SharedPreferences, slot: Int): String {
        val key = Prefs.slotKey(slot)
        val manual = Prefs.isManual(prefs, slot)
        val saved = prefs.getString(key, "") ?: ""
        if (saved.isNotBlank()) {
            if (isExcluded(saved) && !manual) {
                // 잘못 저장된 소비자 앱 값은 버리고 다시 탐색한다
                prefs.edit().remove(key).apply()
            } else if (isInstalled(ctx, saved)) {
                return saved
            }
        }
        val detected = detectForSlot(ctx, slot)
        if (detected != null) {
            val cur = prefs.getString(key, "") ?: ""
            if (detected != cur) prefs.edit().putString(key, detected).apply()
            return detected
        }
        val remain = prefs.getString(key, "") ?: ""
        if (remain.isNotBlank() && (!isExcluded(remain) || manual)) return remain
        return DEFAULT_CANDIDATES[slot].first()
    }

    /**
     * v1.0.0 → v1.0.1 안전 마이그레이션 (앱당 딱 한 번).
     * v1.0.0 은 소비자용 앱(배달의민족 com.sampleapp, 쿠팡이츠 com.coupang.mobile.eats)을
     * 배달 앱 슬롯에 자동 저장하는 버그가 있었다.
     * - 소비자 앱이 자동 저장돼 있던 슬롯(0=짝1 A, 2=짝2 A)은 값을 비우고 다시 탐색한다.
     * - 사용자가 직접 고른 슬롯(manual=true)은 건드리지 않는다.
     * - 결과 안내 문구를 돌려주고, 설정 화면에서 한 번 보여 줄 수 있게 Prefs 에도 저장한다.
     */
    fun migrateV101(ctx: Context, prefs: SharedPreferences): String {
        if (prefs.getBoolean(Prefs.KEY_MIGRATED_V101, false)) return ""
        val notes = ArrayList<String>()
        for (slot in intArrayOf(0, 2)) {
            val key = Prefs.slotKey(slot)
            val saved = prefs.getString(key, "") ?: ""
            if (saved.isBlank() || !isExcluded(saved)) continue
            if (Prefs.isManual(prefs, slot)) continue // 직접 고른 앱은 존중
            val pairNo = slot / 2 + 1
            val oldLabel = appLabel(ctx, saved)
            val oldName = if (oldLabel.isNotBlank() && oldLabel != saved) oldLabel else "이전 앱"
            prefs.edit().remove(key).putBoolean(Prefs.manualKey(slot), false).apply()
            val detected = detectForSlot(ctx, slot)
            if (detected != null) {
                prefs.edit()
                    .putString(key, detected)
                    .putBoolean(Prefs.manualKey(slot), false)
                    .apply()
                val newLabel = appLabel(ctx, detected)
                notes.add(
                    "버튼 $pairNo · A 앱: 소비자용 '$oldName'($saved) → '$newLabel'($detected)로 다시 찾았어요."
                )
            } else {
                notes.add(
                    "버튼 $pairNo · A 앱: 소비자용 '$oldName'($saved)은 잘못된 앱이라 비웠어요. " +
                        "${ROLE_NAMES[slot]} 앱을 자동으로 찾지 못했으니 설정에서 앱 카드를 눌러 직접 골라 주세요."
                )
            }
        }
        val note = notes.joinToString("\n")
        val ed = prefs.edit().putBoolean(Prefs.KEY_MIGRATED_V101, true)
        if (note.isNotBlank()) ed.putString(Prefs.KEY_MIGRATION_NOTE_V101, note)
        ed.apply()
        return note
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
