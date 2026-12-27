package com.example.jiaolian

import org.junit.Assert.assertEquals
import org.junit.Test

class CardManufacturersTest {
    private val names = mapOf("0081" to "芯片甲", "8653" to "卡片乙", "FF11" to "干扰", "8661" to "干扰")
    private val known = CardManufacturers.Result("8653 卡片乙", "0081 芯片甲")

    @Test fun priorityAcrossLengths() {
        for(size in listOf(8,9,12,13,14,15)) {
            val raw="FF11 0081 8661 8653"+"FF".repeat(size-8)
            assertEquals(raw, known, CardManufacturers.resolve(raw,names))
        }
    }
    @Test fun missingSlotFallsBackIndividually() {
        for(raw in listOf("0081 9999 00 8653 99","0081 9999 8653 9999","9999 0081 8653 9999"))
            assertEquals(raw,known,CardManufacturers.resolve(raw,names))
    }
    @Test fun unsupportedLengthAndMalformedPayloadDoNotMatch() {
        for(raw in listOf("", "00818653","00818653FF11866X","FF".repeat(65)))
            assertEquals(raw, CardManufacturers.Result(),CardManufacturers.resolve(raw,names))
    }
    @Test fun lowercasesHexOnlyAndUsesTheSameDictionaryAsReadSlots() {
        val table=mapOf("86DB" to "卡片示例EM", "00AD" to "芯片示例EM", "FF0D" to "芯片别名")
        assertEquals("86db 卡片示例EM",CardManufacturers.display("86DB 卡片示例EM"))
        assertEquals("00ad",CardManufacturers.codeFromDisplay("00AD 芯片示例EM"))
        assertEquals("000e",CardManufacturers.normalizedCode("000E"))
        assertEquals("",CardManufacturers.normalizedCode("00e"))
        assertEquals("卡片示例EM",CardManufacturers.nameForCode("86db",table))
        assertEquals("芯片示例EM",CardManufacturers.nameForCode("00ad",table))
        assertEquals("芯片别名",CardManufacturers.nameForCode("ff0d",table))
        assertEquals("",CardManufacturers.nameForCode("8688",table))
    }
    @Test fun occupiedChipSlotIsNotCard() {
        assertEquals(CardManufacturers.Result(chip="8653 卡片乙"),
            CardManufacturers.resolve("86:53-86:53 12 34 56 78",names))
    }
}
