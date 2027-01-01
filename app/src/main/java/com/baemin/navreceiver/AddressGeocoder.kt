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
 * 주소/장소명 → (위도, 경도) 변환. 최대 1건만 조회한다.
 *
 * - Android 13(API 33)+ : GeocodeListener 비동기 API를 메인 스레드에서 호출하고 최대 3초 대기
 * - Android 12 이하      : Geocoder.getFromLocationName() 동기 API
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

    private fun resolveSync(context: Context, query: String): Pair<Double, Double>? {
        if (!Geocoder.isPresent()) return null
        val geocoder = Geocoder(context, Locale.KOREA)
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

    private fun validCoords(a: Address?): Pair<Double, Double>? {
        if (a == null) return null
        val lat = a.latitude
        val lng = a.longitude
        if (lat.isNaN() || lng.isNaN()) return null
        if (lat == 0.0 && lng == 0.0) return null
        return Pair(lat, lng)
    }
}
