package com.example.jiaolian

import org.junit.Test
import org.junit.Assert.*
import org.junit.Before
import org.junit.After

class TripRecordsTest {
    @Before fun setup() { DataStore.testAssets={java.io.File("src/main/assets",it).readText()} }
    @After fun cleanup() { DataStore.testAssets=null }
    private val t="20261213172445"
    private val earlier="20261213170910"
    private fun ep(time:String,code:String="09",amount:String="000001F4")=
        "0001000000"+amount+code+"010203040506"+time
    private fun tap(time:String,block:String)=
        "06"+"0000010203040506"+"0200620001000000"+block+time+"3380"+"00".repeat(14)
    @Test fun acquirerOnlyFillsMissingOrUnknownCityAndRetainsRawAuditFields() {
        fun record(city:String,acquirer:String)=
            "04"+"0000413180130458"+"01"+"00017051000100"+"000001A5000016A7"+"20261024222506"+city+acquirer+"00".repeat(6)
        val hk=record("0000","1001910100000000")
        val j=TripRecords.parse(mapOf("1E" to listOf(hk))).journeys.single()
        assertEquals("0344",j.points.single().code)
        assertEquals("尖东",j.points.single().station)
        assertTrue(j.raw.contains("城市 0000"))
        assertTrue(j.raw.contains("按收单机构匹配：香港"))
        assertTrue(j.raw.contains("收单机构 1001910100000000"))
        assertEquals("4210",Transport.transactionCity(record("FFFF","1355421000000000")))
        assertEquals("3380",Transport.transactionCity(record("3380","1001910100000000")))
        assertEquals("1750",Transport.transactionCity(record("0000","1305175000000000")))
        assertEquals("0000",Transport.transactionCity(record("0000","9999421000000000")))
        assertEquals("0000",Transport.transactionCity(record("0000","1425667000000000")))
    }

    @Test fun mtrTuenMaLineAustinToEastTsimShaTsui() {
        fun tap(kind:String,station:String,stamp:String,amount:String)=
            kind+"0000413180130458"+"01"+"0001"+station+"000100"+amount+"000016A7"+stamp+"0344"+"00".repeat(14)
        val r=TripRecords.parse(mapOf("1E" to listOf(
            tap("04","7051","20261024222506","000001A5"),
            tap("03","7000","20261024221655","00000000")
        ))).journeys.single()
        assertEquals(listOf("尖东","柯士甸"),r.points.map { it.station })
        assertEquals(listOf("屯马线","屯马线"),r.points.map { it.route })
        assertEquals("#9c2e00",Transport.color("0344","屯马线",1))
        val brand=Transport.brand(r.points.first(),1)
        assertEquals("港铁",brand?.label)
        assertEquals("香港港鐵",TripExport.siteSystem("0344",1,false,"行程",brand!!.label,"屯马线"))
    }
    @Test fun chenzhouSixPrefixUsesItsOwnLogoAndTunionfansSystem() {
        fun read(field:String,city:String="5630")=TripRecords.parse(mapOf("1E" to listOf(
            "06"+"0000010203040506"+"02"+field+"0000000000000000"+t+city+"00".repeat(14)
        ))).journeys.single().points.single()
        val p=read("60260000000000")
        assertEquals("26路",p.route)
        val brand=Transport.brand(p,2)
        assertEquals("郴州公交",brand?.label)
        assertTrue(brand?.blendWhite==true && brand.logo.isNotBlank())
        assertEquals("郴州公交",TripExport.siteSystem(p.code,2,false,"消费",brand!!.label,p.route))
        assertNull(Transport.brand(read("50260000000000"),2))
        assertNull(Transport.chenzhouBus("5632","60260000000000"))
        assertNull(Transport.chenzhouBus("5630","60A60000000000"))
    }
    @Test fun conflictingProcessMoney() {
        // Reconstructed from the displayed amounts. These are not full real card dumps.
        val history=TripRecords.parse(mapOf(
            "1E" to listOf(tap(t,"F40A000000013210"),tap(earlier,"F41C0001F4013210")),
            "18" to listOf(ep(t),ep(earlier),ep("20261117153242","02","000003E8"))))
        assertEquals(listOf("¥5.00","¥5.00"),history.journeys.map { it.amount })
        assertTrue(history.journeys.all { it.balance=="未核实" && it.points.first().city=="金华市" })
        assertEquals(listOf("复合消费","复合消费","圈存"),history.wallet.map { it.title })
        assertEquals("¥10.00",history.wallet.last().amount)
        assertEquals("62路",history.journeys.first().points.first().route)
        // 金华公交的 0001 是占位码，明细原文仍保留。
        assertEquals("",history.journeys.first().points.first().station)
        assertTrue(history.journeys.first().raw.contains("00620001000000"))
    }
    @Test fun balancesUseReadTimeAnchorAndSfi18RatherThanTheConflicting1eAmount() {
        val data=mapOf(
            "1E" to listOf(tap(t,"F40A000000013210"),tap(earlier,"F41C0001F4013210")),
            "18" to listOf(ep(t),ep(earlier),ep("20261117153242","02","000003E8")))
        val anchored=TripRecords.parse(data,walletBalance="¥40.00(透支额度¥10.00)")
        assertEquals(listOf("¥40.00","¥45.00"),anchored.journeys.map { it.balance })
        assertEquals(listOf("¥40.00","¥45.00","¥50.00"),anchored.wallet.map { it.balance })
        assertEquals("¥10.00",anchored.wallet.last().amount)
        assertNull(TripRecords.parse(data).wallet.first().balance)
        val unknownCode=TripRecords.parse(data+("18" to listOf(ep(t),ep(earlier,"AA"),ep("20261117153242","02"))),
            walletBalance="¥40.00")
        assertEquals(listOf("¥40.00",null,null),unknownCode.wallet.map { it.balance })
        val badOrder=TripRecords.parse(data+("18" to listOf(ep(earlier),ep(t))),walletBalance="¥40.00")
        assertTrue(badOrder.wallet.all { it.balance==null })
        val unlisted="20261213172000"
        val gap=TripRecords.parse(data+("1E" to (data.getValue("1E")+tap(unlisted,"000001F40000012C"))),
            walletBalance="¥40.00")
        assertEquals(listOf("¥40.00",null,null),gap.wallet.map { it.balance })
    }
    @Test fun regularTripAndStation() {
        fun rail(kind:String,time:String,stop:String)=kind+tap(time,"000001F40000012C").drop(2)
            .replace("0200620001000000","010001"+stop+"000000")
        val r=TripRecords.parse(mapOf("1E" to listOf(rail("04",t,"0012"),rail("03",earlier,"0011"))))
        assertEquals(listOf("双溪西路","金华站"),r.journeys.single().points.map { it.station })
        assertEquals("金义东线",r.journeys.single().points.first().route)
        assertEquals("¥3.00",r.journeys.single().balance)
    }
    @Test fun jinhuaBrtMunicipalTerminal() {
        val raw=tap(t,"000001F40000012C").replace("0000010203040506","0000413106115606")
            .replace("0200620001000000","0200620001002400")
        val p=TripRecords.parse(mapOf("1E" to listOf(raw))).journeys.single().points.single()
        assertTrue(p.jinhuaBrt)
        assertEquals("自动售货机",p.route)
        assertEquals("市政府/路北",p.station)
        val unknown=TripRecords.parse(mapOf("1E" to listOf(raw.replace("413106115606","413106115607"))))
        assertTrue(unknown.journeys.single().points.single().station.isBlank())
    }
    @Test fun noGuessAndRawLog() {
        val r=TripRecords.parse(mapOf("1E" to listOf(tap(t,"F40A000000013210")),
            "18" to listOf(ep(t),ep(t,"09","00000032"))))
        assertEquals("未核实",r.journeys.single().amount)
        for((file,cmd,n) in listOf(Triple("1A","D4",128),Triple("1E","F4",48),Triple("18","C4",23))) {
            val data="AB".repeat(n)+"9000"
            val text="APDU|地方钱包|交通记录 $file/1|9000|00B201"+cmd+"00|"+data
            assertTrue(ReadLog.view(text).clipboard().contains(data))
            assertFalse(ReadLog.view(text.replace("交通记录","其他")).clipboard().contains(data))
        }
    }
    @Test fun busRecordAndMissingFiles() {
        val bus=StringBuilder("00".repeat(128))
        fun field(at:Int,s:String){ bus.replace(2*at,2*at+s.length,s) }
        field(0,"27027D");field(14,"023380");field(27,"006201");field(46,earlier)
        field(58,"3380");field(70,"006202");field(89,t);field(96,"000001F4")
        val r=TripRecords.read({cmd,_->if(cmd=="00B202D400") bus.toString()+"9000" else "6A83"})
        assertEquals(listOf("下车","上车"),r.journeys.single().points.map { it.role })
        assertEquals("¥5.00",r.journeys.single().amount)
        val exit="04"+tap(t,"000001F40000012C").drop(2)
        val combined=TripRecords.parse(mapOf("1A" to listOf(bus.toString()),"1E" to listOf(exit),"18" to listOf(ep(t))))
        val pair=combined.journeys.single().points
        assertEquals(listOf("下车","上车"),pair.map { it.role })
        assertTrue(pair.first().raw.contains("SFI 0x1A"))
        assertTrue(pair.first().raw.contains("SFI 0x18"))
        assertTrue(pair.first().raw.contains("SFI 0x1E"))
        assertFalse(pair.last().raw.contains("SFI 0x1A"))
        assertEquals("¥3.00",combined.journeys.single().balance)
        assertEquals("钱包明细核对",combined.journeys.single().source)
        assertTrue(TripRecords.read({_,_->"6A82"}).journeys.isEmpty())
    }
    @Test fun connectsOnlyVerifiedMetroSupplement() {
        val entry="20261222204047"
        val inside="20261222204000"
        val supplement="20261222214417"
        val exit="20261222214439"
        fun rail(kind:String,time:String,station:String,money:String,balance:String)=
            kind+"0000010203040506"+"01"+"0018"+station+"000000"+money+balance+time+"2900"+"00".repeat(14)
        val start=rail("03",entry,"0021","00000000","00001388")
        val adjustment=rail("08",supplement,"0024","0000012C","0000125C")
        val end=rail("04",exit,"0024","00000190","000010CC")
        val process=StringBuilder("00".repeat(128))
        fun field(at:Int,value:String){ process.replace(at*2,at*2+value.length,value) }
        field(0,"27017D");field(14,"0229002900");field(35,"0000000000000021")
        field(43,"0000000000000024");field(67,inside);field(74,exit);field(85,"1818")
        val files=mapOf("1A" to listOf(process.toString()),"1E" to listOf(end,adjustment,start),
            "18" to listOf(ep(exit,amount="00000190"),ep(supplement,amount="0000012C")))
        val history=TripRecords.parse(files)
        val group=history.displayGroups().single()
        assertEquals(3,history.count)
        assertEquals(listOf(exit,supplement,entry),group.map { it.stamp })
        assertEquals(listOf("出站","补票","进站"),group.map { it.action })
        assertEquals(listOf("¥4.00","¥3.00","¥0.00"),group.map { it.amount })
        assertEquals("¥7.00",TripRecords.linkedDisplayTotal(group))
        assertNull(TripRailUpdates.reasons(history)[group[1]])
        assertEquals("未核实",TripRecords.linkedDisplayTotal(group.map { it.copy(amount="未核实") }))
        assertEquals("¥0.30",TripRecords.linkedDisplayTotal(group.take(2).mapIndexed { i,it -> it.copy(amount=if(i==0)"¥0.10" else "¥0.20") }))
        assertEquals(listOf("沈梅路","沈梅路","航头"),group.map { it.points.single().station })
        assertTrue(group[0].points.single().raw.contains("SFI 0x1A"))
        assertFalse(group[1].points.single().raw.contains("SFI 0x1A"))
        assertTrue(TripRecords.parse(files-"1A").displayGroups().none { it.size>1 })
        assertTrue(TripRecords.parse(files+("1E" to listOf(end,adjustment.replace("00180024","00180021"),start)))
            .displayGroups().none { it.size>1 })
        assertTrue(TripRecords.parse(files+("1E" to listOf(end,adjustment,start,start)))
            .displayGroups().none { it.size>1 })
        assertTrue(TripRecords.parse(files+("18" to (files.getValue("18")+ep("20261222212000","02"))))
            .displayGroups().none { it.size>1 })
    }

}
