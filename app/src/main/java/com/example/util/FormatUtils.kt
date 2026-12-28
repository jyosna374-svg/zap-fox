package com.example.util

import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.ln
import kotlin.math.pow

object FormatUtils {

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val exp = (ln(bytes.toDouble()) / ln(1024.0)).toInt().coerceAtMost(4)
        val unit = "KMGT"[exp - 1]
        val value = bytes / 1024.0.pow(exp.toDouble())
        return String.format(Locale.US, "%.1f %sB", value, unit)
    }

    fun formatSpeed(bytesPerSec: Long): String {
        if (bytesPerSec <= 0L) return "0.0 MB/s"
        return when {
            bytesPerSec >= 1_048_576L -> String.format(Locale.US, "%.1f MB/s", bytesPerSec / 1_048_576.0)
            bytesPerSec >= 1024L -> String.format(Locale.US, "%.0f KB/s", bytesPerSec / 1024.0)
            else -> "$bytesPerSec B/s"
        }
    }

    fun formatGbpsFromMBps(mbpsBytes: Float): String {
        val bitsPerSec = mbpsBytes * 8f // MB/s -> Mbps
        return if (bitsPerSec >= 1000f) {
            String.format(Locale.US, "%.2f Gbps", bitsPerSec / 1000f)
        } else {
            String.format(Locale.US, "%.0f Mbps", bitsPerSec)
        }
    }

    fun formatEta(remainingBytes: Long, bytesPerSec: Long): String {
        if (bytesPerSec <= 0L || remainingBytes <= 0L) return "--"
        val seconds = (remainingBytes / bytesPerSec).coerceAtLeast(1L)
        return when {
            seconds < 60L -> "${seconds}s"
            seconds < 3600L -> "${seconds / 60}m ${seconds % 60}s"
            else -> "${seconds / 3600}h ${(seconds % 3600) / 60}m"
        }
    }

    fun formatTime(timestamp: Long): String {
        return SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(timestamp))
    }

    fun formatTimestamp(timestamp: Long): String {
        if (timestamp <= 0L) return ""
        val nowCal = Calendar.getInstance()
        val tsCal = Calendar.getInstance().apply { timeInMillis = timestamp }
        val timePart = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(timestamp))
        val sameDay = nowCal.get(Calendar.YEAR) == tsCal.get(Calendar.YEAR) &&
            nowCal.get(Calendar.DAY_OF_YEAR) == tsCal.get(Calendar.DAY_OF_YEAR)
        if (sameDay) return "Today, $timePart"
        val datePart = SimpleDateFormat("MMM d", Locale.getDefault()).format(Date(timestamp))
        return "$datePart, $timePart"
    }

    fun formatDuration(startMs: Long, endMs: Long): String {
        val diffMs = (endMs - startMs).coerceAtLeast(0L)
        if (diffMs < 1_000L) return "<1s"
        val secs = diffMs / 1000.0
        return when {
            secs < 60.0 -> String.format(Locale.US, "%.1fs", secs)
            secs < 3600.0 -> "${(secs / 60).toInt()}m ${(secs % 60).toInt()}s"
            else -> "${(secs / 3600).toInt()}h ${((secs % 3600) / 60).toInt()}m"
        }
    }

    fun formatExpiryRemaining(expiresAt: Long, isPinned: Boolean, now: Long = System.currentTimeMillis()): String {
        if (isPinned) return "Pinned • Kept Forever"
        if (expiresAt <= 0L) return "Kept Forever"
        val remMs = expiresAt - now
        if (remMs <= 0L) return "Expiring soon"
        val remMin = (remMs / 60_000L).coerceAtLeast(1L)
        return when {
            remMin < 60L -> "Expires in ${remMin}m"
            remMin < 1440L -> "Expires in ${remMin / 60}h"
            else -> "Expires in ${remMin / 1440}d"
        }
    }

    fun validityLabel(hours: Int): String = when (hours) {
        1 -> "1 Hour"
        24 -> "24 Hours"
        168 -> "7 Days"
        else -> "Forever"
    }

    fun sha256Hex(bytes: ByteArray, length: Int = bytes.size): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(bytes, 0, length)
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun sha256Hex(text: String): String = sha256Hex(text.toByteArray(Charsets.UTF_8))

    fun jsonEscape(raw: String): String {
        val sb = StringBuilder(raw.length + 16)
        for (ch in raw) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                else -> {
                    if (ch.code < 0x20) {
                        sb.append(String.format(Locale.US, "\\u%04x", ch.code))
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        return sb.toString()
    }
}
