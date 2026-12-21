package com.example.jiaolian

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class VerifiedUpdateTransferTest {
    private val allowed = setOf("api.cnb.cool", "download.example.org")

    @Test fun tokenCannotInjectRequestHeaders() {
        org.junit.Assert.assertTrue(CnbUpdateTokenStore.valid("abc123456789-_.~"))
        org.junit.Assert.assertFalse(CnbUpdateTokenStore.valid("Bearer abc123456789"))
        org.junit.Assert.assertFalse(CnbUpdateTokenStore.valid("abc123456789\r\nX: leak"))
        org.junit.Assert.assertFalse(CnbUpdateTokenStore.valid("abc"))
        org.junit.Assert.assertFalse(CnbUpdateTokenStore.valid("x".repeat(513)))
    }

    @Test fun acceptsOnlyAllowlistedHttpsOrigins() {
        assertEquals("api.cnb.cool", VerifiedUpdateTransfer.cleanUri(
            "https://api.cnb.cool/owner/repo/-/releases/download/test/demo.apk", allowed
        ).host)
        listOf(
            "http://api.cnb.cool/demo.apk",
            "https://api.cnb.cool.attacker.example/demo.apk",
            "https://api.cnb.cool@download.example.org/demo.apk",
            "https://api.cnb.cool:444/demo.apk",
            "https://api.cnb.cool/demo.apk#fragment",
            "//api.cnb.cool/demo.apk"
        ).forEach { raw ->
            try {
                VerifiedUpdateTransfer.cleanUri(raw, allowed)
                fail("Unexpected accepted origin: $raw")
            } catch (failure: VerifiedUpdateTransfer.Failure) {
                assertEquals(VerifiedUpdateTransfer.Reason.INVALID_SOURCE, failure.reason)
            }
        }
    }
}
