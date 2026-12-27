package com.example.jiaolian

import org.junit.Assert.*
import org.junit.Test

class TripRemarkPartsTest {
    @Test fun contextualHintsOrderAndChoices() {
        val examples=mapOf("上海公交" to "车牌号","客运巴士" to "车牌号","小区楼巴" to "车牌号",
            "香港电车" to "车辆编号","市区公交站" to "线路","广州水上巴士" to "航线","长沙轮渡" to "航线",
            "厦门快速公交" to "站点方位或方向","宜宾智轨" to "站点方位或方向",
            "香港港珠澳大桥穿梭巴士" to "设备编号","苏州有轨电车站TVM" to "设备编号",
            "铁路换乘" to "系统车站","重庆长江索道" to "2元","上海地铁BOM" to "处理内容",
            "轨道STM" to "处理内容")
        examples.forEach { (system,expected)->assertEquals(system,expected,TripRemarkParts.hints(system,"基准价")[0]) }
        assertEquals("POS机方位/形式",TripRemarkParts.hints("上海公交","基准价")[1])
        assertEquals("",TripRemarkParts.hints("客运巴士","基准价")[1])
        assertEquals("票种",TripRemarkParts.hints("厦门轮渡","基准价")[1])
        assertEquals(listOf("路东","路南","路西","路北","方向"),TripRemarkParts.candidates("厦门BRT","基准价",0))
        assertEquals(listOf("车载","手持","前门","中门","后门"),TripRemarkParts.candidates("香港电车","基准价",1))
        assertEquals(emptyList<String>(),TripRemarkParts.candidates("上海公交","基准价",2))
        assertEquals(listOf("无响应"),TripRemarkParts.candidates("上海公交","不可上车",2))
        assertEquals("报错提示",TripRemarkParts.hints("上海公交","不可上车")[2])
        assertEquals("",TripRemarkParts.decode("","不可上车").error)
    }

    @Test fun plateAndActualFailureAreIndependentRequirements() {
        val blank=TripRemarkParts.Parts()
        val plate=blank.copy(first="沪A12345",second="车载")
        assertEquals(TripRemarkParts.Required(0,"请填写车牌号"),TripRemarkParts.required("上海公交","不可上车",blank))
        assertEquals(TripRemarkParts.Required(2,"请填写报错信息"),TripRemarkParts.required("上海公交","不可上车",plate))
        assertNull(TripRemarkParts.required("上海公交","不可上车",plate.copy(error="无响应")))
        assertNull(TripRemarkParts.required("上海公交","不可上车",plate.copy(second="车载,无响应")))
        assertNull(TripRemarkParts.required("上海公交","基准价",plate))
        assertNull(TripRemarkParts.required("香港电车","基准价",blank))
        assertEquals(2,TripRemarkParts.required("香港电车","不可上车",blank)?.row)
    }

    @Test fun oneExportColumnAndIndependentRowsSurviveRoundtrip() {
        val p=TripRemarkParts.Parts("沪A12345","前门","有提示：\"卡不可用\"")
        val encoded=TripRemarkParts.encode(p)
        assertEquals(p,TripRemarkParts.decode(encoded))
        assertEquals("沪A12345,前门,有提示：\"卡不可用\"",TripRemarkParts.exported(encoded,"不可上车"))
        assertEquals("沪A12345,前门",TripRemarkParts.exported(encoded,"基准价"))
        assertEquals("李渔路八一南街口,路北",TripRemarkParts.exported("李渔路八一南街口,路北","基准价"))
        val values=listOf("北京","上海公交","路","不可上车","人",encoded,"","","","","","")
        assertEquals("沪A12345,前门,有提示：\"卡不可用\"",TripExport.formatFields(values).split('/')[5])
        val draft=TripExportBatch.Draft("a",values,true)
        val csv=TripExportBatch.csv(listOf(draft))
        assertTrue(csv.contains("不可上车,人,\"沪A12345,前门,有提示：\"\"卡不可用\"\"\""))
        assertFalse(csv.contains("JLR3"))
        assertFalse(TripExportBatch.canExport(listOf(draft.copy(fields=values.toMutableList().apply { this[5]="沪A12345" }))))
    }
}
