package com.baemin.navreceiver

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * 주소 변환 모듈.
 *
 * 1) 주소/장소명 → (위도, 경도) 변환. 최대 1건만 조회한다.
 * 2) 좌표 → 주소 역변환(reverse). 이름·주소가 비어 오는 배민 kakaomap:// 링크 보정용.
 *
 * - Android 13(API 33)+ : GeocodeListener 비동기 API를 메인 스레드에서 호출하고 최대 3초 대기
 * - Android 12 이하      : Geocoder 동기 API
 * - 지오코딩 백엔드가 없거나(구글 서비스 미설치 기기 등) 결과 없음/오류/시간 초과면 null
 *
 * 수신 스레드(btLoop / relayLoop)에서 그대로 불러도 되도록 결과를 동기적으로 돌려준다.
 */
object AddressGeocoder {
    private const val TIMEOUT_SECONDS = 3L

    fun resolve(context: Context, query: String): Pair<Double, Double>? {
        val q = query.trim()
        if (q.isEmpty()) return null
        return try {
            val appContext = context.applicationContext ?: context
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                resolveAsync(appContext, q)
            } else {
                resolveSync(appContext, q)
            }
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * 좌표 → 주소 문자열 역변환. 실패·빈 결과·시간 초과면 null.
     * API 33+는 GeocodeListener 비동기(최대 3초), API 32 이하는 동기 호출.
     */
    fun reverse(context: Context, lat: Double, lng: Double): String? {
        if (lat.isNaN() || lng.isNaN()) return null
        if (lat == 0.0 && lng == 0.0) return null
        if (lat < -90.0 || lat > 90.0 || lng < -180.0 || lng > 180.0) return null
        return try {
            val appContext = context.applicationContext ?: context
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                reverseAsync(appContext, lat, lng)
            } else {
                reverseSync(appContext, lat, lng)
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun resolveSync(context: Context, query: String): Pair<Double, Double>? {
        if (!Geocoder.isPresent()) return null
        val geocoder = Geocoder(context, Locale.KOREA)
        @Suppress("DEPRECATION")
        val list: List<Address>? = geocoder.getFromLocationName(query, 1)
        return validCoords(list?.firstOrNull())
    }

    private fun resolveAsync(context: Context, query: String): Pair<Double, Double>? {
        if (!Geocoder.isPresent()) return null
        val geocoder = Geocoder(context, Locale.KOREA)
        val latch = CountDownLatch(1)
        val found = AtomicReference<Pair<Double, Double>?>(null)
        val listener = Geocoder.GeocodeListener { addresses ->
            try {
                if (addresses != null && addresses.isNotEmpty()) {
                    found.set(validCoords(addresses[0]))
                }
            } catch (_: Throwable) {
            } finally {
                latch.countDown()
            }
        }
        try {
            Handler(Looper.getMainLooper()).post {
                try {
                    geocoder.getFromLocationName(query, 1, listener)
                } catch (_: Throwable) {
                    latch.countDown()
                }
            }
        } catch (_: Throwable) {
            return null
        }
        val finished = latch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        return if (finished) found.get() else null
    }

    private fun reverseSync(context: Context, lat: Double, lng: Double): String? {
        if (!Geocoder.isPresent()) return null
        val geocoder = Geocoder(context, Locale.KOREA)
        @Suppress("DEPRECATION")
        val list: List<Address>? = geocoder.getFromLocation(lat, lng, 1)
        return formatAddress(list?.firstOrNull())
    }

    private fun reverseAsync(context: Context, lat: Double, lng: Double): String? {
        if (!Geocoder.isPresent()) return null
        val geocoder = Geocoder(context, Locale.KOREA)
        val latch = CountDownLatch(1)
        val found = AtomicReference<String?>(null)
        val listener = Geocoder.GeocodeListener { addresses ->
            try {
                if (addresses != null && addresses.isNotEmpty()) {
                    found.set(formatAddress(addresses[0]))
                }
            } catch (_: Throwable) {
            } finally {
                latch.countDown()
            }
        }
        try {
            Handler(Looper.getMainLooper()).post {
                try {
                    geocoder.getFromLocation(lat, lng, 1, listener)
                } catch (_: Throwable) {
                    latch.countDown()
                }
            }
        } catch (_: Throwable) {
            return null
        }
        val finished = latch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        return if (finished) found.get() else null
    }

    private fun validCoords(a: Address?): Pair<Double, Double>? {
        if (a == null) return null
        val lat = a.latitude
        val lng = a.longitude
        if (lat.isNaN() || lng.isNaN()) return null
        if (lat == 0.0 && lng == 0.0) return null
        return Pair(lat, lng)
    }

    private fun formatAddress(a: Address?): String? {
        if (a == null) return null
        @Suppress("DEPRECATION")
        val line0 = a.getAddressLine(0)?.trim().orEmpty()
        var text = line0
        if (text.isEmpty()) {
            val parts = ArrayList<String>()
            for (p in listOf(a.adminArea, a.locality, a.subLocality, a.thoroughfare, a.featureName)) {
                val s = p?.trim().orEmpty()
                if (s.isNotEmpty() && !parts.contains(s)) parts.add(s)
            }
            text = parts.joinToString(" ")
        }
        if (text.isEmpty()) return null
        for (prefix in listOf("대한민국 ", "South Korea ", "KR ")) {
            if (text.startsWith(prefix)) {
                text = text.removePrefix(prefix).trim()
                break
            }
        }
        if (text.isEmpty()) return null
        return if (text.length > 120) text.substring(0, 120) else text
    }
}
