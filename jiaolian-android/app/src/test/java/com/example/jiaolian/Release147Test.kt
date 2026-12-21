package com.example.jiaolian

import org.junit.Assert.*
import org.junit.Test
import org.junit.Before
import org.junit.After

class Release147Test {
    @Before fun load(){ DataStore.testAssets={ java.io.File("src/main/assets",it).readText() } }
    @After fun reset(){ DataStore.testAssets=null }
    @Test fun dualMianyangUses14(){
        val serial="1234567812345678"
        val mf="00006210"+"00".repeat(16)+serial+"00123420250101"
        val app="00006210"+"00".repeat(8)+serial+"2025010120350101"
        var main=true
        val reader=LocalWallets({cmd,_ -> when(cmd){
            "00A40000023F00" -> {main=true;"9000"}
            "00A40000021001" -> {main=false;"9000"}
            "00B0950000" -> (if(main) mf else app)+"9000"
            "00B0940000" -> "00".repeat(28)+"12349000"
            "805C000204" -> "000000649000"
            else -> "6A82"
        }})
        reader.start()
        reader.fallback("31047808")
        assertEquals("123412345678",reader.cards.getValue("my").number)
        assertTrue(reader.cards.getValue("my").printed)
    }
    @Test fun xiamenKeepsBothPurses(){
        var purse=0
        val reader=LocalWallets({cmd,_ -> when(cmd){
            "00A40000023F00" -> "9000"
            "00B0850000" -> "4000"+"00".repeat(18)+"80100000000000019000"
            "00A4040009A0000000038698070100" -> {purse=1;"9000"}
            "00A4040009A0000000038698070200" -> {purse=2;"9000"}
            "805C000204" -> if(purse==1) "000000649000" else "000000C89000"
            else -> "6A82"
        }})
        reader.start();reader.fallback("31050608")
        assertEquals("¥1.00 / 专用¥2.00",reader.cards.getValue("xm").balance)
        assertNull(reader.city)
    }
    @Test fun logDoesNotShareNumber(){
        val log=ReadLog.view("APDU|地方钱包|读取|9000|00B0950000|12345678123456789000")
        assertFalse(log.clipboard().contains("12345678"))
    }
    @Test fun directory(){
        val dir=PpseInfo("","6A82",emptyList(),emptyMap(),true,emptyMap())
        assertTrue(dir.text.contains("6A82(PPSE未找到)"))
    }
}
