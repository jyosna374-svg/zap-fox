package com.example.server

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

/**
 * Security helper for Browser Drop PIN verification, opaque HttpOnly unlock cookies,
 * and per-client-IP brute-force rate limiting.
 */
internal class BrowserDropSecurity(
    private val maxFailures: Int = DEFAULT_MAX_FAILURES,
    private val windowMs: Long = DEFAULT_WINDOW_MS,
    private val tokenTtlMs: Long = DEFAULT_TOKEN_TTL_MS,
    private val nowMs: () -> Long = System::currentTimeMillis
) {
    private val secureRandom = SecureRandom()

    // dropToken -> (unlockToken -> expiresAtMs)
    private val unlockTokens = ConcurrentHashMap<String, ConcurrentHashMap<String, Long>>()

    // "$dropToken|$clientIp" -> rolling timestamps of failed unlock attempts
    private val failureTimestamps = ConcurrentHashMap<String, MutableList<Long>>()

    fun constantTimeEquals(a: String, b: String): Boolean {
        val left = a.toByteArray(Charsets.UTF_8)
        val right = b.toByteArray(Charsets.UTF_8)
        return MessageDigest.isEqual(left, right)
    }

    /**
     * Returns seconds remaining until the client may retry, or 0 if not rate-limited.
     */
    fun retryAfterSeconds(dropToken: String, clientIp: String): Long {
        val key = rateLimitKey(dropToken, clientIp)
        val now = nowMs()
        val list = failureTimestamps[key] ?: return 0L
        synchronized(list) {
            pruneExpiredLocked(list, now)
            if (list.isEmpty()) {
                failureTimestamps.remove(key, list)
                return 0L
            }
            if (list.size < maxFailures) return 0L
            val oldest = list.first()
            val remainingMs = (oldest + windowMs) - now
            return if (remainingMs <= 0L) 0L else (remainingMs + 999L) / 1000L
        }
    }

    /**
     * Records a failed PIN attempt and returns seconds remaining if the client is now locked out.
     */
    fun recordFailure(dropToken: String, clientIp: String): Long {
        val key = rateLimitKey(dropToken, clientIp)
        val now = nowMs()
        val list = failureTimestamps.computeIfAbsent(key) { mutableListOf() }
        synchronized(list) {
            pruneExpiredLocked(list, now)
            list.add(now)
            if (list.size < maxFailures) return 0L
            val oldest = list.first()
            val remainingMs = (oldest + windowMs) - now
            return if (remainingMs <= 0L) 0L else (remainingMs + 999L) / 1000L
        }
    }

    fun clearFailures(dropToken: String, clientIp: String) {
        failureTimestamps.remove(rateLimitKey(dropToken, clientIp))
    }

    /**
     * Mints an opaque 128-bit random session token bound to [dropToken].
     */
    fun issueUnlockToken(dropToken: String): String {
        val bytes = ByteArray(16)
        secureRandom.nextBytes(bytes)
        val token = buildString(bytes.size * 2) {
            for (b in bytes) {
                val v = b.toInt() and 0xFF
                append(HEX_CHARS[v ushr 4])
                append(HEX_CHARS[v and 0x0F])
            }
        }
        val map = unlockTokens.computeIfAbsent(dropToken) { ConcurrentHashMap() }
        val now = nowMs()
        map.entries.removeIf { it.value <= now }
        map[token] = now + tokenTtlMs
        return token
    }

    fun isValidUnlockToken(dropToken: String, suppliedToken: String): Boolean {
        if (suppliedToken.isBlank()) return false
        val map = unlockTokens[dropToken] ?: return false
        val expiresAt = map[suppliedToken] ?: return false
        if (expiresAt <= nowMs()) {
            map.remove(suppliedToken, expiresAt)
            return false
        }
        return true
    }

    /**
     * Invalidates all unlock cookies and failure counters for a single drop (e.g. PIN rotated,
     * PIN toggled, or drop revoked).
     */
    fun revokeDrop(dropToken: String) {
        unlockTokens.remove(dropToken)
        val prefix = "$dropToken|"
        failureTimestamps.keys.removeIf { it.startsWith(prefix) }
    }

    fun clearAll() {
        unlockTokens.clear()
        failureTimestamps.clear()
    }

    private fun pruneExpiredLocked(list: MutableList<Long>, now: Long) {
        val cutoff = now - windowMs
        list.removeAll { it <= cutoff }
    }

    private fun rateLimitKey(dropToken: String, clientIp: String): String = "$dropToken|$clientIp"

    companion object {
        const val DEFAULT_MAX_FAILURES = 5
        const val DEFAULT_WINDOW_MS = 5 * 60_000L
        const val DEFAULT_TOKEN_TTL_MS = 12 * 3_600_000L
        private const val HEX_CHARS = "0123456789abcdef"
    }
}
