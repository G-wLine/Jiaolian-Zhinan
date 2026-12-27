package com.example.jiaolian

import org.junit.Assert.*
import org.junit.Before
import org.junit.After
import org.junit.Test
import java.net.URI

class IinStatusTest {
    @Before fun init() { DataStore.testAssets={ java.io.File("src/main/assets",it).readText() } }
    @After fun reset() { DataStore.testAssets=null; ReaderMode.exit() }

    @Test fun statusAndMatching() {
        val engine=SearchEngine()
        val probe=mapOf("marks" to listOf("双标","住建","电子钱包"))
        fun search(s:String)=engine.search(SearchEngine.SearchOpts(keyword=s))
        assertNull(engine.matchIinTable("31047927",probe))
        assertNull(engine.matchIinTable("31051112"))
        assertEquals("未入网",engine.matchIinTable("31051112",probe)?.card?.status)
        assertEquals("满洲里",engine.matchIinTable("",mapOf("issuer" to "05462090"))?.name)
        assertNull(engine.matchIinTable("31049809"))
        assertEquals("未发卡",engine.matchIinTable("31049809",probe)?.card?.status)
        assertEquals("文山丘北",engine.matchIinTable("3104980926",probe)?.name)
        assertEquals("已退网",engine.matchIinTable("31048904")?.card?.status)
        assertNull(engine.matchIinTable("310476045"))
        assertEquals("已发卡",engine.matchIinTable("310476044",probe)?.card?.status)
        assertEquals("未入网",engine.matchIinTable("310476045",probe)?.card?.status)
        assertEquals("杭州(双标)(住建部)",engine.matchIinTable("31048801",probe)?.name)
        assertEquals("北京(电子钱包)",engine.matchIinTable("31051700",probe)?.name)
        assertEquals("温州",engine.matchIinTable("310488000008",probe)?.name)
        assertEquals("温州交运互通卡",engine.faceName("310488000000",probe))
        assertTrue(search("114514").isEmpty())
        ReaderMode.begin("978")
        assertTrue(search("114514").isEmpty())
        ReaderMode.begin("114514")
        assertEquals(76,search("114514").size)
        assertTrue(search("满洲里").isEmpty())
    }

    @Test fun deqingProductWinsWithoutRejectingPrimaryIssuingRegion() {
        val engine=SearchEngine()
        val probe=mapOf("marks" to listOf("双标","住建","电子钱包"),"issuer" to "01663310")
        val no="3104880100260000000"
        val match=requireNotNull(engine.matchIinTable(no,probe))
        assertEquals("杭州通(德清)",match.name)
        assertEquals("0026",match.matchedSeg)
        val parent=engine.primaryTransitArea(no,match)
        assertEquals("杭州市",parent?.city)
        assertNull(engine.primaryTransitArea(no,match.copy(isFallback=true)))
        val areas=engine.transitAreas(no)
        assertEquals(listOf("湖州市"),areas.map { it.city }.distinct())
        fun checked(code:String)=TransitCodes.decode(WalletInfo(provinceCode="3300",cityCode=code),
            "杭州市民卡",areas,parent)
        assertFalse(checked("3310").mismatch)
        assertEquals("3310(杭州)",checked("3310").city)
        assertFalse(checked("3360").mismatch)
        assertTrue(checked("3320").cityError)
        assertEquals("杭州(双标)(住建部)",engine.matchIinTable("3104880100240000000",probe)?.name)
        assertEquals("无锡宜兴(双标)",engine.matchIinTable("310483128000",probe)?.name)
        assertEquals("无锡江阴",engine.matchIinTable("310483129000",probe)?.name)
        assertEquals("无锡",engine.matchIinTable("310483120",probe)?.name)
        for((serial,name) in listOf("31047601005" to "海东互助","31047601007" to "海东乐都",
            "31047601008" to "海东民和","3104880589" to "金华义乌","310500100" to "儋州宝岛通")) {
            assertEquals(name,engine.matchIinTable(serial,probe-"issuer")?.name)
        }
    }

    @Test fun successfulFilesOnly() {
        val s="01663310FFFFFFFF02010310488010024002182820261213207612130000"
        assertTrue(TransitChecks.basic(s,s+"9000").isEmpty())
        assertTrue(TransitChecks.basic(s,"6A82").isEmpty())
        assertTrue("卡号不一致" in TransitChecks.basic(s,s.replace("1828","1829")+"9000"))
        assertTrue("启用日期异常" in TransitChecks.basic(s.replace("20261213","20260229"),""))
        assertTrue(TransitChecks.balance("019000",""))
        assertTrue(TransitChecks.balance("","000000000000030000000300000001009000"))
        assertFalse(TransitChecks.balance("6A82",""))
    }

    @Test fun transitWalletReads15WithoutLosingSelectOnlyFields() {
        val selected="01663310FFFFFFFF02010310488010024002182820261213207612130000"
        val file=selected.replace("01663310","01663220").replace("0201","0200")
            .replace("1828","1829").replace("20261213","20261214")
        val response=("9F0C1E"+selected+"DF0001019000").chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val reader=NfcReader()
        val info=reader.parseWalletInfo(response,TransitChecks.public15(file+"9000"))
        assertEquals("3104880100240021829",info.cardNo)
        assertEquals("2026-12-14",info.issueDate)
        assertEquals("00",info.cardStatus)
        assertEquals("01",info.algorithm)
        for(bad in listOf("6A82","00".repeat(30)+"9000","FF".repeat(30)+"9000","019000")) {
            assertEquals("3104880100240021828",reader.parseWalletInfo(response,TransitChecks.public15(bad)).cardNo)
        }
    }

    @Test fun publicApkUsesManifestHash() {
        val signer="a".repeat(64)
        val digest="b".repeat(64)
        val source=URI("https://cnb.cool/feed.json")
        val installed=AppUpdate.Installed("release","com.example.jiaolian",147,signer,34,listOf("arm64-v8a"))
        val target="https://cnb.cool/G-wLine/Jiaolian-Zhinan/-/releases/download/v1.0.39-148/Jiaolian-1.0.39-148.apk"
        val feed="""{"schema":1,"channel":"release","packageName":"com.example.jiaolian","signerSha256":"$signer","versionCode":148,"versionName":"1.0.39","minSdk":21,"notes":"更新","files":{"universal":"$target"},"sha256":"$digest"}"""
        fun offer(s:String)=AppUpdate.parse(s,source,emptySet(),installed)
        assertEquals(URI(target),offer(feed)?.nativeDownload?.url)
        assertEquals(digest,offer(feed)?.nativeDownload?.sha256)
        assertNull(offer(feed.replace(digest,"broken")))
        assertNull(offer(feed.replace("universal","arm64-v8a")))
        assertNull(offer(feed.replace("cnb.cool","other.example.org")))
        assertNull(offer(feed.replace(".apk",".html")))
    }
}
