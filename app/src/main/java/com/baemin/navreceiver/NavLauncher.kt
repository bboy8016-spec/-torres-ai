package com.baemin.navreceiver

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import org.json.JSONObject
import java.net.URLEncoder

/**
 * 내비게이션 실행 모듈: 티맵 · 카카오내비 · 네이버지도.
 * 토레스 AI v2에서 검증한 인텐트 형식을 그대로 사용합니다.
 */
object NavLauncher {
    const val APP_TMAP = "tmap"
    const val APP_KAKAO = "kakao"
    const val APP_NAVER = "naver"

    private const val PKG_TMAP = "com.skt.tmap.ku"
    private const val PKG_TMAP_LEGACY = "com.skt.skaf.l001mtm091"
    private const val PKG_KAKAO = "com.locnall.KimGiSa"
    private const val PKG_NAVER = "com.nhn.android.nmap"
    private const val APP_NAME = "com.baemin.navreceiver"

    data class NavResult(val launched: Boolean, val message: String)
    data class LaunchPlan(val intent: Intent, val description: String)

    fun labelOf(app: String): String = when (normalizeApp(app)) {
        APP_TMAP -> "티맵"
        APP_KAKAO -> "카카오내비"
        APP_NAVER -> "네이버지도"
        else -> "지도"
    }

    fun normalizeApp(raw: String?): String? {
        val t = (raw ?: "").trim().lowercase().replace(" ", "")
        if (t.isEmpty()) return null
        return when {
            t.contains("티맵") || t.contains("tmap") || t.contains("t맵") -> APP_TMAP
            t.contains("카카오") || t.contains("kakao") || t.contains("김기사") -> APP_KAKAO
            t.contains("네이버") || t.contains("naver") || t.contains("nmap") -> APP_NAVER
            else -> null
        }
    }

    fun buildPlan(
        context: Context,
        name: String,
        addr: String,
        lat: Double?,
        lng: Double?,
        appPreference: String?
    ): LaunchPlan? {
        val query = name.trim().ifBlank { addr.trim() }
        val preferred = normalizeApp(appPreference) ?: APP_TMAP
        if (lat != null && lng != null) {
            val destLabel = query.ifBlank { "${lat}, ${lng}" }
            val pkg = firstInstalledPackage(context, preferred)
            if (pkg != null) {
                val it = coordsIntent(preferred, query, lat, lng, pkg)
                if (it != null) {
                    return LaunchPlan(
                        it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        "${labelOf(preferred)}로 '${destLabel}' 경로 안내를 실행합니다."
                    )
                }
            }
            for (other in listOf(APP_KAKAO, APP_TMAP, APP_NAVER)) {
                if (other == preferred) continue
                val otherPkg = firstInstalledPackage(context, other) ?: continue
                val it = coordsIntent(other, query, lat, lng, otherPkg) ?: continue
                return LaunchPlan(
                    it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    "${labelOf(other)}로 '${destLabel}' 경로 안내를 실행합니다. (${labelOf(preferred)} 앱 없음)"
                )
            }
            val geo = Intent(
                Intent.ACTION_VIEW,
                Uri.parse("geo:${lat},${lng}?q=${Uri.encode("${lat},${lng}(${query})")}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return LaunchPlan(geo, "기본 지도 앱으로 '${destLabel}' 위치를 엽니다. (내비 앱을 찾지 못함)")
        }
        if (query.isBlank()) return null
        val pkg = firstInstalledPackage(context, preferred)
        if (pkg != null) {
            val it = queryIntent(preferred, query, pkg)
            if (it != null) {
                return LaunchPlan(
                    it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    "${labelOf(preferred)}에서 '${query}'을(를) 검색했습니다. 결과에서 목적지를 눌러 길안내를 시작하세요."
                )
            }
            if (preferred == APP_KAKAO) {
                val open = context.packageManager.getLaunchIntentForPackage(pkg)
                if (open != null) {
                    return LaunchPlan(
                        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        "카카오내비 앱을 열었습니다. 검색창에서 '${query}'을(를) 찾아 주세요."
                    )
                }
            }
        }
        for (other in listOf(APP_TMAP, APP_NAVER)) {
            if (other == preferred) continue
            val otherPkg = firstInstalledPackage(context, other) ?: continue
            val it = queryIntent(other, query, otherPkg) ?: continue
            return LaunchPlan(
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                "${labelOf(other)}에서 '${query}'을(를) 검색했습니다. 결과에서 목적지를 눌러 길안내를 시작하세요."
            )
        }
        val geo = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=${Uri.encode(query)}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return LaunchPlan(geo, "기본 지도 앱에서 '${query}'을(를) 검색했습니다.")
    }

    fun launchIntent(context: Context, intent: Intent): NavResult {
        return try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            NavResult(true, "내비 실행 완료")
        } catch (e: ActivityNotFoundException) {
            NavResult(false, "실행할 내비 앱을 찾지 못했습니다.")
        } catch (e: Throwable) {
            NavResult(false, "내비 실행 실패: ${e.javaClass.simpleName}")
        }
    }

    private fun queryIntent(app: String, q: String, pkg: String): Intent? {
        val encoded = Uri.encode(q)
        return when (app) {
            APP_TMAP -> Intent(Intent.ACTION_VIEW, Uri.parse("tmap://search?name=${encoded}"))
                .setPackage(pkg)
            APP_NAVER -> Intent(
                Intent.ACTION_VIEW,
                Uri.parse("nmap://search?query=${encoded}&appname=${APP_NAME}")
            ).setPackage(pkg).addCategory(Intent.CATEGORY_BROWSABLE)
            else -> null
        }
    }

    private fun coordsIntent(app: String, name: String, lat: Double, lon: Double, pkg: String): Intent? {
        val encodedName = Uri.encode(name)
        return when (app) {
            APP_TMAP -> Intent(
                Intent.ACTION_VIEW,
                Uri.parse("tmap://route?referrer=com.skt.Tmap&goalname=${encodedName}&goalx=${lon}&goaly=${lat}")
            ).setPackage(pkg)
            APP_NAVER -> Intent(
                Intent.ACTION_VIEW,
                Uri.parse("nmap://route/car?dlat=${lat}&dlng=${lon}&dname=${encodedName}&appname=${APP_NAME}")
            ).setPackage(pkg).addCategory(Intent.CATEGORY_BROWSABLE)
            APP_KAKAO -> {
                val param = JSONObject().apply {
                    put("destination", JSONObject().apply {
                        put("name", name)
                        put("x", lon)
                        put("y", lat)
                    })
                    put("option", JSONObject().apply { put("coord_type", "wgs84") })
                }.toString()
                val encoded = URLEncoder.encode(param, "UTF-8")
                Intent(Intent.ACTION_VIEW, Uri.parse("kakaonavi-sdk://navigate?param=${encoded}")).setPackage(pkg)
            }
            else -> null
        }
    }

    private fun packagesFor(app: String): List<String> = when (app) {
        APP_TMAP -> listOf(PKG_TMAP, PKG_TMAP_LEGACY)
        APP_KAKAO -> listOf(PKG_KAKAO)
        APP_NAVER -> listOf(PKG_NAVER)
        else -> emptyList()
    }

    private fun firstInstalledPackage(context: Context, app: String): String? {
        val pm = context.packageManager
        for (pkg in packagesFor(app)) {
            try {
                pm.getPackageInfo(pkg, 0)
                return pkg
            } catch (_: PackageManager.NameNotFoundException) {
            } catch (_: Throwable) {
            }
        }
        return null
    }
}
