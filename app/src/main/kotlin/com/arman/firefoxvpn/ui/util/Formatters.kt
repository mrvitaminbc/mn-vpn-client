package com.arman.firefoxvpn.ui.util

import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs

object Formatters {
    fun ltr(s: String): String = "\u2066$s\u2069"

    fun maskEmail(email: String): String {
        val at = email.indexOf('@')
        val name = if (at < 0) email else email.substring(0, at)
        val domain = if (at < 0) "" else email.substring(at)
        val shown = when {
            name.isEmpty() -> ""
            name.length < 4 -> name.take(1)
            else -> name.take(2)
        }
        return "$shown•••••$domain"
    }

    fun formatBytes(bytes: Long): String {
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var value = bytes.coerceAtLeast(0L).toDouble()
        var unit = 0
        while (value >= 1024.0 && unit < units.lastIndex) {
            value /= 1024.0
            unit++
        }
        val text = if (unit == 0 || value >= 100.0) {
            String.format(Locale.US, "%.0f %s", value, units[unit])
        } else {
            String.format(Locale.US, "%.1f %s", value, units[unit])
        }
        return ltr(text)
    }

    fun formatRate(bytesPerSec: Long): String {
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var value = bytesPerSec.coerceAtLeast(0L).toDouble()
        var unit = 0
        while (value >= 1024.0 && unit < units.lastIndex) {
            value /= 1024.0
            unit++
        }
        val text = if (unit == 0 || value >= 100.0) {
            String.format(Locale.US, "%.0f %s/s", value, units[unit])
        } else {
            String.format(Locale.US, "%.1f %s/s", value, units[unit])
        }
        return ltr(text)
    }

    fun foldForSearch(text: String): String = text
        .lowercase(Locale.getDefault())
        .trim()
        .replace('\u064A', '\u06CC')
        .replace('\u0643', '\u06A9')
        .replace('\u200C', ' ')

    fun formatTime(ms: Long): String =
        SimpleDateFormat("HH:mm", Locale.US).format(Date(ms))

    fun formatShortDate(ms: Long, localeCode: String = "en"): String {
        if (localeCode == "fa") {
            val cal = Calendar.getInstance().apply { timeInMillis = ms }
            val j = toJalali(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH))
            return "${persianDigits(j.third.toString())} ${jalaliMonths[j.second - 1]}"
        }
        return DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.forLanguageTag(localeCode)).format(Date(ms))
    }

    fun formatSince(ms: Long, nowMs: Long = System.currentTimeMillis()): String {
        val diffSec = ((nowMs - ms) / 1000L).coerceAtLeast(0L)
        val min = diffSec / 60L
        val hrs = min / 60L
        val days = hrs / 24L
        return when {
            min < 1 -> "just now"
            min < 60 -> "$min min ago"
            hrs < 24 -> "$hrs h ago"
            days == 1L -> "1 day ago"
            else -> "$days days ago"
        }
    }

    fun formatDuration(seconds: Int): String {
        val s = seconds.coerceAtLeast(0)
        val d = s / 86400
        val h = (s % 86400) / 3600
        val m = (s % 3600) / 60
        val rem = s % 60
        return when {
            d > 0 -> "${d}d ${h}h"
            h > 0 -> "${h}h ${m}m"
            m > 0 -> "${m}m ${rem}s"
            else -> "${rem}s"
        }
    }

    fun persianDigits(s: String): String = buildString {
        for (ch in s) {
            if (ch in '0'..'9') append((0x06F0 + (ch - '0')).toChar()) else append(ch)
        }
    }

    private val jalaliMonths = arrayOf(
        "فروردین", "اردیبهشت", "خرداد", "تیر", "مرداد", "شهریور",
        "مهر", "آبان", "آذر", "دی", "بهمن", "اسفند",
    )

    private fun toJalali(gy: Int, gm: Int, gd: Int): Triple<Int, Int, Int> {
        val gdm = intArrayOf(0, 31, 59, 90, 120, 151, 181, 212, 243, 273, 304, 334)
        val gy2 = if (gm > 2) gy + 1 else gy
        var days = 355666 + (365 * gy) + ((gy2 + 3) / 4) - ((gy2 + 99) / 100) + ((gy2 + 399) / 400) + gd + gdm[gm - 1]
        var jy = -1595 + (33 * (days / 12053))
        days %= 12053
        jy += 4 * (days / 1461)
        days %= 1461
        if (days > 365) {
            jy += (days - 1) / 365
            days = (days - 1) % 365
        }
        val jm = if (days < 186) 1 + (days / 31) else 7 + ((days - 186) / 30)
        val jd = 1 + (if (days < 186) days % 31 else (days - 186) % 30)
        return Triple(jy, jm, jd)
    }

    fun splitAddress(address: String): Pair<String, String> {
        var s = address.replace(Regex("\\s"), "")
        val scheme = s.indexOf("://")
        if (scheme >= 0) s = s.substring(scheme + 3)
        if (s.endsWith("/")) s = s.dropLast(1)
        if (s.startsWith("[")) {
            val end = s.indexOf(']')
            if (end < 0) return s.substring(1) to ""
            val rest = s.substring(end + 1)
            return s.substring(1, end) to (if (rest.startsWith(":")) rest.substring(1) else "")
        }
        val colon = s.indexOf(':')
        if (colon < 0 || colon != s.lastIndexOf(':')) return s to ""
        return s.substring(0, colon) to s.substring(colon + 1)
    }

    fun joinAddress(host: String, port: String): String {
        val h = host.replace(Regex("\\s"), "")
        val p = port.replace(Regex("\\s"), "")
        if (h.isEmpty() && p.isEmpty()) return ""
        return if (h.contains(':')) "[$h]:$p" else "$h:$p"
    }

    fun portOf(listen: String): Int? {
        val colon = listen.lastIndexOf(':')
        return if (colon < 0) null else listen.substring(colon + 1).toIntOrNull()
    }

    fun withPort(listen: String, port: Int): String {
        val colon = listen.lastIndexOf(':')
        val host = if (colon < 0) "127.0.0.1" else listen.substring(0, colon).ifEmpty { "127.0.0.1" }
        return "$host:$port"
    }

    fun isHostName(s: String): Boolean = Regex(
        "^(?=.{1,253}\$)([A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?\\.)+[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?\$",
    ).matches(s)

    fun isIpPort(s: String): Boolean {
        val i = s.lastIndexOf(':')
        if (i <= 0) return false
        val port = s.substring(i + 1).toIntOrNull() ?: return false
        if (port !in 1..65535) return false
        var host = s.substring(0, i)
        if (host.startsWith("[") && host.endsWith("]")) {
            host = host.substring(1, host.length - 1)
        } else if (host.contains(':')) {
            return false
        }
        return host.isNotEmpty()
    }
}
