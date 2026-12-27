package com.example.jiaolian

import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class WushiRailTest {
    @Before fun setup() { DataStore.testAssets={java.io.File("src/main/assets",it).readText()} }
    @After fun cleanup() { DataStore.testAssets=null }

    private fun tap(kind:String,line:String,gate:String,time:String,city:String="5330",mode:String="0A",
                    money:String="00000000000000C8") =
        kind+"0000010203040506"+mode+line+gate+"000000"+money+time+city+"00".repeat(14)

    @Test fun decodedPreviewJourneyRetainsOriginalCodesAndBalance() {
        val history=TripRecords.parse(mapOf("1E" to listOf(
            tap("04","4111","1504","20261227154105",money="00000AF0000000C8"),
            tap("03","4115","1A02","20261227142211")
        )))
        val ride=history.journeys.single()
        assertEquals("城际铁路",ride.title)
        assertEquals("¥28.00",ride.amount)
        assertEquals("¥2.00",ride.balance)
        assertEquals(listOf("黄冈市","黄冈市"),ride.points.map { it.city })
        assertEquals(listOf("武石","武石"),ride.points.map { it.route })
        assertEquals(listOf("大冶北","武汉东"),ride.points.map { it.station })
        assertEquals(listOf("出站","进站"),ride.points.map { it.role })
        assertEquals(listOf("4号闸机","2号闸机"),ride.points.map { it.wushiGate })
        assertTrue(ride.points[0].raw.contains("41111504000000"))
        assertTrue(ride.points[1].raw.contains("41151A02000000"))
    }

    @Test fun exactlyTheSixSuppliedStationCodesRecognized() {
        val names=listOf("黄冈西","大冶北","黄石北","鄂州","葛店南","武汉东")
        assertEquals(names,(4110..4115).map {
            WushiRail.decode1E("5330",10,"进站","${it}1A02000000")?.station
        })
    }

    @Test fun noGuessOutsideConfirmedModeCityStationAndRole() {
        fun gate(s:String)=TripRecords.parse(mapOf("1E" to listOf(s))).journeys.single().points.single().wushiGate
        val t="20261227154105"
        assertNull(gate(tap("04","4111","1504",t,city="5210")))
        assertNull(gate(tap("04","4111","1504",t,mode="01")))
        assertNull(gate(tap("04","4116","1504",t)))
        assertNull(gate(tap("03","4111","1504",t)))
        assertNull(gate(tap("04","4111","1500",t)))
        assertNull(gate(tap("04","4111","15AF",t)))
    }
}
