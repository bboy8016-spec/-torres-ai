package com.baemin.navsender

import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

object NtfyRelay {
    fun normalizeBase(raw: String): String {
        var b = raw.trim()
        if (b.isEmpty()) b = "https://ntfy.sh"
        while (b.endsWith("/")) b = b.dropLast(1)
        return b
    }

    fun validateTopic(topic: String): Boolean = Regex("^[A-Za-z0-9_-]{1,64}\$").matches(topic)

    fun publish(baseRaw: String, topic: String, body: String): String {
        if (!validateTopic(topic)) return "주제 형식이 올바르지 않습니다. (영문·숫자·-·_ 1~64자)"
        val base = normalizeBase(baseRaw)
        var conn: HttpURLConnection? = null
        return try {
            val url = URL("$base/$topic")
            val c = url.openConnection() as HttpURLConnection
            conn = c
            c.requestMethod = "POST"
            c.connectTimeout = 10000
            c.readTimeout = 15000
            c.doOutput = true
            c.setRequestProperty("Content-Type", "text/plain; charset=utf-8")
            c.setRequestProperty("Cache", "no")
            OutputStreamWriter(c.outputStream, Charsets.UTF_8).use { it.write(body) }
            val code = c.responseCode
            if (code in 200..299) "전송 성공 (HTTP $code)" else "중계 서버 오류 (HTTP $code)"
        } catch (e: Throwable) {
            "인터넷 중계 실패: ${e.javaClass.simpleName} ${e.message ?: ""}".trim()
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Throwable) {
            }
        }
    }
}
