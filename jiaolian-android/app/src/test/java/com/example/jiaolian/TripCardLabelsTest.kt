package com.example.jiaolian

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TripCardLabelsTest {
    @Test fun missingFaceDoesNotInventAnAlternateNameButBothViewsAreAvailable() {
        val original=TripCardPack.Names("日照莒县交发","")
        assertEquals("卡片名称",original.label())
        val alternate=original.copy(alternate=true)
        assertEquals("卡面名称",alternate.label())
        assertEquals("日照莒县交发",alternate.value())
        assertTrue(original.sameValue())
    }

    @Test fun directoryShowsDiagnosticsOnlyWhileRawLogRetainsAids() {
        val cash="A000000632010106"
        val wallet="A000000632010105"
        val info=PpseInfo("6F009000","9000",listOf(cash,cash,wallet),emptyMap(),false,emptyMap())
        assertTrue(info.segments.any { it.second=="error" })
        assertFalse(info.segments.any { it.first in setOf("电子现金","电子钱包","交通部电子现金","交通部电子钱包") })
        assertTrue(info.log.contains(cash))
        assertTrue(info.log.contains(wallet))
    }
}
