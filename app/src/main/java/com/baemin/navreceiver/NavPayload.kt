package com.baemin.navreceiver

import android.content.Intent
import android.net.Uri
import org.json.JSONObject
import java.util.UUID

data class NavPayload(
    val id: String,
    val ts: Long,
    val kind: String,
    val name: String,
    val addr: String,
    val lat: Double?,
    val lng: Double?,
    val hint: String
) {
    fun toJson(): String {
        val o = JSONObject()
        o.put("v", 1)
        o.put("id", id)
        o.put("ts", ts)
        o.put("kind", kind)
        o.put("name", name)
        o.put("addr", addr)
        o.put("lat", lat ?: JSONObject.NULL)
        o.put("lng", lng ?: JSONObject.NULL)
        o.put("hint", hint)
        return o.toString()
    }

    companion object {
        fun newId(): String = UUID.randomUUID().toString()

        fun test(): NavPayload = NavPayload(
            id = newId(),
            ts = System.currentTimeMillis(),
            kind = "test",
            name = "테스트 전송",
            addr = "",
            lat = null,
            lng = null,
            hint = ""
        )

        fun fromJson(raw: String): NavPayload? {
            return try {
                val o = JSONObject(raw)
                NavPayload(
                    id = o.optString("id"),
                    ts = o.optLong("ts", 0L),
                    kind = o.optString("kind", "dest"),
                    name = o.optString("name"),
                    addr = o.optString("addr"),
                    lat = if (o.isNull("lat")) null else o.optDouble("lat").takeIf { !it.isNaN() },
                    lng = if (o.isNull("lng")) null else o.optDouble("lng").takeIf { !it.isNaN() },
                    hint = o.optString("hint")
                )
            } catch (_: Throwable) {
                null
            }
        }
    }
}

object DestParser {
    data class Parsed(
        val name: String,
        val addr: String,
        val lat: Double?,
        val lng: Double?,
        val hint: String
    )

    fun fromIntent(intent: Intent): Parsed? {
        return when (intent.action) {
            Intent.ACTION_VIEW -> intent.data?.let { fromUri(it) }
            Intent.ACTION_SEND -> {
                val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return null
                fromText(text)
            }
            else -> intent.data?.let { fromUri(it) }
        }
    }

    fun fromText(raw: String): Parsed {
        val text = raw.trim()
        if (text.isEmpty()) return Parsed("", "", null, null, "")
        val url = Regex("https?://\\S+").find(text)?.value
        if (url != null) {
            val parsed = fromUri(Uri.parse(url))
            if (parsed != null) return parsed
        }
        if (text.contains("://")) {
            val parsed = fromUri(Uri.parse(text))
            if (parsed != null) return parsed
        }
        val name = if (text.length > 80) text.substring(0, 80) else text
        return Parsed(name, text, null, null, "")
    }

    fun fromUri(uri: Uri): Parsed? {
        val scheme = (uri.scheme ?: "").lowercase()
        val host = (uri.host ?: "").lowercase()
        val hint = when {
            scheme.startsWith("kakaonavi") || scheme.startsWith("kakaomap") || host.contains("kakao") -> "kakao"
            scheme.startsWith("tmap") -> "tmap"
            scheme.startsWith("nmap") || host.contains("naver") -> "naver"
            else -> ""
        }
        var name = ""
        var addr = ""
        var lat: Double? = null
        var lng: Double? = null

        val param = uri.getQueryParameter("param")
        if (!param.isNullOrBlank()) {
            try {
                val o = JSONObject(param)
                val dest = o.optJSONObject("destination")
                if (dest != null) {
                    name = dest.optString("name")
                    lat = optDouble(dest, "y")
                    lng = optDouble(dest, "x")
                }
            } catch (_: Throwable) {
            }
        }

        if (scheme == "geo") {
            val ssp = uri.schemeSpecificPart ?: ""
            val coordPart = ssp.substringBefore("?")
            val parts = coordPart.split(",")
            if (parts.size >= 2) {
                val la = parts[0].trim().toDoubleOrNull()
                val ln = parts[1].trim().toDoubleOrNull()
                if (la != null) lat = la
                if (ln != null) lng = ln
            }
            val q = uri.getQueryParameter("q")
            if (!q.isNullOrBlank()) {
                val m = Regex("^(-?\\d+(?:\\.\\d+)?),(-?\\d+(?:\\.\\d+)?)(?:\\((.*)\\))?\$").find(q.trim())
                if (m != null) {
                    if (lat == null) lat = m.groupValues[1].toDoubleOrNull()
                    if (lng == null) lng = m.groupValues[2].toDoubleOrNull()
                    if (m.groupValues[3].isNotBlank()) name = m.groupValues[3]
                } else {
                    addr = q.trim()
                    if (name.isBlank()) name = q.trim()
                }
            }
        }

        if (lat == null) lat = firstDouble(uri, "dlat", "lat", "y", "goaly", "dest_lat")
        if (lng == null) lng = firstDouble(uri, "dlng", "lng", "lon", "x", "goalx", "dest_lng")

        for (key in listOf("p", "ep", "destination")) {
            val v = uri.getQueryParameter(key) ?: continue
            val m = Regex("^(-?\\d+(?:\\.\\d+)?),(-?\\d+(?:\\.\\d+)?)(?:\\s*\\((.*)\\))?\$").find(v.trim())
            if (m != null) {
                if (lat == null) lat = m.groupValues[1].toDoubleOrNull()
                if (lng == null) lng = m.groupValues[2].toDoubleOrNull()
                if (name.isBlank() && m.groupValues[3].isNotBlank()) name = m.groupValues[3]
            }
        }

        if (name.isBlank()) name = firstString(uri, "dname", "goalname", "name", "title") ?: ""
        if (addr.isBlank()) addr = firstString(uri, "addr", "address", "q", "query") ?: ""
        if (name.isBlank()) name = addr
        if (addr.isBlank()) addr = name
        if (name.isBlank() && lat == null) return null
        val shortName = if (name.length > 80) name.substring(0, 80) else name
        return Parsed(shortName, addr, lat, lng, hint)
    }

    private fun optDouble(o: JSONObject, key: String): Double? {
        if (!o.has(key) || o.isNull(key)) return null
        return when (val v = o.opt(key)) {
            is Number -> v.toDouble()
            is String -> v.toDoubleOrNull()
            else -> null
        }
    }

    private fun firstString(uri: Uri, vararg keys: String): String? {
        for (k in keys) {
            val v = uri.getQueryParameter(k)
            if (!v.isNullOrBlank()) return v.trim()
        }
        return null
    }

    private fun firstDouble(uri: Uri, vararg keys: String): Double? {
        for (k in keys) {
            val v = uri.getQueryParameter(k)
            if (!v.isNullOrBlank()) {
                val d = v.trim().toDoubleOrNull()
                if (d != null) return d
            }
        }
        return null
    }
}
