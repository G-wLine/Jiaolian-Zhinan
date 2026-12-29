package com.example.jiaolian

import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class TripPlaceChoicesTest {
    @Before fun load() { DataStore.testAssets={java.io.File("src/main/assets",it).readText()} }
    @After fun clear() { DataStore.testAssets=null }

    @Test fun usesCityAndSystemStationNamesWithoutMixingMetroWithBrt() {
        val sh=TripPlaceChoices.dictionary("2900","上海地铁BOM")
        assertTrue("航头(18)" in sh)
        assertTrue("18号线" in sh)
        assertFalse(sh.any { "BRT奉浦" in it || "金山铁路" in it })
        val xm=TripPlaceChoices.dictionary("3930","厦门快速公交BOM")
        assertTrue("第一码头" in xm)
        assertTrue("卧龙晓城" in xm)
        assertFalse("第一码头" in TripPlaceChoices.dictionary("3930","厦门地铁"))
        val system="金华行互联网流动商业街"
        assertEquals(system,TripExport.siteSystem("3380",2,true,"消费",system,"自动售货机"))
        assertEquals("金华BRT",TripExport.siteSystem("3380",2,true,"乘车","","BRT"))
        assertTrue(system in TripExport.siteOptions("3380"))
        assertTrue("市政府" in TripPlaceChoices.dictionary("3380","金华BRT"))
        assertTrue(TripPlaceChoices.dictionary("3380",system).isEmpty())
        assertTrue(TripPlaceChoices.dictionary("9999","自定义系统").isEmpty())
    }

    @Test fun observedNamesUseCanonicalSystemWithoutMixingVariants() {
        val jinhua=TripPlaceChoices.dictionary("3380","金华BRT")
        assertTrue("后山村" in jinhua)
        assertEquals(jinhua.distinct(),jinhua)
        assertFalse("后山村" in TripPlaceChoices.observed("3380","金华行互联网流动商业街"))
        assertFalse("后山村" in TripPlaceChoices.observed("2900","金华BRT"))
        val shanghai=TripPlaceChoices.dictionary("2900","上海公交")
        assertTrue(shanghai.containsAll(ShanghaiBusTerminals.lines()))
        assertTrue(shanghai.containsAll(TripPlaceChoices.observed("2900","31010001")))
        assertFalse("嘉定客运中心" in shanghai)
        assertTrue("嘉定客运中心" in TripPlaceChoices.dictionary("2900","上海公交站"))
        assertEquals(TripPlaceChoices.observed("9001","澳門巴士"),TripPlaceChoices.observed("9001","澳门巴士"))
        assertTrue("1A路線" in TripPlaceChoices.dictionary("9001","澳門巴士"))
    }

    @Test fun remembersManualValuesEvenWithoutDictionaryAndDeletesOnlyHistory() {
        val saved=TripPlaceChoices.remember(emptyList()," 自定义地点 ","",emptyList())
        assertEquals(listOf("自定义地点"),saved)
        assertEquals(emptyList<String>(),TripPlaceChoices.remove(saved,"自定义地点"))
        assertEquals(listOf("内置站点"),TripPlaceChoices.merge(
            TripPlaceChoices.remove(listOf("内置站点"),"内置站点"),listOf("内置站点")))
        assertEquals(saved,TripPlaceChoices.remember(saved,"默认值","默认值",emptyList()))
        assertEquals(saved,TripPlaceChoices.remember(saved,"内置站点","",listOf("内置站点")))
        assertNotEquals(TripPlaceChoices.key("2900","上海地铁"),TripPlaceChoices.key("2900","上海公交"))
        assertNotEquals(TripPlaceChoices.key("2900","自定义系统"),TripPlaceChoices.key("3930","自定义系统"))
    }
}
