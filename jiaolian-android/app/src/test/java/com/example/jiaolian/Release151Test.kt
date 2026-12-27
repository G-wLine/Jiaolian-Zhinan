package com.example.jiaolian

import org.junit.Test
import org.junit.Assert.*
import org.junit.Before
import org.junit.After

class Release151Test {
    @Before fun setup() { DataStore.testAssets={java.io.File("src/main/assets",it).readText()} }
    @After fun cleanup() { DataStore.testAssets=null }
    @Test fun mergedAndExpandable(){
        val time="20261231130205"
        val e="04"+"0000000001261519"+"0100010026000000"+"0000012C00000000"+time+"290012002900FFFFFFFF"+"00".repeat(6)
        val w="00090000000000012C09413106136857"+time
        val o="270D1B00000001202612012026123103"+"00".repeat(14)
        val h=TripRecords.parse(mapOf("18" to listOf(w),"1E" to listOf(e),"1A" to listOf(o)))
        assertEquals(1,h.count)
        val j=h.journeys.single()
        assertEquals("¥3.00",j.amount)
        assertTrue(listOf("0x18","0x1E","413106136857","0000000001261519","预留字段").all { it in j.raw })
        assertTrue(h.offers.any { "90元" in it.body })
        assertTrue(h.offers.any { "3 次" in it.body && "0x1A" in it.raw })
    }
    @Test fun cashUsesItsOwnFormat(){
        val format="9A039F21039F0206"
        val data="261231130205000000000300"
        assertTrue(TransitCash.decode(format,data.dropLast(2)).isEmpty())
        assertEquals("130205",TransitCash.decode(format,data)["9F21"])
        val cash=TransitCash.read(TripHistory(),"9F4D020B019000"){cmd,_->when(cmd){
            "80CA9F7900" -> "9F79060000000001009000"
            "80CA9F4F00" -> "9F4F08"+format+"9000"
            "00B2015C00" -> data+"9000"
            else -> "6A83"
        }}
        assertEquals("电子现金余额 ¥1.00",cash.notes.single())
        assertEquals("¥3.00",cash.wallet.single().amount)
    }
    @Test fun localShanghai(){
        val raw="0026123113021122332C010A28230000"
        val h=LocalTrips.parse("2000",listOf(Triple("11",1,raw),Triple("11",2,raw)))
        assertTrue("已达" in h.offers.single().body)
        assertEquals("¥3.00",h.wallet.first().amount)
    }
}
