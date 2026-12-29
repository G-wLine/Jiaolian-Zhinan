package com.example.jiaolian

import com.google.gson.JsonParser
import java.io.File
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class TerminalModelSearchTest {
    @Before fun load() { DataStore.testAssets = { File("src/main/assets", it).readText() } }
    @After fun clear() { DataStore.testAssets = null }

    private fun find(id:String, query:String, current:String="") =
        TripTerminalDefaults.suggestions("",id,"",query,current)

    @Test fun exactBrandAndFeatureMatchesStayWithinTheSelectedSystem() {
        val vd = "天津通卡VD8000"
        assertEquals(setOf("天津通卡VD10",vd),find("13020001","天通").toSet())
        for (q in listOf("天通大肚","大肚","天通8000","通卡 VD_8000","天通ＶＤ－８０００"))
            assertEquals(q,listOf(vd),find("13020001",q))
        val f211 = "渤海化学FJZ-211"
        val f215 = "渤海化学FJZ-215"
        for (q in listOf("环球","渤化","渤海")) assertEquals(setOf(f211,f215),find("61010001",q).toSet())
        for (q in listOf("环球刷屏","反人类","渤化211","环球 FJZ-211"))
            assertEquals(q,listOf(f211),find("61010001",q))
        for (q in listOf("环球215","渤化三段","三段","渤海215"))
            assertEquals(q,listOf(f215),find("61010001",q))
        assertTrue(find("13020001","渤化",f211).isEmpty())
        assertTrue(find("13020001","环球","环球").isEmpty())
        assertTrue(find("61010001","环球鸡蛋").isEmpty())
        assertEquals(listOf("雄帝EMP5210C"),find("37070001","雄帝彩"))
    }

    @Test fun codesRomanNumeralsAndSuffixesRemainDistinct() {
        val base = "雄帝EMP5210"
        val candidates = listOf(base+"C-JX",base+"C",base+"A",base)
        fun first(q:String) = TripTerminalDefaults.search("test",candidates,q).first()
        assertEquals(base,first("5210"))
        assertEquals(base+"C",first("雄帝5210c"))
        assertEquals(base+"C-JX",first("5210C JX"))
        assertEquals(candidates,TripTerminalDefaults.search("test",candidates,"雄帝"))
        val cases = mapOf("恒宇6S小屏" to "恒宇HYBC-VI-S(小屏)", "恒宇Ⅶ" to "恒宇HYBC-VII",
            "华通2000上屏" to "联合华通EB2000(屏幕在上)", "中屏" to "联合华通EB2000(屏幕在中)",
            "国朗218-4" to "国朗GL-POS-F218-4", "三联3000IS" to "三联众瑞ESF-3000IS",
            "环球09X" to "渤海化学FJZ-09X","久誉712" to "久誉JY-0712","JY712" to "久誉JY-0712",
            "美格泰D10-1" to "美格泰MGT-GJA-D10-1")
        for ((query,model) in cases) assertEquals(query,model,
            TripTerminalDefaults.search("test",cases.values.distinct(),query).first())
    }

    @Test fun shanghaiAliasesNeverGrantOtherSystemsAnExactMatch() {
        assertEquals(listOf("久誉JY-0712"),find("31010001","一体机"))
        assertTrue(find("31010002","一体机").isEmpty())
        assertEquals(listOf("美格泰MGT-GJA-D10","美格泰MGT-GJA-D10-1"),find("31010001","D10"))
        assertEquals(listOf("美格泰MGT-GJA-D10-1"),find("31010001","D101"))
    }

    @Test fun allWorkbookTermsCanFindTheirCanonicalModels() {
        val data=JsonParser.parseString(DataStore.assetText("trip-terminal-search.json")).asJsonObject
        val all=data.keySet().toList()
        assertTrue(all.size>=105)
        for ((model,node) in data.entrySet()) {
            val row=node.asJsonObject
            assertEquals(model,TerminalModelSearch.search("",all,model).first())
            for (field in listOf("aliases","brands","codes")) for(term in row[field].asJsonArray)
                assertTrue("$model $term",model in TerminalModelSearch.search("",all,term.asString))
            for (brand in row["brands"].asJsonArray) for (code in row["codes"].asJsonArray) {
                val value=brand.asString+code.asString
                assertTrue("$model $value",model in TerminalModelSearch.search("",listOf(model),value))
            }
        }
    }
}
