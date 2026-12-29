package com.example.jiaolian

import org.junit.Assert.assertEquals
import org.junit.Test

class TripExportEditsTest {
    @Test fun manualValuesIncludingClearedFieldsSurviveDefaultChanges() {
        val originals=List(12) { "默认$it" }
        val raw=TripExportEdits.updated("", "A", mapOf(2 to "实填站点",3 to "8折",5 to ""))
        val modified=TripExportEdits.updated(raw,"A",mapOf(3 to "9折"))
        val restored=TripExportEdits.merge(originals,TripExportEdits.read(modified,"A"))
        assertEquals("实填站点",restored[2])
        assertEquals("9折",restored[3])
        assertEquals("",restored[5])
        assertEquals("默认4",restored[4])
        assertEquals(originals,TripExportEdits.merge(originals,TripExportEdits.read(modified,"B")))
    }

    @Test fun searchFiltersValuesWithoutReorderingOrLeavingEmptyHeadings() {
        val input=listOf(
            TripExportPicker.Entry("表内默认值",true),TripExportPicker.Entry("同本地优惠1"),
            TripExportPicker.Entry("4折"),TripExportPicker.Entry("进出场",true),
            TripExportPicker.Entry("可出闸"),TripExportPicker.Entry("优惠编号",true),TripExportPicker.Entry("优惠1"),
            TripExportPicker.Entry("BRT"))
        assertEquals(input,TripExportPicker.search(input,""))
        assertEquals(listOf("表内默认值","同本地优惠1","优惠编号","优惠1"),
            TripExportPicker.search(input," 优惠1 ").map { it.text })
        assertEquals(listOf("优惠编号","BRT"),TripExportPicker.search(input,"brt").map { it.text })
        assertEquals(emptyList<TripExportPicker.Entry>(),TripExportPicker.search(input,"不存在"))
    }
    @Test fun unorderedOptionsUsePinyinAndNaturalNumberRuns() {
        val options=listOf("杭州10路","北京2路","长春2路","杭州2路","北京10路","长沙2路","阿坝2路")
        assertEquals(listOf("阿坝2路","北京2路","北京10路","长春2路","长沙2路","杭州2路","杭州10路"),
            TripExportPicker.ordered(emptyList(),options))
        assertEquals(listOf("A2站2","A2站10","A10站1","A999999999999999999999站"),
            TripExportPicker.ordered(emptyList(),listOf("A2站10","A999999999999999999999站","A10站1","A2站2")))
    }

    @Test fun explicitOrderStaysAheadAndSearchDoesNotReorder() {
        val values=TripExportPicker.ordered(listOf("优惠10","优惠2"),
            listOf("优惠10","优惠11","优惠2","优惠3","优惠1"))
        assertEquals(listOf("优惠10","优惠2","优惠1","优惠3","优惠11"),values)
        assertEquals(values.filter { "1" in it },TripExportPicker.search(
            values.map { TripExportPicker.Entry(it) },"1").map { it.text })
    }
    @Test fun gridShowsOnlyActualSuggestionsAndPreservesOtherFields() {
        assertEquals(2,TripExportPicker.columns(7))
        assertEquals(2,TripExportPicker.columns(8))
        assertEquals(3,TripExportPicker.columns(9))
        assertEquals(1,TripExportPicker.columns(4))
        assertEquals(2,TripExportPicker.rows(3,2))
        assertEquals(1,TripExportPicker.rows(1,3))
        assertEquals(2,TripExportPicker.rows(4,3))
        assertEquals(0,TripExportPicker.rows(0,3))
    }

}
