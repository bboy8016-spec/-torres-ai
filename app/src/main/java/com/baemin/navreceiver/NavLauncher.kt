package com.baemin.navreceiver

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import org.json.JSONObject

/**
 * 내비게이션 실행 모듈: 티맵 · 카카오내비 · 네이버지도.
 * 토레스 AI v2에서 검증한 인텐트 형식을 그대로 사용합니다.
 *
 * 좌표(위도·경도)가 있으면 각 앱의 길안내 딥링크로 목적지까지 바로 안내하고,
 * 좌표가 없으면 검색어 전달(티맵 tmap://search, 네이버 nmap://search)로 대체합니다.
 * 카카오내비는 검색어 전달 스킴이 없어 geo: 검색(카카오내비 패키지 지정) → 일반 geo: →
 * 빈 앱 열기 순으로 시도합니다.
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

    /**
     * 실행 계획. primary(intent) 실행이 실패하면 backup(geo: 좌표 등)을 한 번 더 시도합니다.
     * method는 최근 수신 기록에 남기는 "실제 사용한 앱·방식" 표기입니다.
     */
    data class LaunchPlan(
        val intent: Intent,
        val description: String,
        val method: String = "",
        val backup: Intent? = null,
        val backupMethod: String = ""
    )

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

    /** 수신 기록용 좌표 표기: 소수점 셋째 자리까지 (예: 36.657,127.488) */
    fun formatCoords(lat: Double, lng: Double): String = "${fmtCoord(lat)},${fmtCoord(lng)}"

    private fun fmtCoord(v: Double): String =
        (Math.round(v * 1000.0).toDouble() / 1000.0).toString()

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
            return buildCoordsPlan(context, query, lat, lng, preferred)
        }
        if (query.isBlank()) return null
        return buildQueryPlan(context, query, preferred)
    }

    /** 좌표가 있을 때: 기본 내비 → (카카오내비 geo:) → 다른 내비 → geo: 좌표 순으로 길안내를 시도한다. */
    private fun buildCoordsPlan(
        context: Context,
        query: String,
        lat: Double,
        lng: Double,
        preferred: String
    ): LaunchPlan {
        val coordText = formatCoords(lat, lng)
        val destLabel = query.ifBlank { "목적지" }
        val geoUrl = "geo:${lat},${lng}?q=${Uri.encode("${lat},${lng}(${destLabel})")}"
        val geoPlain = Intent(Intent.ACTION_VIEW, Uri.parse(geoUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val backupLabel = "geo: 좌표(${coordText})"

        if (preferred == APP_KAKAO) {
            val kakaoPkg = firstInstalledPackage(context, APP_KAKAO)
            if (kakaoPkg != null) {
                // 카카오내비 딥링크(kakaonavi-sdk)는 앱 버전에 따라 처리하지 않을 수 있으므로
                // 받아 줄 액티비티가 실제로 있는지 확인한 뒤에만 사용한다.
                val sdkIntent = coordsIntent(APP_KAKAO, destLabel, lat, lng, kakaoPkg)
                if (sdkIntent != null && resolves(context, sdkIntent)) {
                    return LaunchPlan(
                        sdkIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        "카카오내비로 '${destLabel}' 경로 안내를 실행합니다.",
                        methodCoords(APP_KAKAO),
                        geoPlain,
                        backupLabel
                    )
                }
                // 딥링크를 받지 못하는 기기: 카카오내비 패키지로 geo: 좌표를 넘겨 본다.
                val geoKakao = Intent(Intent.ACTION_VIEW, Uri.parse(geoUrl)).setPackage(kakaoPkg)
                if (resolves(context, geoKakao)) {
                    return LaunchPlan(
                        geoKakao.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        "카카오내비에서 '${destLabel}' 위치를 열었습니다. (kakaonavi-sdk 딥링크를 받지 못해 geo:로 대체)",
                        "카카오내비 geo: 좌표(${coordText})",
                        geoPlain,
                        backupLabel
                    )
                }
            }
        }

        val order = listOf(preferred) + listOf(APP_KAKAO, APP_TMAP, APP_NAVER).filter { it != preferred }
        for ((index, app) in order.withIndex()) {
            val pkg = firstInstalledPackage(context, app) ?: continue
            val it = coordsIntent(app, destLabel, lat, lng, pkg) ?: continue
            if (app == APP_KAKAO && !resolves(context, it)) continue
            val note = if (index == 0) "" else " (${labelOf(preferred)} 대체)"
            return LaunchPlan(
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                "${labelOf(app)}로 '${destLabel}' 경로 안내를 실행합니다.${note}",
                methodCoords(app),
                geoPlain,
                backupLabel
            )
        }
        return LaunchPlan(
            geoPlain,
            "기본 지도 앱으로 '${destLabel}' 위치를 엽니다. (내비 앱을 찾지 못함)",
            backupLabel
        )
    }

    /** 좌표가 없을 때: 검색어 전달 → 앱 열기 → geo: 검색 순으로 시도한다. */
    private fun buildQueryPlan(context: Context, query: String, preferred: String): LaunchPlan? {
        val geoUri = Uri.parse("geo:0,0?q=${Uri.encode(query)}")
        val installedKakao = firstInstalledPackage(context, APP_KAKAO)

        if (preferred == APP_KAKAO) {
            // 1) 카카오내비 패키지를 지정한 geo: 검색 (카카오내비가 geo:를 받을 때)
            val geoKakao = Intent(Intent.ACTION_VIEW, geoUri).setPackage(installedKakao ?: PKG_KAKAO)
            if (resolves(context, geoKakao)) {
                return LaunchPlan(
                    geoKakao.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    "카카오내비에서 '${query}'을(를) 검색했습니다. 결과에서 목적지를 눌러 길안내를 시작하세요.",
                    "카카오내비 geo: 검색(패키지 지정)"
                )
            }
            // 2) 일반 geo: — 기본 지도 앱/선택창에서 카카오내비를 고를 수 있게
            val geoPlain = Intent(Intent.ACTION_VIEW, geoUri)
            if (resolves(context, geoPlain)) {
                return LaunchPlan(
                    geoPlain.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    "지도 앱에서 '${query}'을(를) 검색했습니다. (카카오내비가 geo: 검색을 받지 않아 기본 지도/선택창으로 열었습니다)",
                    "geo: 검색(일반)"
                )
            }
            // 3) 마지막으로 카카오내비 앱만 열기
            if (installedKakao != null) {
                val open = context.packageManager.getLaunchIntentForPackage(installedKakao)
                if (open != null) {
                    return LaunchPlan(
                        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        "카카오내비 앱을 열었습니다. 검색창에서 '${query}'을(를) 찾아 주세요.",
                        "카카오내비 앱만 열기"
                    )
                }
            }
        }

        val pkg = firstInstalledPackage(context, preferred)
        if (pkg != null) {
            val it = queryIntent(preferred, query, pkg)
            if (it != null && resolves(context, it)) {
                return LaunchPlan(
                    it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    "${labelOf(preferred)}에서 '${query}'을(를) 검색했습니다. 결과에서 목적지를 눌러 길안내를 시작하세요.",
                    methodQuery(preferred)
                )
            }
        }
        for (other in listOf(APP_TMAP, APP_NAVER)) {
            if (other == preferred) continue
            val otherPkg = firstInstalledPackage(context, other) ?: continue
            val it = queryIntent(other, query, otherPkg) ?: continue
            if (!resolves(context, it)) continue
            return LaunchPlan(
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                "${labelOf(other)}에서 '${query}'을(를) 검색했습니다. 결과에서 목적지를 눌러 길안내를 시작하세요.",
                "${methodQuery(other)} (대체)"
            )
        }
        return LaunchPlan(
            Intent(Intent.ACTION_VIEW, geoUri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            "기본 지도 앱에서 '${query}'을(를) 검색했습니다.",
            "geo: 검색(일반)"
        )
    }

    /** 계획을 실행한다. 대표 인텐트가 실패하면 백업(geo: 좌표)을 한 번 더 시도한다. */
    fun launch(context: Context, plan: LaunchPlan): NavResult {
        val first = launchIntent(context, plan.intent)
        if (first.launched) return first
        val backup = plan.backup ?: return first
        val second = launchIntent(context, backup)
        return if (second.launched) {
            NavResult(true, "대표 실행 실패 → ${plan.backupMethod}로 대체 실행")
        } else {
            NavResult(false, "${first.message} · 대체 실행도 실패: ${second.message}")
        }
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

    private fun methodCoords(app: String): String = when (app) {
        APP_TMAP -> "티맵 좌표 길안내(tmap://route)"
        APP_KAKAO -> "카카오내비 좌표 길안내(kakaonavi-sdk://navigate)"
        APP_NAVER -> "네이버지도 좌표 길안내(nmap://route/car)"
        else -> "좌표 길안내"
    }

    private fun methodQuery(app: String): String = when (app) {
        APP_TMAP -> "티맵 검색어(tmap://search)"
        APP_NAVER -> "네이버지도 검색어(nmap://search)"
        APP_KAKAO -> "카카오내비 geo: 검색"
        else -> "검색어 전달"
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
                // 카카오내비 길안내 표준 파라미터: destination{name, x=경도, y=위도}, option{coord_type:"wgs84"}
                // 카카오내비는 destination.name이 빈 문자열이면 내비게이션 인텐트를 조용히 무시하므로
                // 어떤 경우에도 비어 있지 않은 이름을 넘긴다.
                val safeName = name.trim().ifBlank { "목적지" }
                val param = JSONObject().apply {
                    put("destination", JSONObject().apply {
                        put("name", safeName)
                        put("x", lon)
                        put("y", lat)
                    })
                    put("option", JSONObject().apply { put("coord_type", "wgs84") })
                }.toString()
                val encoded = Uri.encode(param)
                Intent(Intent.ACTION_VIEW, Uri.parse("kakaonavi-sdk://navigate?param=${encoded}")).setPackage(pkg)
            }
            else -> null
        }
    }

    /** startActivity가 실제로 갈 수 있는 인텐트인지 미리 확인 (패키지 가시성 설정은 manifest <queries> 참고). */
    private fun resolves(context: Context, intent: Intent): Boolean {
        return try {
            context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY) != null
        } catch (_: Throwable) {
            false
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
