package com.example.jiaolian

import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.Before
import org.junit.After

class ShanghaiBusTerminalsTest {
    @Before fun load() { DataStore.testAssets={File("src/main/assets",it).readText()} }
    @After fun clear() { DataStore.testAssets=null }
    private val table by lazy {
        val file=listOf(File("src/main/assets/shanghai-bus-terminals.tsv"),
            File("app/src/main/assets/shanghai-bus-terminals.tsv")).first { it.exists() }
        ShanghaiBusTerminals.parse(file.readText())
    }

    @Test fun exactWorkbookCoverageAndScopedSystem() {
        assertEquals(2141,table.lines.size)
        assertEquals(9,table.global.size)
        assertEquals(600,table.observations.values.sumOf { it.size })
        assertEquals(940,table.observations.values.flatten().sumOf { it.count })
        assertTrue(ShanghaiBusTerminals.matches("2900","上海公交"))
        assertTrue(ShanghaiBusTerminals.matches("3101","上海公交"))
        assertFalse(ShanghaiBusTerminals.matches("3101","上海公交站"))
        assertFalse(ShanghaiBusTerminals.matches("3101","上海地铁"))
        assertFalse(ShanghaiBusTerminals.matches("4401","上海公交"))
    }

    @Test fun latestPrecedesCountAndGlobalFallback() {
        assertEquals("久誉JY-0712",ShanghaiBusTerminals.defaultModel(table,"１０６６路"))
        assertEquals("",ShanghaiBusTerminals.defaultModel(table,"不存在的路线"))
        val fixture=ShanghaiBusTerminals.parse("""
            L|55路
            M|55路|older|50|20250101
            M|55路|newerHigh|7|20261201
            M|55路|newerLow|1|20261201
            G|older|50
        """.trimIndent().replace('|','\t'))
        assertEquals("newerHigh",ShanghaiBusTerminals.defaultModel(fixture,"55路"))
        assertEquals("",ShanghaiBusTerminals.defaultModel(fixture,"其他"))
    }

    @Test fun aliasesReturnFullNamesAndPreserveSuffixes() {
        fun models(q:String)=ShanghaiBusTerminals.suggestions(table,"航奉专线",q)
        assertEquals(listOf("美格泰MGT-GJA-D10","美格泰MGT-GJA-D10-1"),models("美格泰"))
        assertEquals(listOf("美格泰MGT-GJA-D10-1"),models("Ｄ１０－１"))
        assertEquals(listOf("美格泰MGT-GJA-D10-1"),models("美格泰-1"))
        assertEquals(listOf("久誉JY-0712"),models("一体机"))
        assertEquals(listOf("久誉JY-0708"),models("久誉手持"))
        assertEquals(listOf("强生QSG-S4"),models("强生手持"))
    }
}
