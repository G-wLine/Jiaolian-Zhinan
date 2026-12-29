package com.example.jiaolian

import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import com.example.jiaolian.TripTerminalDefaults.Period

class TripTerminalDefaultsTest {
    @Before fun load() { DataStore.testAssets={java.io.File("src/main/assets",it).readText()} }
    @After fun clear() { DataStore.testAssets=null }

    @Test fun jinhuaBusesUse09XOnlyOnNumberedBLinesWithoutConclusiveEvidence() {
        val standard="渤海化学FJZ-09X"
        val other="渤海化学FJZ-215"
        for (route in listOf("B1","Ｂ２路","b 13 路","B1支线")) {
            assertEquals(standard,TripTerminalDefaults.default("3307","金华公交",route))
            val field=TripTerminalDefaults.fieldDefault("3307","33070001",route,"2026-12-29")
            assertEquals(standard,field)
            assertFalse(TripTerminalDefaults.pendingModel(field))
            assertEquals(standard,TripTerminalDefaults.ranked("3307","金华公交",route,"").first().model)
        }
        for (route in listOf("BRT","B站","B","12路","B1站","市政府","")) {
            assertEquals("",TripTerminalDefaults.default("3307","金华公交",route))
        }
        assertEquals("",TripTerminalDefaults.default("3307","33070003","B1路","2026-12-29"))
        assertEquals("",TripTerminalDefaults.default("3307","33070002","B1路","2026-12-29"))
        assertEquals("",TripTerminalDefaults.default("1101","北京公交","B1路"))
        val actual=listOf(TripTerminalDefaults.Sighting(other,listOf(Period(20261229)),1))
        assertEquals(other,TripTerminalDefaults.confirmedModel("33070001","B1路",20261229,actual))
    }

    @Test fun readsWorkbookEvidenceWithoutUsingOtherSystems() {
        assertEquals("华录智达VPS2000",TripTerminalDefaults.default("1101","北京公交","118路","2026-08-31"))
        assertEquals("华录智达VPS2000",TripTerminalDefaults.default("1101","11010001","118路","2026-08-31"))
        assertEquals("",TripTerminalDefaults.default("1201","北京公交","118路"))
        assertEquals("",TripTerminalDefaults.default("1101","北京地铁","118路"))
        assertEquals("",TripTerminalDefaults.default("1401","太原公交","未收录线路"))
        assertTrue("新开普B503" in TripTerminalDefaults.suggestions("1401","太原公交","未收录线路",""))
        assertFalse(TripTerminalDefaults.suggestions("3101","上海公交","1066路","一体机").isEmpty())
        assertTrue(TripTerminalDefaults.suggestions("1101","北京公交","118路","一体机").isEmpty())
    }

    @Test fun exactDayAndStableBracketNeverGuessACutover() {
        val samples=listOf(TripTerminalDefaults.Sighting("A",listOf(Period(20260101,20260103)),2),
            TripTerminalDefaults.Sighting("B",listOf(Period(20260105,20260107)),2))
        assertEquals("A",TripTerminalDefaults.inferred(samples,20260101))
        assertEquals("A",TripTerminalDefaults.inferred(samples,20260102))
        assertEquals("",TripTerminalDefaults.inferred(samples,20260104))
        assertEquals("",TripTerminalDefaults.inferred(samples,20260109))
        assertEquals("",TripTerminalDefaults.inferred(samples,20251231))
        assertEquals("",TripTerminalDefaults.inferred(samples+TripTerminalDefaults.Sighting("C",listOf(Period(20260103)),1),20260103))
        assertEquals("",TripTerminalDefaults.inferred(samples+TripTerminalDefaults.Sighting("C",listOf(Period(20251201),Period(20261231)),2),20260102))
        assertEquals("",TripTerminalDefaults.inferred(samples+TripTerminalDefaults.Sighting("C",listOf(Period(20251201),Period(20261231)),2),20260101))
        assertNull(TripTerminalDefaults.calendarDate("2026-02-29"))
        assertEquals(20240229,TripTerminalDefaults.calendarDate("20240229235900"))
    }

    @Test fun distinctPeriodsDoNotInventAFleetSwitchDate() {
        val seen=TripTerminalDefaults.parseTimeline(
            """{"id":{"city":"0000","name":"样例","routes":{"1路":[["A",[[20260101,20260103],20260109],4],["B",[20260106,20260109],2]]}}}"""
        ).getValue("id").routes.getValue("1路")
        assertEquals("A",TripTerminalDefaults.inferred(seen,20260102))
        assertEquals("",TripTerminalDefaults.inferred(seen,20260104))
        assertEquals("",TripTerminalDefaults.inferred(seen,20260106))
        assertEquals("",TripTerminalDefaults.inferred(seen,20260109))
        assertEquals(listOf("B","A"),TripTerminalDefaults.modelOrder(seen,emptyMap(),20260106))
        assertEquals("实测区间 2026-01-01 至 2026-01-03 / 2026-01-09",
            TripTerminalDefaults.ModelOption("A",seen.first().periods).evidence())
    }

    @Test fun missingModelsAndHistoricalEvidenceAreAccessibleWithScope() {
        assertEquals("启迪公交M6658GD5C-QD",TripTerminalDefaults.default("1101","北京快速公交","侯庄子","2021-12-22"))
        assertEquals("华录智达VPS2000",TripTerminalDefaults.default("1101","北京快速公交","侯庄子","2025-12-02"))
        assertEquals("",TripTerminalDefaults.default("1101","北京快速公交","侯庄子","2023-05-01"))
        assertEquals("",TripTerminalDefaults.default("1101","北京快速公交","侯庄子","2026-12-02"))
        val historical=TripTerminalDefaults.ranked("1101","北京快速公交","侯庄子","","2021-12-22")
        assertEquals(listOf("启迪公交M6658GD5C-QD","华录智达VPS2000"),historical.take(2).map { it.model })
        assertEquals("实测日 2021-12-22",historical.first().evidence())
        assertEquals("启迪公交M6658GD5C-QD",TripTerminalDefaults.default("1101","北京公交","128路","2022-04-14"))
        assertEquals("",TripTerminalDefaults.default("1201","11010001","128路","2022-04-14"))
        assertEquals("",TripTerminalDefaults.default("3101","上海公交","1066路","2026-12-01"))
        assertEquals("",TripTerminalDefaults.default("3101","上海公交","1066路"))
        assertEquals("久誉JY-0712",TripTerminalDefaults.default("3101","上海公交","1066路","2026-11-29"))
        assertEquals(TripTerminalDefaults.ranked("8200","澳门巴士","22路線",""),
            TripTerminalDefaults.ranked("8200","澳門巴士","22路線",""))
    }

    @Test fun suzhouFleetDefaultStartsAtFirstNewOnlyDateAndExcludesSuxiOne() {
        val city="3205"
        val system="苏州公交"
        val model="华捷HJ-G70"
        assertEquals("中慧ZHYTJ001",TripTerminalDefaults.fieldDefault(city,system,"308路","2022-08-06"))
        assertTrue(TripTerminalDefaults.pendingModel(
            TripTerminalDefaults.fieldDefault(city,system,"308路","2022-08-10")))
        assertEquals(model,TripTerminalDefaults.fieldDefault(city,system,"308路","2022-08-11"))
        assertEquals(model,TripTerminalDefaults.fieldDefault(city,system,"未收录线路","2026-12-29"))
        assertEquals(model,TripTerminalDefaults.ranked(city,system,"308路","","2026-12-29").first().model)
        for (place in listOf("苏锡公交1号","苏锡１","苏锡公交 1 号(苏州方向)","")) {
            assertEquals("",TripTerminalDefaults.fieldDefault(city,system,place,"2026-12-29"))
        }
        assertEquals(model,TripTerminalDefaults.fleetDefault("32050001","苏锡公交10号",20220811))
        assertEquals("",TripTerminalDefaults.fleetDefault("32050002","308路",20220811))
        assertEquals("",TripTerminalDefaults.fleetDefault("32020001","308路",20220811))
        assertTrue(TripTerminalDefaults.pendingModel(TripTerminalDefaults.fieldDefault(city,system,"308路","")))
    }

    @Test fun nationwideRankingUsesNearestCalendarDateThenLineFrequencyThenSystemFrequency() {
        val old=TripTerminalDefaults.Sighting("近日期",listOf(Period(20260101)),1)
        val newer=TripTerminalDefaults.Sighting("后来日期",listOf(Period(20260201)),9)
        val frequency=mapOf("系统候选" to 99,"近日期" to 40,"后来日期" to 30)
        assertEquals(listOf("近日期","后来日期","系统候选"),
            TripTerminalDefaults.modelOrder(listOf(old,newer),frequency,20260103))
        val tie=listOf(old,newer.copy(periods=listOf(Period(20260103))))
        assertEquals("后来日期",TripTerminalDefaults.modelOrder(tie,frequency,20260102).first())
        assertEquals("近日期",TripTerminalDefaults.modelOrder(tie.map { it.copy(count=2) },frequency,20260102).first())
        assertEquals("系统候选",TripTerminalDefaults.modelOrder(emptyList(),frequency,20260102).first())
    }

    @Test fun nonShanghaiPrefillRequiresReviewWhenDateOrLocationIsNotConfirmed() {
        val city="1101"
        val system="北京快速公交"
        val model="启迪公交M6658GD5C-QD"
        val fallback=TripTerminalDefaults.fieldDefault(city,system,"侯庄子","2023-05-01")
        assertEquals(model+TripExportReview.SUFFIX,fallback)
        assertEquals(model,TripTerminalDefaults.fieldDefault(city,system,"侯庄子","2021-12-22"))
        assertEquals(model,TripTerminalDefaults.ranked(city,system,"侯庄子",fallback,"2023-05-01").first().model)
        assertEquals("华录智达VPS2000",TripTerminalDefaults.ranked(city,system,"侯庄子","华录","2023-05-01").first().model)
        assertTrue(TripExportReview.clearOnSingleDeletion(6,fallback,1,0))
        assertTrue(TripTerminalDefaults.pendingModel(TripTerminalDefaults.fieldDefault("1101","北京公交","未收录线路")))
        assertEquals("",TripTerminalDefaults.fieldDefault("1201",system,"侯庄子","2023-05-01"))
    }

    @Test fun shanghaiPrefillUsesCorrectDateAndMarksFallbackButPickerReturnsBareModel() {
        val fallback=TripTerminalDefaults.fieldDefault("3101","上海公交","455路","2023-01-01")
        assertEquals("美格泰MGT-GJA-D10（待核实）",fallback)
        assertTrue(TripTerminalDefaults.pendingModel(fallback))
        assertTrue(TripExportReview.clearOnSingleDeletion(6,fallback,1,0))
        assertFalse(TripExportReview.clearOnSingleDeletion(6,fallback,1,1))
        assertFalse(TripExportReview.clearOnSingleDeletion(6,"美格泰MGT-GJA-D10",1,0))
        assertFalse(TripTerminalDefaults.pendingModel(""))
        val pick=TripTerminalDefaults.ranked("","上海公交","455路",fallback,"2023-01-01")
        assertEquals("美格泰MGT-GJA-D10",pick.first().model)
        assertEquals("久誉JY-0712",TripTerminalDefaults.fieldDefault("3101","上海公交","455路","2026-10-25"))
        assertEquals("久誉JY-0712（待核实）",TripTerminalDefaults.fieldDefault("3101","上海公交","未收录线路","2026-12-28"))
    }

    @Test fun aliasSearchReturnsCanonicalModelsAndShanghaiAliasesAreScoped() {
        val models=listOf("渤海化学FJZ-09X","渤海化学FJZ-211","久誉JY-0712")
        assertEquals(listOf(models[0]),TripTerminalDefaults.search("31010001",models,"环球鸡蛋"))
        assertEquals(listOf(models[1]),TripTerminalDefaults.search("31010001",models,"环球反人类"))
        assertEquals(listOf(models[1]),TripTerminalDefaults.search("32070001",models,"刷屏"))
        assertEquals(listOf(models[2]),TripTerminalDefaults.search("31010001",models,"一体机"))
        assertEquals(emptyList<String>(),TripTerminalDefaults.search("32070001",models,"一体机"))
        assertEquals(emptyList<String>(),TripTerminalDefaults.search("31010001",emptyList(),"环球鸡蛋"))
    }
}
