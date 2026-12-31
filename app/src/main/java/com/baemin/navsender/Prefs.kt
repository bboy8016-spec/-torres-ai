package com.baemin.navsender

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

data class HistoryItem(
    val time: Long,
    val transport: String,
    val title: String,
    val detail: String,
    val ok: Boolean
)

class Prefs(context: Context) {
    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("nav_sender", Context.MODE_PRIVATE)

    var useRelay: Boolean
        get() = sp.getBoolean("use_relay", false)
        set(v) { sp.edit().putBoolean("use_relay", v).apply() }

    var btMac: String
        get() = sp.getString("bt_mac", "") ?: ""
        set(v) { sp.edit().putString("bt_mac", v).apply() }

    var btName: String
        get() = sp.getString("bt_name", "") ?: ""
        set(v) { sp.edit().putString("bt_name", v).apply() }

    var relayBase: String
        get() = sp.getString("relay_base", "https://ntfy.sh") ?: "https://ntfy.sh"
        set(v) { sp.edit().putString("relay_base", v).apply() }

    var relayTopic: String
        get() = sp.getString("relay_topic", "") ?: ""
        set(v) { sp.edit().putString("relay_topic", v).apply() }

    var relayPin: String
        get() = sp.getString("relay_pin", "") ?: ""
        set(v) { sp.edit().putString("relay_pin", v).apply() }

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
