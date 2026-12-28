package com.example.util

import org.junit.Assert.assertEquals
import org.junit.Test

class FormatUtilsTest {

  @Test
  fun `formatBytes handles bytes KB MB GB bounds`() {
    assertEquals("0 B", FormatUtils.formatBytes(0L))
    assertEquals("512 B", FormatUtils.formatBytes(512L))
    assertEquals("1.0 KB", FormatUtils.formatBytes(1024L))
    assertEquals("1.0 MB", FormatUtils.formatBytes(1_048_576L))
    assertEquals("1.0 GB", FormatUtils.formatBytes(1_073_741_824L))
  }

  @Test
  fun `formatEta and formatExpiryRemaining handle edge cases`() {
    assertEquals("--", FormatUtils.formatEta(0L, 100L))
    assertEquals("--", FormatUtils.formatEta(100L, 0L))
    assertEquals("10s", FormatUtils.formatEta(1000L, 100L))
    assertEquals("2m 5s", FormatUtils.formatEta(1250L, 10L))

    assertEquals("Pinned • Kept Forever", FormatUtils.formatExpiryRemaining(0L, isPinned = true, now = 0L))
    assertEquals("Kept Forever", FormatUtils.formatExpiryRemaining(0L, isPinned = false, now = 0L))
    assertEquals("Expiring soon", FormatUtils.formatExpiryRemaining(100L, isPinned = false, now = 100L))
    assertEquals("Expires in 15m", FormatUtils.formatExpiryRemaining(15 * 60_000L, isPinned = false, now = 0L))
    assertEquals("Expires in 3h", FormatUtils.formatExpiryRemaining(3 * 3_600_000L, isPinned = false, now = 0L))
  }

  @Test
  fun `sha256Hex matches known digest`() {
    assertEquals(
      "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824",
      FormatUtils.sha256Hex("hello")
    )
  }

  @Test
  fun `jsonEscape escapes quotes backslashes and control characters`() {
    assertEquals("a\\\"b\\\\c\\n\\t\\u0001", FormatUtils.jsonEscape("a\"b\\c\n\t\u0001"))
  }
}
