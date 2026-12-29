package com.example.jiaolian

import org.junit.Assert.*
import org.junit.Test

class TripVirtualWalletCardsTest {
    @org.junit.Before fun loadCatalog() { DataStore.testAssets={java.io.File("src/main/assets",it).readText()} }
    @org.junit.After fun clearCatalog() { DataStore.testAssets=null }

    @Test fun keepsWuhanElevenAndOnlyAddsAllElevenForCompleteWalletRows() {
        val listed=TripVirtualWalletCards.options("3105140000000000","武汉通")
        assertEquals(
            listOf("华为","小米","OPPO","vivo","苹果","荣耀","三星","华米","小天才","中兴","摩托罗拉"),
            listed.map { it.brand }
        )
        assertEquals(listOf(93,62,52,42,40,36,28,9,2,0,0),listed.map { it.count })
        assertTrue(listed.all { it.names==listOf("武汉(${it.brand})") })
        assertEquals("武汉",TripVirtualWalletCards.seed("3105140011111111","武汉(国际)"))
        assertEquals("武汉(苹果)",TripVirtualWalletCards.seed("3105140011111111","武汉(苹果)"))
        val sh=TripVirtualWalletCards.options("3104770000000000","上海")
        assertEquals(listed.map { it.brand }.toSet()+"魅族",sh.map { it.brand }.toSet())
        assertTrue(sh.last().names.contains("上海(摩托罗拉)"))
        val notInCatalog=TripVirtualWalletCards.options("3104999900000000","示例城市")
        assertTrue(notInCatalog.isEmpty())
        assertEquals(listed,TripVirtualWalletCards.options("","武汉(苹果)"))
    }
    @Test fun partialRowsAddOnlyMarkedBrandsAndKeepAllOriginalBrands() {
        val anz=TripVirtualWalletCards.options("3104830800000000","淮安").map { it.brand }.toSet()
        assertEquals(setOf("小米","华为","荣耀","vivo","三星","移动"),anz)
        val legacy=TripVirtualWalletCards.options("3104880700000000","绍兴一卡通").map { it.brand }.toSet()
        assertEquals(setOf("OPPO","vivo","华米","小米"),legacy)
        val shaoxing=TripVirtualWalletCards.options("3104880700000000","绍兴市民卡").map { it.brand }.toSet()
        assertEquals(setOf("小米","华为","荣耀","vivo","OPPO"),shaoxing)
        val empty=TripVirtualWalletCards.options("3104830000000000","示例城市")
        assertTrue(empty.isEmpty())
    }
    @Test fun exactOriginalWalletNameCanIdentifyVirtualCard() {
        assertTrue(TripVirtualWalletCards.isPublishedVariant("3104770000000000","上海(华为)(双标)(双应用)"))
        assertFalse(TripVirtualWalletCards.isPublishedVariant("3104770000000000","上海"))
        assertFalse(TripVirtualWalletCards.isPublishedVariant("3104770000000000","上海(摩托罗拉)"))
        assertFalse(TripVirtualWalletCards.isPublishedVariant("3104830300000000","上海(华为)(双标)(双应用)"))
    }
    @Test fun rankUsesGlobalCountAndKeepsCanonicalVariantQualifiers() {
        val sh=TripVirtualWalletCards.options("3104770011111111","上海")
        assertEquals(12,sh.size)
        assertEquals("华为",sh.first().brand)
        assertEquals(93,sh.first().count)
        assertTrue(sh.zipWithNext().all { (a,b)->a.count>=b.count })
        assertTrue(sh.first().names.contains("上海(华为)(双标)(双应用)"))
        assertFalse(sh.any { it.brand in listOf("双标","国际","人社") })
    }
}
