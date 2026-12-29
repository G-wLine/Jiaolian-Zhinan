package com.example.jiaolian

import org.junit.Assert.*
import org.junit.Test

class TripPlateFieldsTest {
    private val sample=TripPlateFields.Plate("粤","E","1234","学")

    @Test fun splitKnownPlatePreservesNumberAndSuffix() {
        assertEquals(sample,TripPlateFields.split("粤 e 1234 学"))
        assertEquals("粤E1234学",sample.joined())
        assertEquals(TripPlateFields.Plate("浙","A","D12345",""),TripPlateFields.split("浙AD12345"))
        assertEquals("00123",TripPlateFields.split("沪B00123")?.body)
        assertEquals("警",TripPlateFields.split("苏A1265警")?.suffix)
        assertNull(TripPlateFields.split("粤E1234,前门"))
        assertNull(TripPlateFields.split("报错：刷卡失败"))
        assertNull(TripPlateFields.split("方向"))
    }

    @Test fun onlyCertainPrefixIsPrefilledAndNeverSatisfiesRequired() {
        assertEquals(TripPlateFields.Plate("粤","E"),TripPlateFields.defaultPrefix("粤E"))
        assertEquals(TripPlateFields.Plate("京"),TripPlateFields.defaultPrefix("京"))
        assertEquals(TripPlateFields.Plate(),TripPlateFields.defaultPrefix("不知道"))
        assertTrue(TripPlateFields.prefixOnly("粤 e"))
        assertEquals(0,TripRemarkParts.required("佛山公交","基准价",TripRemarkParts.Parts("粤E"))?.row)
        assertEquals(0,TripRemarkParts.required("佛山公交","基准价",TripRemarkParts.Parts("粤E学"),false)?.row)
        assertNull(TripRemarkParts.required("佛山公交","基准价",TripRemarkParts.Parts(sample.joined()),true))
        for(system in listOf("厦门快速公交","香港电车","佛山公交站","健康码TVM","厦门轮渡")) {
            assertFalse(TripRemarkParts.needsPlate(system))
            assertNull(TripRemarkParts.required(system,"基准价",TripRemarkParts.Parts()))
        }
    }

    @Test fun sequentialTypingKeepsSixthNumberAndRoutesSuffix() {
        val province=TripPlateFields.entry(TripPlateFields.Plate(),0,"粤")
        assertEquals(1,province.next)
        val city=TripPlateFields.entry(province.plate,1,"e")
        assertEquals(2,city.next)
        assertEquals(TripPlateFields.Plate("粤","E"),city.plate)
        val five=TripPlateFields.entry(city.plate,2,"12345")
        assertNull(five.next)
        val six=TripPlateFields.entry(five.plate,2,"123456")
        assertEquals(3,six.next)
        assertEquals("123456",six.plate.body)
        val suffix=TripPlateFields.entry(five.plate,2,"12345学")
        assertEquals(3,suffix.next)
        assertEquals("粤E12345学",suffix.plate.joined())
        assertEquals(sample,TripPlateFields.entry(TripPlateFields.Plate(),0,"粤E1234学").plate)
    }

    @Test fun storedAndExportedRemarkIsStillOneField() {
        val stored=TripRemarkParts.encode(TripRemarkParts.Parts(sample.joined(),"前门","无响应"))
        assertEquals("粤E1234学,前门,无响应",TripRemarkParts.exported(stored,"不可"))
        assertEquals("粤E1234学,前门",TripRemarkParts.exported(stored,"基准价"))
    }
}
