package com.example.jiaolian

import org.junit.Assert.*
import org.junit.Test

class ReadLogFullTest {
    @Test fun developerViewPreservesDiagnosticInputsAndOutputs() {
        val data="01020304A0A19000"
        val frame="060080080000"
        val input=listOf("设备信息 A1B2C3D4E5",
            "APDU|金融记录|读取|9000|00B2010C00|"+data,
            "APDU|FeliCa|发送|→|→|"+frame,
            "APDU|地方钱包|错误|ERR|00B201C400|原始错误",
            "PPSE 首条诊断","PPSE 次条诊断").joinToString("\n")
        val full=ReadLog.view(input,full=true)
        assertEquals(3,full.count)
        for (part in listOf(data,frame,"A1B2C3D4E5","原始错误","PPSE 首条诊断","PPSE 次条诊断")) {
            assertTrue(full.clipboard().contains(part))
        }
        assertFalse(full.clipboard().contains("[已隐藏]"))
        assertFalse(ReadLog.view(input).clipboard().contains(data))
    }
}
