package com.example.jiaolian

import org.junit.Assert.*
import org.junit.Test

class TripJinhuaVendingFormTest {
    private val system=TripExport.JINHUA_VENDING_SYSTEM
    private val fare="基准价"

    @Test fun existingVendingRemarksSeedBothRequiredFields() {
        val parts=TripRemarkParts.decode("市工商银行,回溪街",fare,system)
        assertEquals(listOf("市工商银行","回溪街",""),parts.values())
        assertEquals(listOf("站名","方位",""),TripRemarkParts.hints(system,fare))
        assertEquals(0,TripRemarkParts.required(system,fare,parts.copy(first=" "))?.row)
        assertEquals(1,TripRemarkParts.required(system,fare,parts.copy(second=""))?.row)
        assertNull(TripRemarkParts.required(system,fare,parts))
        assertEquals("市工商银行,回溪街",TripRemarkParts.exported(TripRemarkParts.encode(parts),fare))
        assertEquals("市工商银行,回溪街",TripRemarkParts.decode("市工商银行,回溪街",fare,"金华BRT").first)
    }

    @Test fun errorRowIsSeparateAndUsedOnlyWhenUnavailable() {
        val parts=TripRemarkParts.Parts("李渔路八一南街口","路北")
        assertFalse(TripRemarkParts.unavailable(fare))
        assertTrue(TripRemarkParts.unavailable("不可用"))
        assertEquals(2,TripRemarkParts.required(system,"不可用",parts)?.row)
        assertFalse("无响应" in TripRemarkParts.candidates(system,"不可用",1))
        assertEquals(listOf("无响应"),TripRemarkParts.candidates(system,"不可用",2))
        val encoded=TripRemarkParts.encode(parts.copy(error="无响应"))
        assertEquals("李渔路八一南街口,路北,无响应",TripRemarkParts.exported(encoded,"不可用"))
        assertEquals("李渔路八一南街口,路北",TripRemarkParts.exported(encoded,fare))
    }

    @Test fun visibleRemarkCountFollowsTheSystemAndTheError() {
        val blank=TripRemarkParts.Parts()
        fun rows(system:String,status:String,parts:TripRemarkParts.Parts=blank)=TripRemarkParts.visibleRows(system,status,parts)
        assertEquals(listOf(0,1),rows(system,fare))
        assertEquals(listOf(0,1,2),rows(system,"不可用"))
        assertEquals(listOf(0),rows("金华BRT",fare))
        assertEquals(listOf(0,2),rows("金华BRT","不可用"))
        assertEquals(listOf(2),rows("其他系统","不可用"))
        assertEquals(listOf(0,1),rows("上海公交","不可上车",blank.copy(first="沪A12345",second="前门,无响应")))
    }

    @Test fun onlyThisSystemGetsTheExplicitBaseFareDefault() {
        val result=TripFarePrefill.suggest("3380","",system,"","优惠1","")
        assertEquals(fare,result.value)
        assertFalse(result.ambiguous)
    }
}
