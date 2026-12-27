package com.example.jiaolian

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class ChannelGroupTest {
    @Before fun assets() { DataStore.testAssets={ File("src/main/assets",it).readText() } }
    @After fun reset() { DataStore.testAssets=null }

    @Test fun sheetColorsDriveChannelGroupsWithoutChangingEntryKinds() {
        val engine=SearchEngine()
        val neutral=SearchEngine.C(id="400-1",category="官方APP",union=true)
        val yellow=SearchEngine.C(id="400-5",category="官方APP")
        val purple=SearchEngine.C(id="400-9",category="官方APP")
        val red=SearchEngine.C(id="400-37",category="云闪付小程序")
        val green=SearchEngine.C(id="400-3",category="微信小程序")
        val blue=SearchEngine.C(id="400-2",category="支付宝小程序")
        val rows=listOf(neutral,yellow,purple,red,green,blue)

        assertEquals(listOf("官方APP","官方APP","其他APP",red.category,green.category,blue.category),rows.map(engine::categoryOf))
        assertEquals(listOf(purple),engine.filterRows(rows,SearchEngine.SearchOpts(cats=listOf("其他APP"))))
        assertEquals(listOf(neutral),engine.filterRows(rows,SearchEngine.SearchOpts(pays=listOf("union"))))
        assertTrue(engine.filterRows(rows,SearchEngine.SearchOpts(cats=listOf(blue.category))).contains(blue))
    }
}
