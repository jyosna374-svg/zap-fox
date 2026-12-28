package com.example.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserDropSecurityTest {

  @Test
  fun `opaque unlock token validates only for matching drop and expires`() {
    var now = 1_000_000L
    val security = BrowserDropSecurity(tokenTtlMs = 10_000L, nowMs = { now })

    val token = security.issueUnlockToken("dropA")
    assertEquals(32, token.length)
    assertTrue(security.isValidUnlockToken("dropA", token))
    assertFalse(security.isValidUnlockToken("dropB", token))
    assertFalse(security.isValidUnlockToken("dropA", "wrong"))
    assertFalse(security.isValidUnlockToken("dropA", ""))

    // Different minted tokens are distinct
    val second = security.issueUnlockToken("dropA")
    assertNotEquals(token, second)

    // Expired token is rejected
    now += 10_000L
    assertFalse(security.isValidUnlockToken("dropA", token))
  }

  @Test
  fun `revokeDrop immediately invalidates issued tokens and failure counters`() {
    val security = BrowserDropSecurity(maxFailures = 2, windowMs = 60_000L, nowMs = { 100_000L })
    val tokenA = security.issueUnlockToken("dropA")
    val tokenB = security.issueUnlockToken("dropB")

    security.recordFailure("dropA", "192.168.1.5")
    security.recordFailure("dropA", "192.168.1.5")
    assertTrue(security.retryAfterSeconds("dropA", "192.168.1.5") > 0L)

    security.revokeDrop("dropA")
    assertFalse(security.isValidUnlockToken("dropA", tokenA))
    assertEquals(0L, security.retryAfterSeconds("dropA", "192.168.1.5"))
    assertTrue(security.isValidUnlockToken("dropB", tokenB))
  }

  @Test
  fun `rate limiter locks out after max failures and resets after window or success`() {
    var now = 0L
    val security = BrowserDropSecurity(maxFailures = 5, windowMs = 300_000L, nowMs = { now })

    repeat(4) {
      assertEquals(0L, security.recordFailure("drop1", "10.0.0.2"))
    }
    val retry = security.recordFailure("drop1", "10.0.0.2")
    assertEquals(300L, retry)
    assertEquals(300L, security.retryAfterSeconds("drop1", "10.0.0.2"))
    // Other client IP is unaffected
    assertEquals(0L, security.retryAfterSeconds("drop1", "10.0.0.3"))

    // Clearing failures on success unlocks immediately
    security.clearFailures("drop1", "10.0.0.3")
    now = 150_000L
    assertEquals(150L, security.retryAfterSeconds("drop1", "10.0.0.2"))
    now = 300_000L
    assertEquals(0L, security.retryAfterSeconds("drop1", "10.0.0.2"))
  }

  @Test
  fun `constantTimeEquals matches exact strings only`() {
    val security = BrowserDropSecurity()
    assertTrue(security.constantTimeEquals("4829", "4829"))
    assertFalse(security.constantTimeEquals("4829", "4820"))
    assertFalse(security.constantTimeEquals("4829", "48290"))
    assertFalse(security.constantTimeEquals("4829", ""))
  }
}
