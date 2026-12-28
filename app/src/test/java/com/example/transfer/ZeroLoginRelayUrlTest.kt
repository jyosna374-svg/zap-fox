package com.example.transfer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZeroLoginRelayUrlTest {

  @Test
  fun `normalizeRelayBaseUrl trims slashes and defaults to https`() {
    assertEquals("", ZeroLoginInternetRelay.normalizeRelayBaseUrl("   "))
    assertEquals("https://relay.example.com", ZeroLoginInternetRelay.normalizeRelayBaseUrl("relay.example.com/"))
    assertEquals("https://relay.example.com", ZeroLoginInternetRelay.normalizeRelayBaseUrl("https://relay.example.com///"))
    assertEquals("http://192.168.1.10:8080", ZeroLoginInternetRelay.normalizeRelayBaseUrl("http://192.168.1.10:8080/"))
  }

  @Test
  fun `isValidRelayBaseUrl accepts valid hosts and rejects invalid ones`() {
    assertTrue(ZeroLoginInternetRelay.isValidRelayBaseUrl("https://zapfox-drop.user.workers.dev"))
    assertTrue(ZeroLoginInternetRelay.isValidRelayBaseUrl("zapfox.example.com"))
    assertFalse(ZeroLoginInternetRelay.isValidRelayBaseUrl(""))
    assertFalse(ZeroLoginInternetRelay.isValidRelayBaseUrl("nubb"))
    assertFalse(ZeroLoginInternetRelay.isValidRelayBaseUrl("ftp://relay.example.com"))
  }
}
