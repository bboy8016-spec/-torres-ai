package com.baemin.navsender

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast

/**
 * 배민커넥트 등 다른 앱에서 '길찾기' 링크(geo:/kakaonavi:/kakaomap/tmap/nmap/https 지도)나
 * 텍스트 공유(ACTION_SEND)를 눌렀을 때, 화면을 전혀 띄우지 않고(투명 테마)
 * 목적지만 읽어 곧바로 엠스틱 4(블루투스 또는 인터넷 중계)로 전달하는 다리 액티비티.
 *
 * 전송은 Activity 수명과 분리된 applicationContext 기반 백그라운드 스레드에서 수행하므로
 * onCreate()에서 바로 finish()해도 전송이 중단되지 않는다.
 */
class ShareBridgeActivity : Activity() {

    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val incoming = intent?.let { Intent(it) }
        finishImmediately()
        dispatch(incoming)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val incoming = Intent(intent)
        finishImmediately()
        dispatch(incoming)
    }

    private fun finishImmediately() {
        try {
            finish()
        } catch (_: Throwable) {
        }
        try {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        } catch (_: Throwable) {
        }
    }

    private fun toast(text: String, long: Boolean = false) {
        try {
            Toast.makeText(applicationContext, text, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
        } catch (_: Throwable) {
        }
    }

    private fun dispatch(intent: Intent?) {
        if (intent == null) return
        val parsed = try {
            DestParser.fromIntent(intent)
        } catch (_: Throwable) {
            null
        }
        if (parsed == null) {
            toast("받은 링크에서 목적지를 읽지 못했습니다.", long = true)
            return
        }
        val appContext: Context = applicationContext
        val prefs = try {
            Prefs(appContext)
        } catch (_: Throwable) {
            toast("송신 앱 설정을 읽지 못했습니다.", long = true)
            return
        }
        val payload = NavPayload(
            id = NavPayload.newId(),
            ts = System.currentTimeMillis(),
            kind = "dest",
            name = parsed.name,
            addr = parsed.addr,
            lat = parsed.lat,
            lng = parsed.lng,
            hint = parsed.hint
        )
        val relay = prefs.useRelay
        if (!relay && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            appContext.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) {
            toast("블루투스 권한이 필요합니다. '배민 내비 송신' 앱을 열어 권한을 허용해 주세요.", long = true)
            return
        }
        val transportLabel = if (relay) "인터넷 중계" else "블루투스"
        val title = payload.name.ifBlank { payload.addr }.ifBlank { "목적지" }

        // Activity를 바로 finish()하므로 applicationContext와 독립 스레드로 전송한다.
        Thread {
            val result = try {
                if (relay) {
                    val topic = prefs.relayTopic
                    val pin = prefs.relayPin
                    if (topic.isEmpty() || pin.isEmpty()) {
                        "인터넷 중계 설정 필요: 주제와 공유 PIN을 입력해 주세요."
                    } else if (!NtfyRelay.validateTopic(topic)) {
                        "주제 형식이 올바르지 않습니다. (영문·숫자·-·_ 1~64자)"
                    } else {
                        val plain = payload.toJson()
                        val enc = Crypto.encrypt(plain, topic, pin)
                        NtfyRelay.publish(prefs.relayBase, topic, enc)
                    }
                } else {
                    val mac = prefs.btMac
                    if (mac.isEmpty()) {
                        "블루투스 대상 기기가 선택되지 않았습니다. 앱에서 엠스틱 4를 선택해 주세요."
                    } else {
                        BluetoothSpp.send(appContext, mac, payload.toJson())
                    }
                }
            } catch (e: Throwable) {
                "전송 오류: ${e.javaClass.simpleName}"
            }
            val ok = result.startsWith("전송 성공")
            val coordText = if (payload.lat != null && payload.lng != null) " · 좌표 ${payload.lat}, ${payload.lng}" else ""
            try {
                prefs.addHistory(
                    HistoryItem(
                        time = System.currentTimeMillis(),
                        transport = transportLabel,
                        title = title,
                        detail = "${result}${coordText}",
                        ok = ok
                    )
                )
            } catch (_: Throwable) {
            }
            mainHandler.post {
                if (ok) {
                    toast("엠스틱으로 전송 완료!")
                } else {
                    toast("전송 실패: $result", long = true)
                }
            }
        }.start()
    }
}
