package com.baemin.navreceiver

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom

data class HistoryItem(
    val time: Long,
    val transport: String,
    val title: String,
    val detail: String,
    val ok: Boolean
)

class Prefs(context: Context) {
    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("nav_receiver", Context.MODE_PRIVATE)

    var useRelay: Boolean
        get() = sp.getBoolean("use_relay", false)
        set(v) { sp.edit().putBoolean("use_relay", v).apply() }

    var relayBase: String
        get() = sp.getString("relay_base", "https://ntfy.sh") ?: "https://ntfy.sh"
        set(v) { sp.edit().putString("relay_base", v).apply() }

    var relayTopic: String
        get() = sp.getString("relay_topic", "") ?: ""
        set(v) { sp.edit().putString("relay_topic", v).apply() }

    var relayPin: String
        get() = sp.getString("relay_pin", "") ?: ""
        set(v) { sp.edit().putString("relay_pin", v).apply() }

    var navMode: String
        get() = sp.getString("nav_mode", "follow") ?: "follow"
        set(v) { sp.edit().putString("nav_mode", v).apply() }

    // 내비 실행 직후 '안내 시작' 버튼 1회 자동 클릭 (접근성 권한을 켰을 때만 실제 동작)
    var autoStart: Boolean
        get() = sp.getBoolean("auto_start", true)
        set(v) { sp.edit().putBoolean("auto_start", v).apply() }

    var wantRunning: Boolean
        get() = sp.getBoolean("want_running", true)
        set(v) { sp.edit().putBoolean("want_running", v).apply() }

    var statusBt: String
        get() = sp.getString("status_bt", "") ?: ""
        set(v) { sp.edit().putString("status_bt", v).apply() }

    var statusRelay: String
        get() = sp.getString("status_relay", "") ?: ""
        set(v) { sp.edit().putString("status_relay", v).apply() }

    var lastReceived: String
        get() = sp.getString("last_received", "") ?: ""
        set(v) { sp.edit().putString("last_received", v).apply() }

    var lastReceivedAt: Long
        get() = sp.getLong("last_received_at", 0L)
        set(v) { sp.edit().putLong("last_received_at", v).apply() }

    fun ensureRelayDefaults() {
        if (relayTopic.isBlank()) relayTopic = newTopic()
        if (relayPin.isBlank()) relayPin = newPin()
    }

    fun newTopic(): String {
        val bytes = ByteArray(8)
        SecureRandom().nextBytes(bytes)
        val sb = StringBuilder("baemin-nav-")
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            sb.append(Integer.toHexString((v shr 4) and 0xF))
            sb.append(Integer.toHexString(v and 0xF))
        }
        return sb.toString()
    }

    fun newPin(): String {
        val n = SecureRandom().nextInt(900000) + 100000
        return n.toString()
    }

    fun addHistory(item: HistoryItem) {
        val arr = JSONArray()
        arr.put(JSONObject().apply {
            put("t", item.time)
            put("tr", item.transport)
            put("ti", item.title)
            put("d", item.detail)
            put("ok", item.ok)
        })
        try {
            val prev = JSONArray(sp.getString("history", "[]") ?: "[]")
            val count = minOf(prev.length(), 9)
            for (i in 0 until count) arr.put(prev.get(i))
        } catch (_: Throwable) {
        }
        sp.edit().putString("history", arr.toString()).apply()
    }

    fun history(): List<HistoryItem> {
        val list = ArrayList<HistoryItem>()
        try {
            val arr = JSONArray(sp.getString("history", "[]") ?: "[]")
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                list.add(
                    HistoryItem(
                        time = o.optLong("t", 0L),
                        transport = o.optString("tr"),
                        title = o.optString("ti"),
                        detail = o.optString("d"),
                        ok = o.optBoolean("ok", true)
                    )
                )
            }
        } catch (_: Throwable) {
        }
        return list
    }
}
