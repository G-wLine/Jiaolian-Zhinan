package com.example.jiaolian

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.Before
import org.junit.After

class TripExportTest {
    @Before fun load() { DataStore.testAssets={java.io.File("src/main/assets",it).readText()} }
    @After fun clear() { DataStore.testAssets=null }
    @Test fun workbookResultsLeadThePickerInSheetOrder() {
        val groups=TripExport.fareGroups("4折","北京公交")
        assertEquals(listOf("同本地优惠1"),groups.first().values)
        val values=groups.flatMap { it.values }
        assertEquals(values.distinct(),values)
        org.junit.Assert.assertTrue("4折" in values)
        org.junit.Assert.assertTrue("不可用" in values)
        assertEquals(TripExport.fareGroups("8折"),TripExport.fareGroups("8折","不存在的系统"))
        org.junit.Assert.assertFalse("8路" in TripExportUsageDefaults.options("邯郸公交"))
        assertEquals(listOf("基准价"),TripExportUsageDefaults.options("澳門巴士"))
    }

    @Test fun onlyAnUnambiguousCompatibleForeignCardResultIsPrefilled() {
        assertEquals("9折",TripExportUsageDefaults.prefill("1210","1000","石家庄公交","基准价","¥1.80"))
        assertEquals("基准价",TripExportUsageDefaults.prefill("1210","1210","石家庄公交","基准价","¥1.80"))
        assertEquals("可上车",TripExportUsageDefaults.prefill("1210","1000","石家庄公交","可上车","¥0.00"))
        assertEquals("基准价",TripExportUsageDefaults.prefill("1000","1210","北京公交","基准价","¥2.00"))
        assertEquals("基准价",TripExportUsageDefaults.prefill("1210","","石家庄公交","基准价","¥1.80"))
    }

    @Test fun pairedMetroEndpointsKeepTheirOwnStationTimeFareAndTerminal() {
        val exit=TripPoint(station="沈梅路",route="18号线",role="出站",date="2026-12-22",time="21:44:39",raw="终端号 110001000002")
        val entry=exit.copy(station="航头",role="进站",time="16:39:47",raw="终端号 110001000001",recordedAmount="¥0.00")
        val journey=Journey("20261222214439",1,"地铁","行程","钱包明细核对","¥4.00","¥43.00",false,
            listOf(exit,entry),raw="组合原始数据",walletTerminal="110001000002")
        val (out,enter)=TripExport.journeyEndpoints(journey)
        assertEquals("沈梅路(18)",TripExport.recordPlace(out.point.station,out.point.route))
        assertEquals("航头(18)",TripExport.recordPlace(enter.point.station,enter.point.route))
        assertEquals("20261222163947",enter.stamp)
        assertEquals("110001000001",enter.terminal)
        assertEquals("110001000002",out.terminal)
        assertEquals("基准价",TripExport.fare(out.amount,out.role,out.credit,out.entryRecorded))
        assertEquals("可入闸",TripExport.fare(enter.amount,enter.role,enter.credit,enter.entryRecorded))
        val processEntry=entry.copy(role="上车",brt=false,raw="",recordedAmount=null)
        val processExit=exit.copy(role="下车")
        val process=TripExport.journeyEndpoints(journey.copy(mode=2,points=listOf(processExit,processEntry))).last()
        assertEquals("",process.terminal)
        assertEquals("可上车",TripExport.fare(process.amount,process.role,process.credit,process.entryRecorded))
        assertEquals(1,TripExport.journeyEndpoints(journey.copy(points=listOf(exit))).size)
    }

    @Test fun cardPackSnapshotKeepsTheCompleteReadResult() {
        val history=TripHistory(
            journeys=listOf(Journey("20261214100506",1,"轨道交通","出站","过程记录","¥2.00","¥8.00",false,
                listOf(TripPoint(city="测试市",station="测试站",role="出站")),raw="交易明细")),
            wallet=listOf(WalletEntry("圈存","02","¥10.00",true,"2026-12-14","09:30:00")),
            notes=listOf("卡内记录说明"),offers=listOf(Offer("月度优惠","已读到","卡内优惠明细")),
            processRecords=listOf(ProcessRecord("20261214100505","2026-12-14","10:05:05","过程明细",1)),
            issuerCity="3930"
        )
        val fields=listOf(
            TripCardPack.Field("卡片名称","测试卡",null),
            TripCardPack.Field("有效期","20260101？-20361231",null,listOf(TripCardPack.Mark(8,9,help="来源不一致"))),
            TripCardPack.Field("备注说明","仅供参考",null)
        )
        val names=TripCardPack.Names("正式卡名","纪念卡面")
        val saved=TripCardPack.Snapshot(history,"310499990000001234","发卡机构","测试卡","正式卡名",fields,names)
        val gson=com.google.gson.Gson()
        val restored=gson.fromJson(gson.toJson(saved),TripCardPack.Snapshot::class.java)
        assertEquals(saved,restored)
        assertEquals("卡片名称",restored.names?.label())
        assertEquals("纪念卡面",restored.names?.copy(alternate=true)?.value())
        assertEquals("正式卡名",restored.officialName)
    }
    @Test fun preservesTwelveColumnsAndDoesNotPretendToKnowModel() {
        assertEquals(listOf("卡片名称","系统","线路站点","使用情况","数据提供","备注","终端型号","卡片厂商","芯片厂商","PSAM号","卡片版本","测试日期"),TripExport.fields)
        val line=TripExport.format("杭州市民卡","公交",TripExport.place("市政府/路北","18路"),
            TripExport.fare("¥2.00","消费"),"用户42","备注\n测试","","86F1 北京公安部一所","009D 济南华翼","012345678901")
        assertEquals("杭州市民卡/公交/市政府／路北(18)/基准价/用户42/备注 测试//86f1/009d/012345678901//",line)
        assertEquals(12,line.split("/").size)
        assertEquals("",TripExport.fare("¥50.00","圈存",true))
        assertEquals("",TripExport.fare("未核实","消费"))
        assertEquals("012345678901",TripExport.terminal("终端号 012345678901(服务厅)"))
        assertEquals("杭州市民卡",TripExport.card("杭州市民卡-后缀"))
        assertEquals("航头(18)",TripExport.place("航头","18号线"))
        assertEquals("金华站(金义东)",TripExport.place("金华站","金义东线"))
        assertEquals("413106133204",TripExport.terminalNumber("0000413106133204"))
        assertEquals(false,TripExport.ownTerminal("0000413106133204"))
        assertEquals(true,TripExport.ownTerminal("0000012345678901"))
    }
    @Test fun fareUsesRecordedActionAndOnlyVerifiedRuleLabels() {
        assertEquals("可入闸",TripExport.fare("¥0.00","进站"))
        assertEquals("可上车",TripExport.fare("¥0.00","上车"))
        assertEquals("可处理",TripExport.fare("¥3.00","补票"))
        assertEquals("",TripExport.fare("","核准"))
        assertEquals("可核准",TripExport.fareForSystem("北京地铁核准机","",TripExport.approvalEvidence("¥0.00","消费")))
        assertEquals("",TripExport.fareForSystem("北京地铁","",TripExport.approvalEvidence("","核准")))
        assertEquals("基准价",TripExport.fareForSystem("北京地铁核准机","基准价",TripExport.approvalEvidence("¥2.00","消费")))
        assertEquals("优惠109",TripExport.fareOptions("优惠109").first())
        org.junit.Assert.assertTrue(TripExport.fareOptions("").containsAll(listOf("可核准","有条件0元","不可上车","不可处理")))
        org.junit.Assert.assertFalse(TripExport.fareOptions("").contains("未扣费"))
        assertEquals("",TripExport.fare("","进站"))
        assertEquals("可入闸",TripExport.fare("","进站",entryRecorded=true))
        assertEquals("有条件0元",TripExport.fare("¥0.00","出站"))
        assertEquals("有条件0元",TripExport.fare("¥0.00","下车"))
        assertEquals("有条件0元",TripExport.fare("¥0.00","消费"))
        assertEquals("零元结算",TripExport.fareGroups("有条件0元").first().label)
        assertEquals(listOf("有条件0元","0元"),TripExport.fareGroups("有条件0元").first().values)
        assertEquals("可上车",TripExport.fareGroups("可上车").first().values.first())
        assertEquals("终端处理",TripExport.fareGroups("可核准").first().label)
        assertEquals("可出闸",TripExport.fare("¥0.00","出站",verifiedFareLabel="可出闸"))
        assertEquals("有条件0元",TripExport.fare("¥0.00","出站",verifiedFareLabel="有条件0元"))
        assertEquals("0元",TripExport.fare("¥0.00","消费",verifiedFareLabel="0元"))
        assertEquals("同本地优惠3",TripExport.fare("¥3.00","下车",verifiedFareLabel="同本地优惠3"))
        assertEquals("优惠101",TripExport.fare("¥0.00","消费",verifiedFareLabel="优惠101"))
        assertEquals("9.5折",TripExport.fare("¥1.90","消费",verifiedFareLabel="9.5折"))
        assertEquals("",TripExport.fare("¥1.90","消费",verifiedFareLabel="有条件0元"))
        assertEquals("",TripExport.fare("¥0.00","消费",verifiedFareLabel="未扣费"))
    }
    @Test fun testDateUsesTheActualCalendar() {
        assertEquals("2026-12-13",TripExport.testDate("20261213203745"))
        assertEquals("2024-02-29",TripExport.testDate("20240229"))
        assertEquals("",TripExport.testDate("2026-02-29"))
        assertEquals("",TripExport.testDate("00000000000000"))
        assertEquals("",TripExport.testDate("日期未核实"))
    }
    @Test fun knownSystemUsesWebsiteOptionInsteadOfBrandAlias() {
        assertEquals("厦门快速公交",TripExport.siteSystem("3930",2,true,"消费","厦门BRT",""))
        assertEquals("天津轨道交通",TripExport.siteSystem("1121",1,false,"消费","天津地铁",""))
        org.junit.Assert.assertTrue(TripExport.siteOptions("1210").contains("石家庄公交"))
        assertEquals("上海地铁BOM",TripExport.siteSystem("2900",1,false,"补票","上海地铁","18号线"))
        assertEquals("上海地铁",TripExport.siteSystem("2900",1,false,"出站","上海地铁","18号线"))
        assertEquals("上海金山铁路BOM",TripExport.siteSystem("2900",1,false,"补票","上海地铁","金山铁路"))
        assertEquals("厦门快速公交BOM",TripExport.siteSystem("3930",2,true,"补票","厦门BRT",""))
        assertEquals("",TripExport.siteSystem("3380",1,false,"补票","金华轨道交通","金义东线"))
        assertEquals("",TripExport.siteSystem("2900",1,false,"消费","上海地铁","机场联络线"))
    }

    @Test fun overstayRemarkDoesNotReplaceOrDuplicateUserNotes() {
        assertEquals("补扣费",TripRailUpdates.withRemark("",TripRailUpdates.Reason.OVERSTAY))
        assertEquals("补扣费；自填备注",TripRailUpdates.withRemark("自填备注",TripRailUpdates.Reason.OVERSTAY))
        assertEquals("补扣费；自填备注",TripRailUpdates.withRemark("补扣费；自填备注",TripRailUpdates.Reason.OVERSTAY))
        assertEquals("自填备注",TripRailUpdates.withRemark("自填备注",null))
    }

    @Test fun onlyTheCurrentLocalDayOmitsTheLastDateFieldAndSeparator() {
        val values=listOf("测试卡","系统","881","基准价","ID","","","863b","009d","413100000000","版本1","2026-12-24")
        val expected="测试卡/系统/881/基准价/ID///863b/009d/413100000000/版本1"
        assertEquals(expected,TripExport.formatFields(values,today="2026-12-24"))
        assertEquals(expected+"/2026-12-24",TripExport.formatFields(values,today="2026-12-25"))
        assertEquals(expected+"/",TripExport.formatFields(values.dropLast(1)+listOf(""),today="2026-12-24"))
        assertEquals(expected,TripExport.formatFields(values.dropLast(1)+listOf("20261224"),today="2026-12-24"))
        org.junit.Assert.assertTrue(TripExport.isSameTestDate("20261224231500",today="2026-12-24"))
        org.junit.Assert.assertFalse(TripExport.isSameTestDate("2026-02-29",today="2026-12-24"))
    }

    @Test fun validatesFirstFiveAndCopiesEditedTerminalAndVersion() {
        val v=listOf("卡","自定义系统","881","基准价","用户","粤A/备注","型号","","","可编辑终端号","版本")
        assertEquals(null,TripExport.missing(v))
        assertEquals(4,TripExport.missing(v.toMutableList().apply { this[4]=" " }))
        assertEquals("卡/自定义系统/881/基准价/用户/粤A／备注/型号///可编辑终端号/版本/",TripExport.formatFields(v))
    }
    @Test fun prefixIsForBusOnlyAndRespectsAnExistingPlate() {
        assertEquals("闽D",TripExport.prefix("3930","厦门公交"))
        assertEquals("京",TripExport.prefix("1000","北京公交"))
        assertEquals("津",TripExport.prefix("1121","天津公交"))
        assertEquals("粤E",TripExport.prefix("5880","佛山公交"))
        assertEquals("",TripExport.prefix("2900","上海公交站"))
        assertEquals("",TripExport.prefix("3930","厦门快速公交"))
        assertEquals("粤A12345 备注",TripExport.prefillRemark("粤A12345 备注","闽D"))
        assertEquals("闽D 原备注",TripExport.prefillRemark("原备注","闽D"))
        assertEquals(listOf("日照","日照莒县交发","日照五莲","日照岚山","日照莒县浮来春"), TripExport.cardOptions("3104931700000000"))
        assertEquals(emptyList<String>(),TripExport.cardOptions("无效"))
    }
    @Test fun exportsKnownJinhuaVendingPlaceCodeSeparatelyFromLocation() {
        assertEquals("8CFCA0271249888",TripExport.recordPlace("李渔路八一南街口/路北","自动售货机",true,"413106115838"))
        assertEquals("8CFCA0271249888",TripExport.recordPlace("李渔路八一南街口/路北","自动售货机",true,"0000413106115838"))
        assertEquals("",TripExport.recordPlace("市工商银行/八一北街","自动售货机",true,"413106117686"))
        assertEquals("李渔路八一南街口,路北",TripExport.recordRemark("李渔路八一南街口/路北","",true))
        assertEquals("",TripExport.recordPlace("市工商银行/回溪街","自动售货机",true,"413106115718"))
        assertEquals("市工商银行,回溪街",TripExport.recordRemark("市工商银行/回溪街","",true))
    }

    @Test fun exportsStationSuffixAsRemark() {
        assertEquals("人民广场" to "回溪街",TripExport.stationParts("人民广场/回溪街"))
        assertEquals("人民广场",TripExport.recordPlace("人民广场/回溪街","自动售货机"))
        assertEquals("",TripExport.recordPlace("","自动售货机"))
        assertEquals("航头(18)",TripExport.recordPlace("航头","18号线"))
        assertEquals("路北；原备注",TripExport.recordRemark("市政府/路北","原备注"))
        assertEquals("路北",TripExport.recordRemark("市政府/路北","路北"))
        assertEquals("原备注",TripExport.recordRemark("市政府","原备注"))
        assertEquals("",TripExport.recordPlace("工商银行/八一北街","自动售货机",jinhuaVending=true))
        assertEquals("工商银行,八一北街；原备注",TripExport.recordRemark("工商银行/八一北街","原备注",jinhuaVending=true))
        assertEquals("浙师大公交站",TripExport.recordRemark("浙师大公交站","",jinhuaVending=true))
        assertEquals("原备注",TripExport.recordRemark("","原备注",jinhuaVending=true))
    }
}
