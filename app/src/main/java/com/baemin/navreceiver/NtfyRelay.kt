package com.baemin.navreceiver

object NtfyRelay {
    fun normalizeBase(raw: String): String {
        var b = raw.trim()
        if (b.isEmpty()) b = "https://ntfy.sh"
        while (b.endsWith("/")) b = b.dropLast(1)
        return b
    }

    fun validateTopic(topic: String): Boolean = Regex("^[A-Za-z0-9_-]{1,64}\$").matches(topic)
}
