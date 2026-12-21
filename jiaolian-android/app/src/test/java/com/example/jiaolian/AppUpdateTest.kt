package com.example.jiaolian

import java.net.URI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppUpdateTest {
    private val signer = "a".repeat(64)
    private val source = URI("https://updates.example.org/test.json")
    private val installed = AppUpdate.Installed("test", "com.zhinan.jiaolian.test", 139, signer, 34, listOf("arm64-v8a", "armeabi-v7a"))
    private fun json(
        channel: String = "test", number: String = "140", pkg: String = installed.packageName,
        cert: String = signer, sdk: Int = 21,
        files: String = """{"universal":"https://updates.example.org/download.apk"}"""
    ) = """{"schema":1,"channel":"$channel","packageName":"$pkg","signerSha256":"$cert","versionCode":$number,"versionName":"1.0.38","minSdk":$sdk,"notes":"修复读卡窗口","files":$files}"""
    private fun parse(body: String) = AppUpdate.parse(body, source, setOf("downloads.example.org"), installed)

    @Test fun onlyNewerCompatibleSignedChannel() {
        assertEquals("修复读卡窗口", parse(json())?.notes)
        assertNull(parse(json(channel = "release")))
        assertNull(parse(json(number = "139")))
        assertNull(parse(json(number = "138")))
        assertNull(parse(json(number = "140.0")))
        assertNull(parse(json(number = "2147483648")))
        assertNull(parse(json(pkg = "com.zhinan.jiaolian")))
        assertNull(parse(json(cert = "b".repeat(64))))
        assertNull(parse(json(sdk = 35)))
        assertNull(parse("{"))
    }

    @Test fun manualCheckDistinguishesLatestFromInvalidManifest() {
        fun check(body: String) = AppUpdate.result(body, source, emptySet(), installed)
        assertEquals(true, check(json(number = "139")).upToDate)
        assertEquals(true, check(json(number = "138")).upToDate)
        assertEquals(false, check(json(number = "0")).upToDate)
        assertEquals(false, check(json(number = "139", cert = "b".repeat(64))).upToDate)
        assertEquals(false, check("not JSON").upToDate)
        assertEquals(false, check(json(sdk = 35)).upToDate)
        assertNull(check(json(sdk = 35)).offer)
        assertEquals("1.0.38", check(json()).offer?.versionName)
    }

    @Test fun keepsOnlyNewerVersionNotesInDescendingOrder() {
        val body = json(number = "143").dropLast(1) + """,
          "history":[
            {"versionCode":140,"versionName":"1.0.38-beta.1","notes":"140 更新"},
            {"versionCode":142,"versionName":"1.0.38-beta.3","notes":"142 更新"},
            {"versionCode":141,"versionName":"1.0.38-beta.2","notes":"141 更新"},
            {"versionCode":139,"versionName":"已安装","notes":"不能重复显示"},
            {"versionCode":143,"versionName":"重复","notes":"不能盖掉最新说明"},
            {"versionCode":144,"versionName":"未来版","notes":"不能显示"},
            {"versionCode":"142","versionName":"非法版本号","notes":"不能显示"},
            {"versionCode":142,"versionName":"重复","notes":"不能重复显示"},
            null
          ]}""".trimIndent()
        val changes = parse(body)?.changes.orEmpty()
        assertEquals(listOf(143L, 142L, 141L, 140L), changes.map { it.versionCode })
        assertEquals(listOf("修复读卡窗口", "142 更新", "141 更新", "140 更新"), changes.map { it.notes })
        val from141 = AppUpdate.parse(body, source, emptySet(), installed.copy(versionCode = 141))
        assertEquals(listOf(143L, 142L), from141?.changes?.map { it.versionCode })
    }

    @Test fun oldAndMalformedHistoryStillDisplayLatestNotes() {
        assertEquals(listOf("修复读卡窗口"), parse(json())?.changes?.map { it.notes })
        val malformed = json().dropLast(1) + ""","history":{"a":"not an array"}}"""
        assertEquals(listOf("修复读卡窗口"), parse(malformed)?.changes?.map { it.notes })
    }

    @Test fun privateDownloadMetadataIsBoundToTestRepoAndVersion() {
        val page = "https://cnb.cool/G-wLine/Jiaolian-Test-Downloads/-/releases/tag/v1.0.38-beta.4-143-r2"
        val file = "Jiaolian-1.0.38-beta.4-143-r2.apk"
        val base = """{
            "schema":1,"channel":"test","packageName":"${installed.packageName}",
            "signerSha256":"$signer","versionCode":143,"versionName":"1.0.38-beta.4",
            "notes":"更新","minSdk":21,"files":{"universal":"$page"},
            "nativeArtifacts":{"universal":{"fileName":"$file","sha256":"${"b".repeat(64)}"}}
        }"""
        fun cnb(input: String, client: AppUpdate.Installed = installed) =
            AppUpdate.parse(input, source, setOf("cnb.cool"), client)
        assertEquals(
            "https://api.cnb.cool/G-wLine/Jiaolian-Test-Downloads/-/releases/download/v1.0.38-beta.4-143-r2/$file",
            cnb(base)?.nativeDownload?.url?.toString()
        )
        assertNull(cnb(base.replace("G-wLine/Jiaolian-Test-Downloads", "other/downloads"))?.nativeDownload)
        assertNull(cnb(base.replace(file, "../$file"))?.nativeDownload)
        assertNull(cnb(base.replace(file, "Jiaolian-1.0.38-beta.4-142.apk"))?.nativeDownload)
        assertNull(cnb(base, installed.copy(versionCode = 143)))
        assertNull(cnb(base.replace("\"test\"", "\"release\""), installed.copy(channel = "release"))?.nativeDownload)
    }

    @Test fun respectsDownloadOriginAndAbi() {
        assertEquals("/64.apk", parse(json(files = """
            {"arm64-v8a":"https://downloads.example.org/64.apk","universal":"https://updates.example.org/u.apk"}
        """))?.download?.path)
        assertEquals("/u.apk", parse(json(files = """
            {"x86_64":"https://updates.example.org/x.apk","universal":"https://updates.example.org/u.apk"}
        """))?.download?.path)
        assertNull(parse(json(files = """{"arm64-v8a":"http://updates.example.org/a.apk"}""")))
        assertNull(parse(json(files = """{"arm64-v8a":"https://untrusted.example.org/a.apk"}""")))
        assertNull(parse(json(files = """{"arm64-v8a":"https://updates.example.org@evil.example.org/a.apk"}""")))
        assertNull(parse(json(files = """{"arm64-v8a":"https://updates.example.org:8443/a.apk"}""")))
    }
}
