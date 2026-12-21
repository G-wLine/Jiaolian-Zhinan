package com.example.jiaolian

import org.junit.Assert.assertEquals
import org.junit.Test

class CardManufacturersTest {
    private val names = mapOf("0081" to "芯片甲", "8653" to "卡片乙", "FF11" to "干扰", "8661" to "干扰")
    private val known = CardManufacturers.Result("8653 卡片乙", "0081 芯片甲")

    @Test fun approvedOffsetsIgnoreOtherMatches() {
        for (payload in listOf(
            "0081 8653 FF11 8661",
            "FF11 0081 8653 8661 1234 2345",
            "0081 010203 8653 FF11 8661 1234",
            "FF11 0081 8661 8653 FF11 1234 8661"
        )) {
            assertEquals(payload, known, CardManufacturers.resolve(payload, names))
        }
    }

    @Test fun unknownSlotDoesNotBorrowOtherMatches() {
        assertEquals(CardManufacturers.Result(chip = "0081 芯片甲"),
            CardManufacturers.resolve("0081 9999 FF11 8661", names))
        assertEquals(CardManufacturers.Result(card = "8653 卡片乙"),
            CardManufacturers.resolve("0009 8653 FF11 8661", names))
    }

    @Test fun unsupportedLengthAndMalformedPayloadDoNotMatch() {
        for (payload in listOf("", "00818653", "00818653FF11866100", "00818653FF11866X")) {
            assertEquals(payload, CardManufacturers.Result(), CardManufacturers.resolve(payload, names))
        }
    }

    @Test fun roleComesFromSlotNotPrefix() {
        assertEquals(CardManufacturers.Result(card = "FF11 干扰", chip = "8653 卡片乙"),
            CardManufacturers.resolve("86:53-ff:11 12 34 56 78", names))
    }
}
