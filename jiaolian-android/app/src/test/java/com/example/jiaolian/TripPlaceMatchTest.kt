package com.example.jiaolian

import org.junit.Assert.*
import org.junit.Before
import org.junit.After
import org.junit.Test

class TripPlaceMatchTest {
    @Before fun load() { DataStore.testAssets={java.io.File("src/main/assets",it).readText()} }
    @After fun clear() { DataStore.testAssets=null }
    private fun entry(kind:String,mode:String,city:String,place:String,clock:String,amount:String="00000000",term:String="00".repeat(8)) =
        kind+term+mode+place+amount+"00000400"+"20261210"+clock+city+"00".repeat(14)
    @Test fun jinhuaNewVendingTerminalMatches() {
        for((id,station) in mapOf(
            "413106117595" to "北苑小区/路西",
            "413106116072" to "北苑小区/路东",
            "413106117676" to "交警一大队/路西",
            "413106116138" to "交警一大队/路东",
            "413106117639" to "后山村/路西",
            "413106115736" to "后山村/路东"
        )) {
            val raw=entry("06","02","3380","00620001002400","173244","000001F4","0000"+id)
            val point=TripRecords.parse(mapOf("1E" to listOf(raw))).journeys.single().points.single()
            assertTrue(id,point.jinhuaBrt)
            assertEquals(id,station,point.station)
        }
    }
    @Test fun beijingOperatorsUseHexadecimalRouteAndQualifiedExceptions() {
        val cases=listOf(
            Triple(49,"0027","通49路"),
            Triple(2123,"0021","昌123路"),
            Triple(79,"0020","密79路"),
            Triple(80,"001F","郊80路"),
            Triple(2,"0023","兴航城2路"),
            Triple(721,"0024","兴72路外"),
            Triple(62,"0014","运通62路"),
            Triple(24034,"0013","专34路"),
            Triple(26034,"0013",""),
            Triple(62310,"0001","夜310路"),
            Triple(31178,"0001","房178路"),
            Triple(405,"0012","T405路"),
            Triple(38021,"0001","快速直达专线139"),
            Triple(38159,"0001","快速直达专线213"),
            Triple(37955,"0001","通勤东方太阳城"),
            Triple(40001,"0001","燕郊专线"),
            Triple(40406,"0001","副中心三大建筑摆渡车"),
            Triple(11052,"0001","雄安高铁巴士2线旅游专线"),
            Triple(53090,"002F","平谷–三河"),
            Triple(3277,"0088",""),
        )
        for((n,mark,expected) in cases) {
            val field=n.toString(16).uppercase().padStart(4,'0')+"0000"+mark+"00"
            assertEquals(field,expected,Transport.bus("1000",field,""))
        }
        val event=entry("06","02","1000","00310000002700","123044")
        assertEquals("通49路",TripRecords.parse(mapOf("1E" to listOf(event))).journeys.single().points.single().route)
    }

    @Test fun shenzhenNumericRouteWinsAndTerminalFallbackExpiresAtFour() {
        val terminal="0000000020000001"
        assertEquals("123路",Transport.bus("5840","04CF0000000000",terminal,"20250101035959"))
        assertEquals("963",Transport.bus("5840","00000000000000",terminal,"20250101035959"))
        assertEquals("",Transport.bus("5840","00000000000000",terminal,"20250101040000"))
        assertEquals("",Transport.bus("5840","00000000000000",terminal,""))
        assertEquals("123路",Transport.bus("5840","04CF0000000000",terminal,"20250101040000"))
    }

    @Test fun suzhouAuxiliaryLayoutDoesNotSwitchTheTransactionCityToKunshan() {
        val field="98010000000000"
        assertEquals("夜专1路",Transport.bus("3050",field,"",routingArea="3052"))
        assertNotEquals("夜专1路",Transport.bus("3052",field,"",routingArea="3052"))
        val raw=entry("06","02","3050",field,"123044").replaceRange(72,76,"3052")
        val point=TripRecords.parse(mapOf("1E" to listOf(raw))).journeys.single().points.single()
        assertEquals("3050",point.code)
        assertEquals("夜专1路",point.route)
        assertEquals("半岛旅游线",Transport.bus("3050","0024C900000000",""))
        assertEquals("夜专2路",Transport.bus("3050","00980200000000","",routingArea="3050"))
    }

    @Test fun qingdaoLayoutsKeepDecimalAndHexadecimalRoutesSeparate() {
        assertEquals("理工大学校园专线",Transport.bus("4520","88088900000000",""))
        assertEquals("8808路",Transport.bus("4520","88088900010000",""))
        assertEquals("隧道6",Transport.bus("4520","00B40000000000",""))
        assertEquals("临3",Transport.bus("4520","71130000000000",""))
    }

    @Test fun regionalRoutingMatchesVerifiedSourceSamples() {
        val cases = listOf(
            listOf("1121", "00010000000000", "1路", "", "1121"),
            listOf("1121", "00120000000000", "12路", "", "1121"),
            listOf("1121", "00640000000000", "64路", "", "1121"),
            listOf("1121", "01000100000000", "100路", "", "1121"),
            listOf("1210", "00000001000000", "1路", "", "1210"),
            listOf("1210", "00000007000000", "7路", "", "1210"),
            listOf("1210", "00000012340000", "12路", "", "1210"),
            listOf("1210", "00000081000000", "81路", "", "1210"),
            listOf("1340", "00010000000000", "106路", "", "1340"),
            listOf("1340", "00710000000000", "13区间", "", "1340"),
            listOf("1340", "03E90000000000", "K1路", "", "1340"),
            listOf("1340", "03EA0000000000", "2路", "", "1340"),
            listOf("1380", "31010000000000", "K1路", "", "1380"),
            listOf("1380", "31020000000000", "K2路", "", "1380"),
            listOf("1380", "31030000000000", "K3路", "", "1380"),
            listOf("1710", "00000000000100", "72路", "", "1710"),
            listOf("1710", "00010000000000", "73路", "", "1710"),
            listOf("1710", "00120000000000", "90路", "", "1710"),
            listOf("1710", "00640000000000", "172路", "", "1710"),
            listOf("1750", "03E90000000000", "10路", "", "1750"),
            listOf("1750", "09C50000000000", "25路", "", "1750"),
            listOf("1750", "0C810000000000", "32路", "", "1750"),
            listOf("1750", "0D490000000000", "34路", "", "1750"),
            listOf("2011", "11010000000000", "1路", "", "2011"),
            listOf("2011", "11020000000000", "2路", "", "2011"),
            listOf("2011", "11090000000000", "9路", "", "2011"),
            listOf("2210", "00001100000000", "V100路", "", "2210"),
            listOf("2210", "00001101000000", "V101路", "", "2210"),
            listOf("2210", "00001154000000", "V154路", "", "2210"),
            listOf("2210", "00001156000000", "V156路", "", "2210"),
            listOf("2280", "01000000000000", "1路", "", "2280"),
            listOf("2280", "09990000000000", "9路", "", "2280"),
            listOf("2280", "10010000000000", "10路", "", "2280"),
            listOf("2280", "11110000010100", "11路", "", "2280"),
            listOf("2330", "00100000000000", "1路", "", "2330"),
            listOf("2330", "11000101000100", "110路", "", "2330"),
            listOf("2330", "99900000000000", "999路", "", "2330"),
            listOf("2420", "09000100000000", "304路", "", "2420"),
            listOf("2420", "09123400000000", "322路", "", "2420"),
            listOf("2420", "09990000000000", "457路", "", "2420"),
            listOf("2420", "0F000000000000", "840路", "", "2420"),
            listOf("2430", "09000100000000", "304路", "", "2430"),
            listOf("2430", "09123400000000", "322路", "", "2430"),
            listOf("2430", "09990000000000", "457路", "", "2430"),
            listOf("2430", "0F000000000000", "840路", "", "2430"),
            listOf("2640", "00000100000000", "1路", "", "2640"),
            listOf("2640", "00000700000000", "7路", "", "2640"),
            listOf("2640", "00001234000000", "12路", "", "2640"),
            listOf("2640", "00008100000000", "81路", "", "2640"),
            listOf("2690", "09010000000000", "环1路", "", "2690"),
            listOf("2690", "09020000000000", "环2路", "", "2690"),
            listOf("2690", "09090000000000", "环9路", "", "2690"),
            listOf("3010", "00000000001300", "高淳公交", "", "3010"),
            listOf("3010", "00010000000100", "仪征1路", "", "3010"),
            listOf("3010", "00020000000100", "仪征2路", "", "3010"),
            listOf("3010", "00120000000100", "仪征12路", "", "3010"),
            listOf("3020", "00020000000000", "江阴2路", "", "3020"),
            listOf("3020", "00030000000000", "江阴3路", "", "3020"),
            listOf("3020", "00120000000000", "江阴18路", "", "3020"),
            listOf("3020", "00630000000000", "江阴99路", "", "3020"),
            listOf("3040", "00810000000000", "B1路", "", "3040"),
            listOf("3040", "00820000000000", "B2路", "", "3040"),
            listOf("3040", "08100000000000", "B10路", "", "3040"),
            listOf("3040", "08110000000000", "B11路", "", "3040"),
            listOf("3050", "01000100000000", "游1路", "", "3050"),
            listOf("3050", "01000700000000", "游7路", "", "3050"),
            listOf("3050", "01008100000000", "游81路", "", "3050"),
            listOf("3050", "01123400000000", "游1234路", "", "3050"),
            listOf("3110", "29000000000000", "B支", "", "3110"),
            listOf("3120", "00000000007000", "仪征公交", "", "3120"),
            listOf("3120", "00120000008000", "高邮1路", "", "3120"),
            listOf("3120", "00640000008000", "高邮6路", "", "3120"),
            listOf("3120", "01000100000000", "10路", "", "3120"),
            listOf("3140", "07120000000000", "新区公交", "", "3140"),
            listOf("3140", "08150000000000", "定制公交7号线", "", "3140"),
            listOf("3140", "09020000000000", "K332路", "", "3140"),
            listOf("3140", "09050000000000", "K335路", "", "3140"),
            listOf("3320", "00100000000000", "1路", "", "3320"),
            listOf("3320", "00600000000000", "6路", "", "3320"),
            listOf("3320", "01000100000000", "10路", "", "3320"),
            listOf("3320", "01200000000000", "12路", "", "3320"),
            listOf("3330", "10010000000000", "1路", "", "3330"),
            listOf("3330", "10030000000000", "55路", "", "3330"),
            listOf("3330", "10040000000000", "6路", "", "3330"),
            listOf("3330", "10110000000000", "31路", "", "3330"),
            listOf("3370", "00010000000100", "1路", "", "3370"),
            listOf("3370", "00010002000000", "2路", "", "3370"),
            listOf("3370", "00010004000000", "4路", "", "3370"),
            listOf("3370", "00010006000000", "6路", "", "3370"),
            listOf("3750", "00010001000000", "全椒1路", "", "3750"),
            listOf("3750", "00120001000000", "全椒12路", "", "3750"),
            listOf("3750", "00640001000000", "全椒64路", "", "3750"),
            listOf("3750", "01230001000000", "全椒123路", "", "3750"),
            listOf("3910", "00001001000000", "K1路", "", "3910"),
            listOf("3910", "00001002000000", "K2路", "", "3910"),
            listOf("3910", "00001009000000", "K9路", "", "3910"),
            listOf("3950", "01010000000000", "K101路", "", "3950"),
            listOf("3950", "01020000000000", "K102路", "", "3950"),
            listOf("3950", "01090000000000", "K109路", "", "3950"),
            listOf("4210", "03010000000000", "进贤1路", "", "4210"),
            listOf("4210", "03020000000000", "进贤2路", "", "4210"),
            listOf("4210", "03070000000000", "进贤7路", "", "4210"),
            listOf("4210", "03090000000000", "进贤9路", "", "4210"),
            listOf("4220", "00010000000000", "1路", "", "4220"),
            listOf("4220", "00120000000000", "12路", "", "4220"),
            listOf("4220", "00640000000000", "64路", "", "4220"),
            listOf("4220", "01230000000000", "123路", "", "4220"),
            listOf("4330", "00000001000000", "1路", "", "4330"),
            listOf("4330", "00000007000000", "7路", "", "4330"),
            listOf("4330", "00000012340000", "12路", "", "4330"),
            listOf("4330", "00000081000000", "81路", "", "4330"),
            listOf("4630", "01123400000000", "12路", "", "4630"),
            listOf("4630", "01230000000000", "23路", "", "4630"),
            listOf("4630", "01910000000000", "91路", "", "4630"),
            listOf("4630", "05010000000000", "游1路", "", "4630"),
            listOf("4680", "00470000000000", "陵城1路", "", "4680"),
            listOf("4680", "00480000000000", "陵城2路", "", "4680"),
            listOf("4680", "004F0000000000", "陵城9路", "", "4680"),
            listOf("4710", "30010000000000", "G1路", "", "4710"),
            listOf("4710", "30020000000000", "G2路", "", "4710"),
            listOf("4710", "30060000000000", "G6路", "", "4710"),
            listOf("4930", "00000001000000", "1路", "", "4930"),
            listOf("4930", "00000007000000", "7路", "", "4930"),
            listOf("4930", "00000012340000", "12路", "", "4930"),
            listOf("4930", "00000081000000", "81路", "", "4930"),
            listOf("5110", "00000100000000", "1路", "", "5110"),
            listOf("5110", "00000700000000", "7路", "", "5110"),
            listOf("5110", "00001234000000", "12路", "", "5110"),
            listOf("5110", "00008100000000", "81路", "", "5110"),
            listOf("5510", "10010000000000", "W1路", "", "5510"),
            listOf("5510", "10020000000000", "W2路", "", "5510"),
            listOf("5510", "11000101000100", "W100路", "", "5510"),
            listOf("5510", "11110000010100", "W111路", "", "5510"),
            listOf("5620", "09000100000000", "304路", "", "5620"),
            listOf("5620", "09123400000000", "322路", "", "5620"),
            listOf("5620", "09990000000000", "457路", "", "5620"),
            listOf("5620", "0F000000000000", "840路", "", "5620"),
            listOf("5850", "0F010000000000", "K10路", "", "5850"),
            listOf("5850", "1F010001000100", "K1/K11", "", "5850"),
            listOf("6140", "01550000000000", "阳和专线", "", "6140"),
            listOf("6140", "02590000000000", "定制公交", "", "6140"),
            listOf("6140", "02BD0000000000", "柳江1路", "", "6140"),
            listOf("6140", "02BE0000000000", "柳江2路", "", "6140"),
            listOf("6410", "04030000000000", "3路", "", "6410"),
            listOf("6410", "04470000000000", "47路", "", "6410"),
            listOf("6410", "04490000000000", "49路", "", "6410"),
            listOf("6410", "06990000000000", "99路", "", "6410"),
            listOf("6670", "00000501000000", "T501路", "", "6670"),
            listOf("6670", "00000502000000", "T502路", "", "6670"),
            listOf("6670", "00000504000000", "T504路", "", "6670"),
            listOf("6670", "00005001000000", "T1路", "", "6670"),
            listOf("7380", "40010000000000", "K1路", "", "7380"),
            listOf("7380", "40020000000000", "K2路", "", "7380"),
            listOf("7380", "40090000000000", "K9路", "", "7380"),
            listOf("7910", "40010000000000", "1路", "", "7910"),
            listOf("7910", "40020000000000", "2路", "", "7910"),
            listOf("7910", "49980000000000", "998路", "", "7910"),
            listOf("7990", "88000100000000", "4816路", "", "7990"),
            listOf("7990", "88123400000000", "4834路", "", "7990"),
            listOf("7990", "88880000000000", "4952路", "", "7990"),
            listOf("8040", "20010000000000", "1路", "", "8040"),
            listOf("8040", "20020000000000", "2路", "", "8040"),
            listOf("8040", "20040000000000", "4路", "", "8040"),
            listOf("8040", "20060000000000", "6路", "", "8040"),
            listOf("8210", "80010000000000", "新区1路", "", "8210"),
            listOf("8210", "80020000000000", "新区2路", "", "8210"),
            listOf("8210", "80990000000000", "新区99路", "", "8210"),
            listOf("8590", "01123400000000", "12路", "", "8590"),
            listOf("8590", "01230000000000", "23路", "", "8590"),
            listOf("8590", "01910000000000", "91路", "", "8590"),
            listOf("8590", "09990000000000", "99路", "", "8590"),
            listOf("2640", "00100000000000", "10路", "20220101075959", ""),
            listOf("2640", "00100000000000", "16路", "20220101080000", ""),
            listOf("2640", "00100001000000", "16路", "20211230000000", ""),
        )
        for((city,field,expected,stamp,aux) in cases) {
            assertEquals("$city/$field/$stamp",expected,Transport.bus(city,field,"",stamp,aux))
        }
        val wenzhou=entry("06","02","3330","12640000000000","123044")
        assertEquals("月光2号线",TripRecords.parse(mapOf("1E" to listOf(wenzhou))).journeys.single().points.single().route)
        val shaoxing=entry("06","02","3370","00019020000000","123044")
        assertEquals("袍江灵活公交",TripRecords.parse(mapOf("1E" to listOf(shaoxing))).journeys.single().points.single().route)
    }

    @Test fun terminalStopsUseExactCityPsamAndKeepCanonicalStationPriority() {
        val tests=listOf(
            listOf("3010","02","0000413100002469","中山桥北",""),
            listOf("6510","02","0000000100212614","红牌楼东",""),
            listOf("1610","01","0000413180000003","龙兴街","2号线")
        )
        for((city,mode,term,stop,line) in tests){
            val p=TripRecords.parse(mapOf("1E" to listOf(
                entry("06",mode,city,"00000000000000","123044",term=term)
            ))).journeys.single().points.single()
            assertEquals(stop,p.station)
            assertEquals(line,p.route)
        }
        assertNull(Transport.cityTerminalStop("2900",2,"0000000100212614"))
        assertNull(Transport.cityTerminalStop("3010",1,"0000413100002469"))
        assertNull(Transport.cityTerminalStop("1610",1,"1234413180000003"))
        val canonical=Transport.cityTerminalStop("1610",1,"0000413180000003")
        assertEquals("龙兴街",canonical?.second)
    }

    @Test fun xiamenBrtAndOrdinaryBus() {
        for((code,station) in listOf("21010302" to "第一码头","21110202" to "卧龙晓城","21270303" to "中科院")) {
            val j=TripRecords.parse(mapOf("1E" to listOf(entry("04","02","3930",code+"000000","123044")))).journeys.single()
            val p=j.points.single()
            assertEquals(station,p.station); assertEquals("",p.route); assertTrue(p.brt)
            assertEquals("厦门BRT",Transport.brand(p,2)!!.label)
            assertEquals("",j.displayAction); assertTrue(p.raw.contains(station))
        }
        val normal=TripRecords.parse(mapOf("1E" to listOf(entry("06","02","3930","08810000000000","130155")))).journeys.single()
        assertEquals("881路",normal.points.single().route);assertFalse(normal.points.single().brt)
        assertEquals("",normal.displayAction)
        assertTrue(normal.raw.contains("06(单次消费)"))
    }
    @Test fun exactMappingsAndPictograms() {
        assertEquals("G6",Transport.bus("1610","01560000000000",""))
        assertEquals("BRT 2",Transport.bus("6110","88020000000000",""))
        assertEquals("BRT",Transport.bus("3610","09990000000000",""))
        assertEquals("12路",Transport.bus("3660","00120000000000",""))
        assertEquals("",Transport.bus("3660","10120000000000",""))
        assertEquals("Z1",Transport.bus("5130","70000000000000",""))
        assertEquals("T2",Transport.bus("8510","20010000851000",""))
        assertEquals("上海磁浮",Transport.brand(TripPoint(route="磁浮线",code="2900"),1)?.label)
        assertEquals("杭海城际",Transport.brand(TripPoint(route="杭海城际",code="3350"),10)?.label)
        assertNull(Transport.brand(TripPoint(route="机场联络线",code="2900"),1))
        assertEquals("⛴️",TripModeIcon.forPoint(9,TripPoint()).glyph)
        assertEquals("🚌",TripModeIcon.forPoint(2,TripPoint(station="某某加油站")).glyph)
        assertEquals("⛽",TripModeIcon.forPoint(0,TripPoint(),TripModeIcon.Merchant.FUEL).glyph)
        assertEquals("🏪",TripModeIcon.forPoint(0,TripPoint(),TripModeIcon.Merchant.CONVENIENCE).glyph)
        assertTrue(TripModeIcon.forPoint(2,TripPoint(jinhuaBrt=true)).vending)
        assertTrue(TripModeIcon.forPoint(2,TripPoint(jinhuaBrt=true)).glyph.isEmpty())
    }
    @Test fun oneEUsesCrossRegionRulesWithoutRewritingTheRecordedCity() {
        fun raw(city:String,tag:String,route:String="006FABCD900000",mode:String="02") =
            entry("06",mode,city,route,"123044").replaceRange(72,76,tag)
        val beijing=raw("1000","0000")
        assertEquals("1340",Transport.busRuleRegion(beijing))
        val point=TripRecords.parse(mapOf("1E" to listOf(beijing))).journeys.single().points.single()
        assertEquals("雄安新1",point.route)
        assertEquals("1000",point.code)
        assertNull(Transport.busRuleRegion(raw("1000","1340","006FABCD901000")))
        assertEquals("3163",Transport.busRuleRegion(raw("4910","3160")))
        assertNull(Transport.busRuleRegion(raw("4910","3161")))
        assertEquals("3615",Transport.busRuleRegion(raw("2380","3610")))
        assertEquals("3020",Transport.busRuleRegion(raw("2140","0000")))
        assertNull(Transport.busRuleRegion(raw("2380","3610",mode="01")))
        assertNull(Transport.busRuleRegion(beijing.dropLast(2)))
    }
    @Test fun oneEUsesExactInstitutionPrefixAndKeepsRecordedCity() {
        fun raw(city:String,prefix:String,route:String="0389ABCDEF0000",mode:String="02") =
            entry("06",mode,city,route,"123044").replaceRange(68,84,prefix+"FFFFFFFF")
        for((prefix,city) in mapOf("13051750" to "1750","03061770" to "1770","13734750" to "4750","15614540" to "4540")) {
            assertEquals(city,Transport.busRuleRegion(raw("2900",prefix)))
        }
        val point=TripRecords.parse(mapOf("1E" to listOf(raw("2900","13051750")))).journeys.single().points.single()
        assertEquals("Z1路",point.route)
        assertEquals("2900",point.code)
        assertNull(Transport.busRuleRegion(raw("2900","13061770")))
        assertNull(Transport.busRuleRegion(raw("2900","13734750",mode="01")))
        val suzhou=raw("2900","12343050","00476011000000")
        assertEquals("3050",Transport.busRuleRegion(suzhou,"2900"))
        assertNull(Transport.busRuleRegion(suzhou,"3052"))
        assertNull(Transport.busRuleRegion(suzhou))
        val matched=TripRecords.parse(mapOf("1E" to listOf(suzhou)),TripFareBadges.Card("2900")).journeys.single().points.single()
        assertEquals("730/吴江临沪专线",matched.route)
        assertEquals("2900",matched.code)
    }
    @Test fun kunshanAndJurongKeepDistinctLayouts() {
        val ks=mapOf("040100003052" to "C1路","000444000000" to "C2路","000701000000" to "T1路",
            "002101000000" to "210a路","003209000000" to "微巴9号线","003211000000" to "",
            "003599000000" to "W599路","003906000000" to "示范区6","005010000000" to "C10路","009001000000" to "1区间")
        ks.forEach { (raw,name)->assertEquals(raw,name,Transport.bus("3052",raw+"00","")) }
        assertEquals("",Transport.bus("3052","00321000000000",""))
        val jr=mapOf("673200000010" to "句容西站–句容客运中心","973000000010" to "拥军线",
            "973100000010" to "拥军2线","970100000010" to "1路","972100000010" to "721路",
            "910000000019" to "城乡公交","910100000019" to "101路")
        jr.forEach { (raw,name)->assertEquals(raw,name,Transport.bus("3142",raw+"00","")) }
        val raw=entry("06","02","3010","67320000001000","123044")
        val p=TripRecords.parse(mapOf("1E" to listOf(raw))).journeys.single().points.single()
        assertEquals("句容西站–句容客运中心",p.route)
        assertEquals("3010",p.code)
        assertNull(Transport.busRuleRegion(entry("06","01","3010","67320000001000","123044")))
        assertNull(Transport.busRuleRegion(entry("06","02","3010","67320000001100","123044")))
    }
    @Test fun haikouSpecialRecordDoesNotInventABrtRoute() {
        fun raw(city:String="6410",aux:String="6410",marker:String="6900",mode:String="02",kind:String="06") =
            entry(kind,mode,city,"01230000${marker}00","123044").replaceRange(72,76,aux)
        val special=raw()
        assertTrue(Transport.suppressBusRoute(special))
        for(value in listOf(raw(city="6510"),raw(aux="6900"),raw(marker="6410"),raw(mode="01"),special.dropLast(2)))
            assertFalse(Transport.suppressBusRoute(value))
        val p=TripRecords.parse(mapOf("1E" to listOf(special))).journeys.single().points.single()
        assertEquals("",p.route); assertEquals("6410",p.code); assertFalse(p.brt)
        assertTrue(p.raw.contains("01230000690000"))
        val regular=TripRecords.parse(mapOf("1E" to listOf(raw(marker="0000")))).journeys.single().points.single()
        assertEquals("123路",regular.route)
        assertEquals("5540",Transport.busRuleRegion(raw(city="7050",kind="02")))
        assertNull(Transport.busRuleRegion(raw(city="7050",kind="06")))
        assertNull(Transport.busRuleRegion(raw(city="7050",mode="01",kind="02")))
    }
    @Test fun shanghaiBusUsesTransactionTimeForHistoricalNames() {
        assertEquals("01路",Transport.bus("2900","0001",""))
        assertEquals("835路",Transport.bus("2900","0835","","20191026035959"))
        assertEquals("71 T2",Transport.bus("2900","0835","","20191026040000"))
        assertEquals("隧道九线",Transport.bus("2900","3719","","20190810035959"))
        assertEquals("浦东73路",Transport.bus("2900","3719","","20190810040000"))
        assertEquals("南南线",Transport.bus("2900","3681","","20190810040000"))
    }
    @Test fun xuzhouResolvesTheOperatorBeforeReadingRouteDigits() {
        fun route(n:String,marker:String)=Transport.bus("3030",n+"0000"+marker,"")
        assertEquals("沛县26路",route("6026","0060"))
        assertEquals("邳州12路",route("0012","0100"))
        for(m in 1..9){
            val marker="000"+m
            for((n,label) in listOf("1003" to "3附","0401" to "游1路","0403" to "游3路",
                "0404" to "4附","0499" to "99附","0500" to "500路","0501" to "1支","0599" to "99支",
                "0710" to "710路","0711" to "11快","0799" to "99快","0800" to "800路","0999" to "999路",
                "0000" to "","1000" to "", "FFFF" to "")) assertEquals(label,route(n,marker))
        }
        assertEquals("",route("1003","0000"))
        assertEquals("",route("6026","9999"))
        assertEquals("26路",Transport.bus("3030","6026",""))
        val point=TripRecords.parse(mapOf("1E" to listOf(entry("06","02","3030","60260000006000","123044"))))
            .journeys.single().points.single()
        assertEquals("沛县26路",point.route)
    }

    @Test fun remainingExactSelectorsDoNotBecomeGlobalNumberOverrides() {
        assertEquals("1路",Transport.bus("1610","001B00000000",""))
        assertEquals("环线1",Transport.bus("3630","900100000000",""))
        assertEquals("怀远2路",Transport.bus("3630","030000000200",""))
        assertEquals("",Transport.bus("3630","030000001200",""))
        assertEquals("102路",Transport.bus("3630","000001020000",""))
        assertEquals("510路",Transport.bus("3010","603800000011",""))
        assertNotEquals("510路",Transport.bus("3010","603800000012",""))
        assertEquals("607路",Transport.bus("1340","013DABCD9000",""))
        assertNotEquals("607路",Transport.bus("1340","013DABCD9010",""))
    }

    @Test fun allImportedNamedRoutes() {
        val type=object:com.google.gson.reflect.TypeToken<Map<String,Map<String,String>>>(){}.type
        val data=com.google.gson.Gson().fromJson<Map<String,Map<String,String>>>(
            DataStore.assetText("trip-named-bus.json"),type)
        for((city,rows) in data) for((pattern,name) in rows) for(fill in listOf('0','7','F')) {
            val raw=pattern.replace('?',fill).padEnd(14,fill)
            val expected=if(name.all(Char::isDigit) || Regex("(?:[A-Z]+[0-9]+[A-Z]?|[0-9]+[A-Z])").matches(name)) name+"路" else name
            assertEquals("$city/$raw",expected,Transport.bus(city,raw,""))
        }
        assertEquals(730,data.values.sumOf { it.size })
    }
    @Test fun newlyDecodedBranchesRespectTheRawRecordSelectors() {
        assertEquals("空港10",Transport.bus("1000","00470000002D00",""))
        assertEquals("空港1路",Transport.bus("1000","003D0000002D00",""))
        assertEquals("71路",Transport.bus("1000","00470000000000",""))
        assertEquals("顺73",Transport.bus("1000","E0DE0000002C00",""))
        assertEquals("半岛旅游线",Transport.bus("3050","0024C900000000",""))
        assertEquals("730/吴江临沪专线",Transport.bus("3050","00476011000000",""))
        assertEquals("728/吴江盛泽专线",Transport.bus("3050","0A072800000000",""))
        assertNotEquals("730/吴江临沪专线",Transport.bus("3050","00576011000000",""))
        assertNotEquals("730/吴江临沪专线",Transport.bus("3052","00476011000000",""))
        val p=TripRecords.parse(mapOf("1E" to listOf(entry("06","02","1000","00470000002D00","123044"))))
            .journeys.single().points.single()
        assertEquals("空港10",p.route)
    }
    @Test fun verifiedNamedRoutesKeepRegionAndFieldGuards() {
        assertEquals("B1路",Transport.bus("4370","00010000000000",""))
        assertEquals("S303路",Transport.bus("8810","53030000000000",""))
        assertEquals("游1路",Transport.bus("8710","19010000000000",""))
        assertEquals("BRT",Transport.bus("8710","B0010000000000",""))
        assertEquals("游5",Transport.bus("1240","ABCD0019000000",""))
        assertNotEquals("游5",Transport.bus("1240","00190000000000",""))
        assertEquals("雄安新1",Transport.bus("1340","006FABCD900000",""))
        assertNotEquals("雄安新1",Transport.bus("1340","006FABCD901000",""))
        assertEquals("隧道6",Transport.bus("4520","01800000000000",""))
        assertEquals("",Transport.bus("8510","00002001851000",""))
        assertEquals("南南线",Transport.bus("2900","36810000000000",""))
    }
    @Test fun jinhuaBusRangesUseLastThreeDigits() {
        for(prefix in listOf("0","1","9")) {
            for(n in 81..85) assertEquals("B"+(n%10)+"路",Transport.bus("3380",prefix+"0"+n,""))
            for(n in 601..609) assertEquals("Y"+(n%10)+"路",Transport.bus("3380",prefix+n,""))
        }
        for(n in listOf(80,86,600,610))
            assertEquals(n.toString()+"路",Transport.bus("3380","1"+n.toString().padStart(3,'0'),""))
        assertEquals("金兰快线",Transport.bus("3380","1810",""))
        assertEquals("金武快线",Transport.bus("3380","1811",""))
        assertFalse(Transport.rules["rawBus"].orEmpty().containsKey("3380/1081"))
    }
    @Test fun namedBusRoutesAndUnknownJinhuaStop() {
        val p=TripRecords.parse(mapOf("1E" to listOf(entry("06","02","3380","10810001000000","123044"))))
            .journeys.single().points.single()
        assertEquals("B1路",p.route)
        assertEquals("",p.station)
        assertEquals("0001",p.stationCode)
        assertEquals("南南线",Transport.bus("2900","36810000000000",""))
        assertEquals("681路",Transport.bus("3380","36810000000000",""))
    }
    @Test fun recognizesOnlyInitialWuhanLoad() {
        fun row(seq:String,type:String,terminal:String)=seq+"00000000000000"+type+terminal+"20261210123044"
        val marker="000080000056"
        val first=row("0001","02",marker)
        val later=row("0002","02",marker)
        assertTrue(TripRecords.isWuhanVirtual("03765210",listOf(later,first)))
        assertFalse(TripRecords.isWuhanVirtual("03765210",listOf(later)))
        assertFalse(TripRecords.isWuhanVirtual("03765210",listOf(row("0001","06",marker))))
        assertFalse(TripRecords.isWuhanVirtual("01663310",listOf(first)))
    }
    @Test fun matchesUpdatedJinhuaTerminals() {
        for((terminal,name) in listOf(
            "413106116668" to "李渔路婺州街口/路北",
            "413106116726" to "市政府/路南",
            "413106115978" to "人民广场/回溪街",
            "413106116584" to "人民广场/八一北街",
            "413106116587" to "市体育中心/路西",
            "413106115718" to "市工商银行/回溪街",
            "413106117686" to "市工商银行/八一北街",
            "413106116622" to "八一南街双溪西路/路西",
            "413106116663" to "汽车南站/路西",
            "413106116715" to "汽车南站/路东"
        )){
            val j=TripRecords.parse(mapOf("1E" to listOf(entry("06","02","3380","00620001002400","123044",term="0000"+terminal)))).journeys.single()
            assertTrue(j.points.single().jinhuaBrt)
            assertEquals(name,j.points.single().station)
        }
    }
    @Test fun supplementSuppressesOnlyDuplicateProcessStart() {
        val buf=StringBuilder("00".repeat(128))
        fun f(i:Int,s:String){buf.replace(i*2,i*2+s.length,s)}
        f(0,"27017D");f(14,"0229002900");f(35,"0000000000000021");f(43,"0000000000000024")
        f(67,"20261210163900");f(74,"20261210214439");f(85,"0018")
        val rows=listOf(
            entry("04","01","2900","00180024000000","214439","00000190"),
            entry("08","01","2900","00180024000000","214417","0000012C"),
            entry("03","01","2900","00180021000000","163947")
        )
        val parsed=TripRecords.parse(mapOf("1A" to listOf(buf.toString()),"1E" to rows))
        assertEquals(3,parsed.journeys.size)
        assertEquals(listOf("沈梅路","沈梅路","航头"),parsed.journeys.map { it.points.single().station })
        assertEquals("补票",parsed.journeys[1].action)
        assertTrue(parsed.journeys.first().points.single().raw.contains("SFI 0x1A"))
        assertTrue(parsed.journeys.first().points.single().raw.contains("0021"))
    }
    @Test fun unmatchedProcessUsesTypeNotPosition() {
        fun raw(code:String)="27"+code+"7D"+"00".repeat(125)
        val result=TripRecords.parse(mapOf("1A" to listOf(raw("05"),raw("02"),raw("01"),raw("08"))))
        val (primary,more)=result.processRecords.partition { it.shownByDefault }
        assertEquals(listOf(2,1),primary.map { it.recordType })
        assertEquals(listOf(5,8),more.map { it.recordType })
        assertEquals("公共汽电车过程记录（1A·02）",primary[0].title)
        assertEquals("城市轨道交通过程记录（1A·01）",primary[1].title)
        assertTrue(more.all { it.raw.startsWith("SFI 0x1A") })
    }
    @Test fun issuerTerminalsDoNotDependOnTransactionTypeOrAmount() {
        for(terminal in listOf("000000032407","000000032408","000000032556","000000032557","000000002010")) {
            val expected=if(terminal.endsWith("2010"))"城南服务厅窗口" else "城南服务厅自助机"
            for(code in listOf("02","03","06","07","09")) {
                val raw="000100000000001388"+code+terminal+"20261213103846"
                val wallet=TripRecords.parse(mapOf("18" to listOf(raw))).wallet.single()
                assertEquals(code,wallet.code)
                assertEquals(terminal,wallet.terminal)
                assertEquals(expected,Transport.issuerTerminalLocation("杭州市民卡",wallet.terminal))
            }
            assertEquals("发卡机构自有终端",Transport.issuerTerminalLocation("其他交通卡",terminal))
        }
        assertEquals("发卡机构自有终端",Transport.issuerTerminalLocation("杭州市民卡","000000032409"))
        assertEquals("发卡机构自有终端",Transport.issuerTerminalLocation("杭州市民卡","012345678901"))
        for(terminal in listOf("000000000000","413106116766","32407","01234567890G")) {
            assertNull(Transport.issuerTerminalLocation("杭州市民卡",terminal))
        }
        assertNull(Transport.issuerTerminalLocation("","000000002010"))
        assertEquals("德清公共自行车",Transport.issuerTerminalLocation("杭州市民卡","000000002896"))
        assertEquals("发卡机构自有终端",Transport.issuerTerminalLocation("其他交通卡","000000002896"))
        assertEquals("杭州市民卡",Transport.issuerBrand("杭州市民卡")?.label)
    }
}
