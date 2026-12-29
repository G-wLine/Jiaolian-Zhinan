package com.example.jiaolian

import org.junit.Assert.*
import org.junit.Test

class TripSystemPickerTest {
    @Test fun jinhuaSystemAppearsOnlyWhenRememberedAndKeepsItsSitePosition() {
        val site=TripExport.siteOptions("3380")
        val vending=TripExport.JINHUA_VENDING_SYSTEM
        assertTrue(vending in site)
        val before=TripExportPicker.systemsInSiteOrder(site,false)
        val after=TripExportPicker.systemsInSiteOrder(site,true)
        assertEquals(site.filterNot { it==vending },before)
        assertEquals(site,after)
        assertEquals(site,TripExportPicker.search(after.map { TripExportPicker.Entry(it) },"").map { it.text })
        assertEquals(listOf(vending),TripExportPicker.search(after.map { TripExportPicker.Entry(it) },"商业街").map { it.text })
        assertFalse(vending in TripExportPicker.systemsInSiteOrder(TripExport.siteOptions("2900"),true))
    }

    @Test fun greedyChipsKeepOrderAndNeverSplitCandidates() {
        fun e(s:String)=TripExportPicker.Entry(s)
        val title=TripExportPicker.Entry("分组",true)
        val entries=listOf(e("A"),e("B"),e("long-text"),title,e("C"),e("D"),e("E"))
        val rows=TripExportPicker.pack(entries,22,2) { it.text.length*8 }
        assertEquals(listOf(listOf(entries[0],entries[1]),listOf(entries[2]),listOf(title),
            listOf(entries[4],entries[5]),listOf(entries[6])),rows)
        assertEquals(entries,rows.flatten())
        val pos=listOf("车载","手持","前门","中门","后门").map(::e)
        assertEquals(listOf(pos),TripExportPicker.pack(pos,180,4,TripExportPicker.columns(12,true)) { 42 })
        assertEquals(listOf(2,2,1),TripExportPicker.pack(pos,180,4,TripExportPicker.columns(7)) { 42 }.map { it.size })
        assertEquals(listOf(3,2),TripExportPicker.pack(pos,180,4,TripExportPicker.columns(9)) { 42 }.map { it.size })
    }
}
