package com.example.jiaolian

import java.io.File
import org.junit.*
import org.junit.Assert.*

class TripFarePrefillTest {
    @Before fun load() { DataStore.testAssets={ File("src/main/assets",it).readText() } }
    @After fun clear() { DataStore.testAssets=null }

    @Test fun newRulesAreScopedAndOrdered() {
        assertEquals(listOf("同本地优惠2","优惠1","同本地优惠1","优惠100","优惠101","优惠2","优惠3","优惠4"),
            TripFarePrefill.options("3020","无锡公交"))
        assertEquals(listOf("扣费异常0"),TripFarePrefill.options("2900","上海公交"))
        assertTrue(TripFarePrefill.options("3020","上海公交").isEmpty())
        assertEquals(listOf("优惠100"),TripFarePrefill.options("3930","厦门公交"))
    }

    @Test fun verifiedNewRuleWinsAndUnprovedTransferDoesNot() {
        // A fixed deduction with a known original is decidable independently of the old discounts.
        val fixed=TripFarePrefill.Rule("A","4202","大冶公交","优惠1","优惠0.5元。")
        assertEquals(TripFarePrefill.Result("优惠1"),TripFarePrefill.evaluate(listOf(fixed),listOf("7.5折"),
            "大冶公交","基准价",150,200,"4202",""))
        val transfer=TripFarePrefill.Rule("T","4202","大冶公交","优惠2","上次刷卡90分钟内优惠0.5元。")
        assertEquals(TripFarePrefill.Result("7.5折"),TripFarePrefill.evaluate(listOf(transfer),listOf("7.5折"),
            "大冶公交","基准价",150,200,"4202",""))
    }

    @Test fun checkWholeBeforeHalfAndRespectKnownBase() {
        assertEquals(listOf("6折"),TripFarePrefill.matchedLabels(120,null,listOf("8折","6折"),false))
        assertEquals(listOf("9折"),TripFarePrefill.matchedLabels(135,null,listOf("9折","基准价"),false))
        assertEquals(listOf("8折"),TripFarePrefill.matchedLabels(120,150,listOf("8折","6折"),false))
        assertEquals(listOf("A"),TripFarePrefill.matchedLabels(120,null,emptyList(),false,listOf("A" to 60,"B" to 80)))
    }

    @Test fun brtUsesCentStepsCapAndHalfUpNotCashFare() {
        assertEquals(listOf("9折"),TripFarePrefill.matchedLabels(104,null,listOf("9折","基准价"),true))
        assertEquals(listOf("9折"),TripFarePrefill.matchedLabels(360,null,listOf("9折"),true))
        assertEquals(emptyList<String>(),TripFarePrefill.matchedLabels(361,null,listOf("9折"),true))
        assertEquals(emptyList<String>(),TripFarePrefill.matchedLabels(135,null,listOf("9折"),true))
    }

    @Test fun bareZeroAndPlainBaseNeedEvidence() {
        assertEquals(TripFarePrefill.Result("优惠100 或 有条件0元",true),
            TripFarePrefill.suggest("3930","3930","厦门公交","","有条件0元","0"))
        val free=TripFarePrefill.Rule("0","4202","某公交","优惠100","优惠至0元。")
        assertTrue(TripFarePrefill.evaluate(listOf(free),emptyList(),"某公交","有条件0元",0,200,"4202","").ambiguous)
        assertEquals(TripFarePrefill.Result("基准价",true),TripFarePrefill.evaluate(emptyList(),listOf("基准价"),
            "某公交","基准价",200,null,null,""))
        assertEquals(TripFarePrefill.Result("基准价"),TripFarePrefill.evaluate(emptyList(),listOf("基准价"),
            "某公交","基准价",200,200,null,""))
    }

    @Test fun conflictsAndMissingEvidenceAreFlaggedNotInvented() {
        assertEquals(TripFarePrefill.Result("基准价 或 5折",true),TripFarePrefill.evaluate(emptyList(),
            listOf("基准价","5折"),"某公交","基准价",200,null,null,""))
        assertEquals(TripFarePrefill.Result("8折",true),TripFarePrefill.evaluate(emptyList(),
            listOf("8折"),"某公交","基准价",119,null,null,""))
        assertEquals(TripFarePrefill.Result("可上车"),TripFarePrefill.suggest("2900","2900","上海公交","",
            "可上车","0"))
        assertEquals(TripFarePrefill.Result("扣费异常0 或 有条件0元",true),
            TripFarePrefill.suggest("2900","2900","上海公交","","有条件0元","0"))
    }
}
