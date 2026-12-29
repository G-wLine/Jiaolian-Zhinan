package com.example.jiaolian

import java.io.File
import com.google.gson.JsonParser
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class TripWalletFarePoliciesTest {
    private var previousAssets:((String)->String)?=null
    @Before fun setUp() {
        previousAssets=DataStore.testAssets
        DataStore.testAssets={ File("src/main/assets",it).readText() }
    }
    @After fun tearDown() { DataStore.testAssets=previousAssets }

    @Test fun cityUnionUsesItsOwnIssuingCityNotTheTransportCityOrItsNumericCode() {
        val rows=TripFarePolicies.fromHistory(TripHistory(issuerCity="1000"),CardPage.CITY_UNION,"2000(上海)")
        assertEquals("上海",rows[0].city)
        assertTrue(rows[1].rows.any { "120分钟" in it.text })
        assertFalse(rows[1].rows.any { "市域外8折" in it.text })
    }

    @Test fun localWalletDoesNotNeedTheTransportApplicationToHaveHistory() {
        val rows=TripFarePolicies.fromHistory(TripHistory(),CardPage("wh","武汉通"))
        assertEquals("武汉",rows[1].city)
        assertTrue(rows[1].rows.isNotEmpty())
    }

    @Test fun unknownNonTransportIssuerDoesNotBorrowTheTransportCity() {
        val rows=TripFarePolicies.fromHistory(TripHistory(issuerCity="1000"),CardPage.CITY_UNION)
        assertEquals("",rows[1].city)
        assertTrue(rows[1].rows.isEmpty())
    }

    @Test fun walletsReferenceSharedBaseAndKeepIndependentOverrides() {
        fun json(path:String)=JsonParser.parseString(File("src/main/assets",path).readText()).asJsonObject
        val mot=json("trip-fare-policies.json")
        (regions.local.keys+setOf("cityUnion","lingnan","octopus")).forEach { wallet ->
            val catalog=json("trip-wallet-fares/$wallet.json")
            assertTrue(catalog.get("sharedBase").asBoolean)
            assertTrue(catalog.getAsJsonObject("cities")!=mot)
            assertTrue(catalog.has("cardTypes"))
        }
    }

    @Test fun monthlyRequiresIssuerAndCardNotJourney() {
        fun rows(city:String,type:String,id:String,org:String="")=
            TripFarePolicies.applicable("transit",city,type,id,org,"20261215")
        assertTrue(rows("1000","01","310477000001").isEmpty())
        assertTrue(rows("2900","02","310477000001").isEmpty())
        assertTrue(rows("2900","01","310477000001","01011000").isEmpty())
        assertEquals("上海",rows("2900","01","310477000001").single().name)
        assertEquals("北京",rows("1000","01","","01011000").single().name)
        assertTrue(rows("2410","01","310489040001").isEmpty())
        assertEquals("重庆",rows("6900","01","31049200001").single().name)
        assertEquals("苏州",rows("3052","01","31048315001").single().name)
        assertTrue(TripFarePolicies.applicable("transit","2900","01","310477000001",date="20261130").isEmpty())
        assertTrue(TripFarePolicies.applicable("lingnan","5810","5600").isEmpty())
        assertEquals("广州",TripFarePolicies.applicable("lingnan","5810","0300").single().name)
    }
    @Test fun policyAndReadDataAreSeparate() {
        val groups=TripFarePolicies.fromHistory(TripHistory(),CardPage("cd","天府通"))
        val text=groups.single { it.title=="适用优惠说明" }.rows.single().text
        assertTrue(groups[1].rows.any { it.text==text })
        assertFalse(groups[2].rows.any { it.text==text })
        val hk=TripFarePolicies.fromHistory(TripHistory(),CardPage.OCTOPUS)
        assertTrue(hk.any { it.title=="政府公共交通补贴" && it.rows.isNotEmpty() })
        assertTrue(hk.last().rows.isEmpty())
    }
    @Test fun passReadsOwnDatesAndHandlesZeroAndFailures() {
        val no="4880100240021828"
        val account="00".repeat(12)+no+"2026120120261231"
        val pass=TianfuPass.read(account,no,"00000000")!!.pass!!
        assertEquals(0,pass.count)
        assertEquals("未生效",pass.status("20261130"))
        assertEquals("有效",pass.status("20261201"))
        assertEquals("有效",pass.status("20261231"))
        assertEquals("已过期",pass.status("20270101"))
        assertNull(TianfuPass.read(account,no,"FFFFFFFF")!!.pass!!.count)
        assertNull(TianfuPass.read(account,no,"")!!.pass!!.count)
        assertEquals(12,TianfuPass.read(account,no,"0000000C")!!.pass!!.count)
        assertNull(TianfuPass.read(account,"1234567890123456","00000000"))
        assertNull(TianfuPass.read(account.dropLast(8)+"20260230",no,"00000000")!!.pass!!.end)
    }

    @Test fun noBorrowingTransitOnlyDiscounts() {
        val metro=TripFarePolicies.fromHistory(TripHistory(),CardPage("metro","武汉地铁储值票"))
        assertTrue(metro[1].rows.isEmpty())
        val wh=TripFarePolicies.fromHistory(TripHistory(),CardPage("wh","武汉通"))
        assertTrue(wh[1].rows.none { "全国交通一卡通" in it.text })
        val student=TripFarePolicies.fromHistory(TripHistory(),CardPage("cd","天府通"),cardType="02")
        assertTrue(student[1].rows.isEmpty())
        assertTrue(student.last().rows.isEmpty())
    }
}
