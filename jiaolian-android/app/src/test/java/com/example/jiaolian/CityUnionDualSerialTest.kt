package com.example.jiaolian

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.Before
import org.junit.After
import java.io.File

class CityUnionDualSerialTest {
    private var previousAssets: ((String) -> String)? = null

    @Before fun useReleaseAssets() {
        previousAssets = DataStore.testAssets
        DataStore.testAssets = { File("src/main/assets", it).readText() }
    }

    @After fun restoreAssetLoader() {
        DataStore.testAssets = previousAssets
    }

    private val raw = "4880012345678901"
    private fun publicData(city: String, serial: String = raw, interchange: String = "0000") =
        "8698" + city + "000000000100" + interchange + serial + "20260101209912310000"

    @Test fun dualCardUsesConfirmedCityPrefixWithoutChangingCardKind() {
        for (city in listOf("3100", "3220")) {
            val data = publicData(city)
            val info = checkNotNull(CityUnionInfo.parse("", data, data, "", ""))
            assertEquals(city + raw.drop(4), info.numberUi(dual = true).serial)
            assertEquals(raw, info.numberUi(dual = false).serial)
            assertEquals("0000(非互通)", info.interchangeId)
            assertEquals(if (city == "3100") "4880(交通部卡)" else "4880(未知卡种)", info.typeText)
        }
    }

    @Test fun yiwuOrdinaryCardKeeps0300AsKindEvenWithoutMf() {
        val serial = "0300123456789012"
        val data = publicData("3220", serial, "3220")
        val info = checkNotNull(CityUnionInfo.parse("", data, data, "", ""))
        assertEquals("3220123456789012", info.numberUi(dual = false).serial)
        assertEquals("3220123456789012", info.numberUi(dual = true).serial)
        assertEquals("0300(未知卡种)", info.typeText)
        assertEquals("3220(义乌互通)", info.interchangeId)
        assertEquals("", info.faceNumber)
        val conflicting = checkNotNull(CityUnionInfo.parse("", data, publicData("3210", serial), "", ""))
        assertEquals("3210", conflicting.cityCode)
        assertEquals("3210"+serial.drop(4), conflicting.numberUi(dual = false).serial)
        val other = publicData("3000", serial)
        assertEquals(serial, checkNotNull(CityUnionInfo.parse("", other, other, "", "")).numberUi(false).serial)
    }

    @Test fun public15WinsIssuerCitySerialAndDates() {
        val selected=publicData("3100","3100012345678901")
        val file=publicData("3220","3220123456789012").replace("8698","8699")
            .replace("20260101","20260202").replace("20991231","20981231")
        val info=checkNotNull(CityUnionInfo.parse("",selected,file,"",""))
        assertEquals("3220",info.cityCode)
        assertEquals("3220123456789012",info.number)
        assertEquals("8699(未核实)",info.issuerDisplay)
        assertEquals("2026-02-02",info.issueDate)
        assertEquals("2098-12-31",info.expiryDate)
        assertEquals(true,info.issueDateConflict.isNotEmpty())
        for(bad in listOf("","0".repeat(60),"F".repeat(60),"AB")) {
            val fallback=checkNotNull(CityUnionInfo.parse("",selected,bad,"",""))
            assertEquals("3100",fallback.cityCode)
            assertEquals("2026-01-01",fallback.issueDate)
        }
    }

    @Test fun alreadyCorrectNumbersAndMissingInterchangeAreNotRewritten() {
        val serial = "3220012345678901"
        val data = publicData("3220", serial, "FFFF")
        assertEquals(serial, checkNotNull(CityUnionInfo.parse("", data, data, "", "")).numberUi(true).serial)
        assertEquals("FFFF", checkNotNull(CityUnionInfo.parse("", data, data, "", "")).interchangeId)
        val missing = checkNotNull(CityUnionInfo.parse("", "", "", "000000009000", "", publicReply = "6A82"))
        assertEquals("未读到(6A82 文件未找到)", missing.interchangeId)
        val other = publicData("3000", raw)
        assertEquals("未核实", checkNotNull(CityUnionInfo.parse("", other, other, "", "")).numberUi(true).serial)
    }
}
