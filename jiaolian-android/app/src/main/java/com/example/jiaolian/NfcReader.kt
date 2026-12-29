package com.example.jiaolian

import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.IsoDep
import android.nfc.tech.NfcF
import android.nfc.tech.NfcA
import android.os.Build

    /** 一次读卡的完整结果：交联、住建部、岭南通和八达通页面共用 */
    data class CardSession(
        var octopus: OctopusInfo? = null,
        var transit: CardReadResult? = null,
        var walletDetail: WalletInfo? = null,
        var ssse: SsseInfo? = null,
        var apduLogs: List<String> = emptyList(),
        val unionBins: Map<String,String> = emptyMap(),
        val lingnan: LingnanInfo? = null,
        val cityUnion: CityUnionInfo? = null,
        val local: List<LocalCard> = emptyList(), val shenzhen:Boolean=false, val pseAids:Set<String> = emptySet(),
        val resetInfo: String = ""
    ) {
        val hasOctopus get() = octopus != null
        val hasTransit get() = transit != null
    }

    /** 交通部钱包完整信息（同小程序 nfc.js parseWalletInfo） */
    data class WalletInfo(
        val cardNo: String = "", val issueDate: String = "", val expiryDate: String = "",
        val algorithm: String = "", var df69: String = "", var cardType: String = "",
        val cardStatus: String = "", var interchangeType: String = "", val raw: String = "", var df69v: String = "", var balance:String = "—",
        var trips:TripHistory?=null, var managementError:Boolean=false, val problems:MutableSet<String> = linkedSetOf(),
        val issueDateConflict:String="", val expiryDateConflict:String="",
        var provinceCode:String="", var cityCode:String=""
    ) {
        // 表中机构代码对应发卡机构标识的前四个 BCD 字节，保留前导零。
        val issuer get()=raw.take(8).takeIf { it.matches(Regex("[0-9]{8}")) }.orEmpty()
    }

/** 探针定义（对齐小程序 PROBE_AIDS） */
data class Probe(val cat: String, val name: String, val apdu: String, val role: String = "")

/** APDU 记录（对齐小程序调试窗：分类/名称/状态/发送/返回） */
data class ApduLog(
    val cat: String = "", val name: String = "", val status: String = "",
    val send: String = "", val recv: String = "", val ok: Boolean = false, val isInfo: Boolean = false
) {
    fun format(): String = if (isInfo) "$cat  $name" else "$cat  $name  $status\n  $send\n  $recv"
}

/** NFC 读卡结果 */
data class CardReadResult(
    val cardNo: String = "",
    val uid: String = "",
    val techs: List<String> = emptyList(),
    val apps: List<String> = emptyList(),
    val octopus: OctopusInfo? = null,
    val logs: List<String> = emptyList(),
    // 交通卡详细字段（同小程序 nfc.js 的 result）
    val issueDate: String = "", val expiryDate: String = "",
    val algorithm: String = "", val df69: String = "",
    val cardType: String = "", val cardStatus: String = "", val interchangeType: String = "",
    val eCash: Boolean = false,
    val walletDetail: WalletInfo? = null,
    val apduLogs: List<ApduLog> = emptyList()
)

data class OctopusInfo(
    val idm: String,
    val systemCodes: List<String> = emptyList(),
    val systemCode: String,
    val icCode: String,
    val cardKind: String,
    val balanceWithOverdraft: Double,
    val spendable: Double,
    val overdraft: Int
)

data class TransitRead(val cardNo: String, val logs: List<String>, val wallet: WalletInfo?,
                       val ssse: SsseInfo, val unionBins: Map<String,String>, val lingnan: LingnanInfo?,
                       val cityUnion: CityUnionInfo? = null,
                       val local:List<LocalCard> = emptyList(), val shenzhen:Boolean=false, val pseAids:Set<String> = emptySet(),
                       val resetInfo:String = "")

/** 社保SSSE信息（对齐小程序 readSsseInfo） */
data class SsseInfo(
    val present: Boolean = false, val cityCode: String = "",
    val issueAreaCode: String = "", val initAreaCode: String = ""
)

/** NFC 读卡器：交通卡 APDU + 八达通 FeliCa */
class NfcReader {

    companion object {
        const val INIT_PURCHASE = "805001020B01000000000000000000000F"
        const val TUNION_AID = "A000000632010105"  // 交通部电子钱包
        const val PPSE_AID = "325041592E5359532E4444463031"
        const val SSSE_AID = "7378312E73682EC9E7BBE1B1A3D5CF00"
        const val OCTOPUS_SC = 0x0880 // 内部小端表示：and 0xFF=0x80 先发，shr 8=0x08 后发 → 线上字节 80 08

        // SSSE 之后依次探测其他应用、PPSE、交通部和银联。
        val PROBE_APDUS: List<Probe> = run {
            val list = mutableListOf<Probe>()
            fun aid(cat: String, name: String, aid: String, noLe: Boolean = false, role: String = "") {
                val len = (aid.length / 2).toString(16).uppercase().padStart(2, '0')
                list.add(Probe(cat, name, "00A40400" + len + aid + (if (noLe) "" else "00"), role))
            }
            // 苏州通
            for (i in 1..5) aid("苏州通", "SUXIN.DDF0$i", "535558494E2E444446303$i")
            aid("深圳通", "PAY.SZT", "5041592E535A54")
            aid("深圳通", "AP1.SZT", "4150312E535A54")
            aid("深圳通", "SZT.WALLET.ENV", "535A542E57414C4C45542E454E56")
            aid("武汉通", "AP1.WHCTC", "4150312E5748435443")
            aid("武汉通", "AP1.WHCTCPBOC", "4150312E574843544350424F43")
            aid("澳门通", "澳門通錢包", "B0C4E954CDA8E558B0FC")
            // 羊城通
            aid("羊城通", "PAY.APPY", "5041592E41505059")
            aid("羊城通", "PAY.TICL", "5041592E5449434C")
            // 住建部AID(无Le)
            aid("住建部", "城市一卡通1-无Le", CityUnionInfo.AID, noLe = true, role = "cityUnion")
            for (i in 2..5) aid("住建部", "城市一卡通$i-无Le", "A0000000038698070$i", noLe = true)
            // 按两字节 FID 选择文件，归属由响应中的应用标识确定。
            for (i in 1..5) list.add(Probe("住建部", "FID100$i", "00A4000002100${i}"))
            // 澳门通
            aid("澳门通", "AMTJAVACARD", "414D544A41564143415244")
            aid("澳门通", "澳门通钱包", "B0C4C3C5CDA8C7AEB0FC")
            aid("澳门通", "澳门通积分", "B0C4C3C5CDA8BBFDB7D6")
            // 龙城通
            for (i in 1..5) aid("龙城通", "MOT.INTERCITY0$i", "4D4F542E494E54455243495459303$i")
            // 数字人民币
            aid("数字人民币", "e-CNY", "A00000087249000000")
            // PPSE
            aid("PPSE", "PPSE", "325041592E5359532E4444463031", role = "entry")
            // 仅探测目录列出的扩展住建部应用，不把子应用当成另一张标准钱包。
            for(suffix in (6..10)+(16..25)){
                val code=suffix.toString(16).uppercase().padStart(2,'0')
                aid("住建部","扩展应用"+code,"A000000003869807"+code,true,"cuExtra")
            }
            for(id in listOf("A00000000344463131","5041592E59502E05"))
                aid("住建部","扩展应用"+id.takeLast(4),id,true,"cuExtra")
            // 交通部钱包+电子现金
            aid("TUnion", "交通部电子钱包", "A000000632010105", role = "wallet")
            aid("TUnion", "交通部电子现金", "A000000632010106")
            // 银联三条(最后)
            aid("金融", "银联准贷记", "A000000333010103", role = "union")
            aid("金融", "银联贷记", "A000000333010102", role = "union")
            aid("金融", "银联借记", "A000000333010101", role = "union")
            list
        }

        private const val BASE_FLAGS = NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK
        const val TRANSIT_FLAGS = NfcAdapter.FLAG_READER_NFC_A or BASE_FLAGS
        const val OCTOPUS_FLAGS = NfcAdapter.FLAG_READER_NFC_F or BASE_FLAGS
        // Only passive foreground discoveries suppress the system's NFC feedback.
        const val IDLE_FLAGS = BASE_FLAGS or NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS or
            NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or
            NfcAdapter.FLAG_READER_NFC_F or NfcAdapter.FLAG_READER_NFC_V or NfcAdapter.FLAG_READER_NFC_BARCODE

        private fun checkActive(readAllowed:()->Boolean) {
            if(!readAllowed()) throw java.io.IOException("读卡会话已结束")
        }
        private fun exchange(iso:IsoDep,bytes:ByteArray,readAllowed:()->Boolean):ByteArray {
            checkActive(readAllowed)
            if(bytes.size<5 || bytes[0].toInt()!=0) return iso.transceive(bytes)
            var cmd=bytes
            var data=byteArrayOf()
            repeat(5){
                checkActive(readAllowed)
                val part=iso.transceive(cmd)
                if(part.size<2) return part
                val sw=part[part.size-2].toInt() and 255
                val le=part.last()
                if(sw==0x6C && part.size==2 && (cmd.size==5 || cmd[1]==0xA4.toByte())){
                    cmd=if(cmd.size==5+(cmd[4].toInt() and 255) && cmd.size>5) cmd+le else cmd.copyOf().also{it[it.lastIndex]=le}
                }else if(sw==0x61){
                    data+=part.copyOf(part.size-2)
                    cmd=byteArrayOf(0,0xC0.toByte(),0,0,le)
                }else return data+part
            }
            throw java.io.IOException("响应续读超过上限")
        }
        fun needsOctopus(session: CardSession) =
            session.lingnan != null || session.shenzhen || regions.octopus.any { session.transit?.cardNo?.startsWith(it)==true }

        fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02X".format(it) }
        fun hexBytes(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    /** 仅读八达通(FeliCa) —— 仅使用第二阶段重新发现的 NFC-F 标签 */
    fun readOctopusOnly(tag: Tag, readAllowed:()->Boolean={true}): Pair<OctopusInfo?, List<String>> {
        checkActive(readAllowed)
        val logs = SafeReadLog()
        logs.add("techs: ${tag.techList.map { it.substringAfterLast('.') }.joinToString(",")}")
        val nfcF = NfcF.get(tag)
        val oct = if (nfcF != null) readOctopus(nfcF, logs, readAllowed) else { logs.add("此阶段无 NfcF 接口"); null }
        return Pair(oct, logs)
    }

    // 每个已选中的银联应用只补读自己的记录；原始返回只供本机调试。
    private fun readUnionBin(iso: IsoDep, name: String, fci: String, logs: MutableList<String>,readAllowed:()->Boolean,developerLog:Boolean): String {
        val prefix = CardSignals.binOf(fci)
        if (prefix.isNotEmpty()) return prefix
        for (record in 1..3) {
            val cmd = "00B20${record}0C00"
            val data = try { hex(exchange(iso,hexBytes(cmd),readAllowed)) } catch (_: Exception) { "" }
            val sw = if (data.length >= 4) data.takeLast(4) else "ERR"
            logs.add("APDU|金融记录|${name}记录$record|$sw|$cmd|${if(developerLog) data else "[已隐藏]$sw"}")
            val found = CardSignals.recordBin(data)
            if (found.isNotEmpty()) return found
        }
        return ""
    }

    // 每条命令紧跟对应 SELECT，不能在另一个应用中读同一文件。
    private fun readLingnan(iso: IsoDep, app: String, current: LingnanInfo, logs: MutableList<String>,readAllowed:()->Boolean): LingnanInfo {
        fun read(cmd: String): String {
            val response = runCatching { hex(exchange(iso,hexBytes(cmd),readAllowed)) }.getOrDefault("")
            val sw = if (response.length >= 4) response.takeLast(4) else "ERR"
            logs.add("APDU|岭南通|$app|$sw|$cmd|$response")
            return response
        }
        val basic = app == "PAY.APPY"
        var r = read(if (basic) "00B0950046" else "805C000204")
        if (basic && r.length == 4 && r.startsWith("6C")) r = read("00B09500" + r.takeLast(2))
        if (!r.endsWith("9000")) return current
        val data = r.dropLast(4)
        return if (basic) current.withInfo(data) else current.withBalance(data)
    }

    fun readTransitOnly(tag: Tag, developerLog:Boolean=false, progress: (Int) -> Unit = {}, readAllowed:()->Boolean={true}): TransitRead {
        checkActive(readAllowed)
        val unionBins = mutableMapOf<String,String>()
        val logs = SafeReadLog()
        var walletDetail: WalletInfo? = null
        var lingnan: LingnanInfo? = null
        var local: LocalWallets? = null
        var pseAids:Set<String> = emptySet()
        val system = listOf("android", "Android ${Build.VERSION.RELEASE}", Build.MODEL, "API ${Build.VERSION.SDK_INT}")
            .filter { it.isNotBlank() }.joinToString(" / ")
        val techs = tag.techList.joinToString(",") { it.substringAfterLast('.') }.ifEmpty { "无" }
        logs.add("系统  $system | techs: $techs")
        val isoDep = IsoDep.get(tag)
        // Activation metadata already delivered with this Tag; no extra RF command.
        val resetInfo = runCatching {
            (isoDep?.historicalBytes?.takeIf { it.isNotEmpty() } ?: isoDep?.hiLayerResponse)?.let { hex(it) }.orEmpty()
        }.getOrDefault("")
        logs.add("复位信息：${resetInfo.ifBlank { "未知" }}")
        var cardNo = ""
        // 先读社保SSSE（自己connect，在读交通卡探针之前）
        val ssse = if (isoDep != null) readSsse(tag, logs, readAllowed) else SsseInfo(false)
        progress(12)
        if (isoDep != null) {
            try {
                checkActive(readAllowed)
                isoDep.connect(); isoDep.timeout = 3000
                logs.add("IsoDep.connect() 成功")
                fun extra(cmd:String,step:String):String {
                    val r=runCatching { hex(exchange(isoDep,hexBytes(cmd),readAllowed)) }.getOrDefault("")
                    val status=if(r.length>=4) r.takeLast(4) else "ERR"
                    val visible=if(!developerLog && (step.startsWith("交通记录") || cmd==INIT_PURCHASE || cmd.startsWith("00B085"))) "[已隐藏]$status" else r
                    logs.add("APDU|地方钱包|$step|$status|$cmd|$visible")
                    return r
                }
                fun checkHolder(label:String) {
                    // Plain read only, in the selected application. Never authenticate or store a response.
                    var response:ByteArray?=null
                    var cmd="00B0960037"
                    try {
                        checkActive(readAllowed)
                        val first=isoDep.transceive(hexBytes(cmd))
                        response=first
                        if(first.size==2 && (first[0].toInt() and 255)==0x6c) {
                            val expected=first[1]
                            first.fill(0)
                            checkActive(readAllowed)
                            cmd="00B09600%02X".format(expected.toInt() and 255)
                            response=isoDep.transceive(hexBytes(cmd))
                        }
                        logs.add(FeedbackReadLog.MARKER+HolderFieldCheck.standardLog(label,response)+"｜发送 $cmd")
                    } catch (_:Exception) {
                        logs.add(FeedbackReadLog.MARKER+HolderFieldCheck.standardLog(label,null)+"｜发送 $cmd")
                    } finally { response?.fill(0) }
                }
                var checkedStandardCu=false
                val sak=NfcA.get(tag)?.sak?.let { "%02X".format(it.toInt() and 0xff) }.orEmpty()
                val reader=LocalWallets(::extra,sak)
                local=reader
                runCatching { reader.start() }
                var listedCity=emptySet<String>()
                for ((index, probe) in PROBE_APDUS.withIndex()) {
                    val (cat, name, apduHex, role) = probe
                    if(role=="cuExtra" && apduHex.drop(10) !in listedCity) continue
                    if(role=="union" && name=="银联准贷记") runCatching { reader.fallback(cardNo,lingnan!=null) }
                    try {
                        val resp = exchange(isoDep,hexBytes(apduHex),readAllowed)
                        val response = hex(resp)
                        val status=response.takeLast(4)
                        val truncated=role=="union" && (!status.matches(Regex("[69][0-9A-F]{3}")) ||
                            (status=="9000" && response.startsWith("6F") && CardSignals.directFields(response.dropLast(4)).any { it.first=="ERR" }))
                        val sw=if(response.length<4 || truncated) "ERR" else status
                        if(role=="entry" && sw=="9000")listedCity=CardSignals.listedApplications(response)
                        val display = if (role == "union" && !developerLog) "[已隐藏]$sw" else response
                        logs.add("APDU|$cat|$name|$sw|$apduHex|$display")
                        if (sw=="9000" && (cat in listOf("武汉通","深圳通","苏州通","龙城通","澳门通","住建部"))) {
                            val aid=if(apduHex.startsWith("00A404")) apduHex.part(5,5+apduHex.part(4,5).toInt(16)) else ""
                            if(cat=="住建部" && !checkedStandardCu &&
                                (aid==CityUnionInfo.AID || CardSignals.fidAid(response)==CityUnionInfo.AID)) {
                                checkHolder("住建部持卡人基本信息")
                                checkedStandardCu=true
                            }
                            reader.application(response,aid,name)
                        }
                        if (cat == "羊城通" && sw == "9000") {
                            lingnan = readLingnan(isoDep, name, lingnan ?: LingnanInfo(), logs,readAllowed)
                            if(name=="PAY.TICL")lingnan=lingnan?.copy(trips=runCatching { LocalTrips.read("ln",::extra) }.getOrNull())
                        }
                        if(name=="交通部电子现金" && sw=="9000") {
                            walletDetail?.let { card->card.trips?.let { records->
                                card.trips=runCatching { TransitCash.read(records,response,::extra) }.getOrDefault(records)
                            } }
                        }
                        if (role == "union" && sw == "9000") {
                            unionBins[name] = readUnionBin(isoDep, name, response, logs,readAllowed,developerLog)
                        }
                        if (sw == "9000" && role == "wallet") {
                            checkHolder("交通部持卡人基本信息")
                            val selectedInfo=CardSignals.firstBasic(response)
                            val reply15=extra("00B095001E","交通部公共应用信息SFI15")
                            val file=TransitChecks.public15(reply15)
                            var wd=parseWalletInfo(resp,file)
                            cardNo=wd.cardNo
                            wd.problems.addAll(TransitChecks.basic(selectedInfo,reply15))
                            if(selectedInfo.length>=56 && file.isNotEmpty()) wd=wd.copy(
                                issueDateConflict=walletDateConflict(selectedInfo,file,20,"启用日期"),
                                expiryDateConflict=walletDateConflict(selectedInfo,file,24,"有效日期"))
                            try {
                                val rr = exchange(isoDep,hexBytes("00B0970000"),readAllowed)
                                logs.add("APDU|TUnion|读管理信息SFI17|%s|00B0970000|%s".format("%02X%02X".format(rr[rr.size-2], rr[rr.size-1]), hex(rr)))
                                val sw17 = "%02X%02X".format(rr[rr.size-2], rr[rr.size-1])
                                if (sw17 != "9000") { wd.managementError=true; wd.cardType = sw17; wd.interchangeType = sw17 } // 读失败显示实际状态字
                                else {
                                    val d = hex(rr).uppercase().dropLast(4)
                                    if (d.length >= 22) {
                                        wd.provinceCode=d.substring(8,12); wd.cityCode=d.substring(12,16)
                                        wd.interchangeType=d.substring(16,20); wd.cardType=d.substring(20,22)
                                } else {
                                    wd.managementError=true
                                    wd.cardType="长度异常"; wd.interchangeType="长度异常"
                                    wd.problems.add("17长度异常")
                                    }
                                }
                            } catch (e: Exception) { wd.managementError=true; wd.cardType = "ERR"; wd.interchangeType = "ERR"; logs.add("APDU|TUnion|读管理信息SFI17|ERR|00B0970000|${e.message}") }
                            val balance=extra("805C000204","交联可用余额")
                            val full=extra("805C050210","交联余额及透支信息")
                            wd.balance=amount(balance,full,"",true)
                        if(TransitChecks.balance(balance,full)) wd.problems.add("余额异常")
                            try {
                                val initCmd = INIT_PURCHASE
                                val rr = exchange(isoDep,hexBytes(initCmd),readAllowed)
                                val swInit = "%02X%02X".format(rr[rr.size-2], rr[rr.size-1])
                                wd.balance=amount(balance,full,hex(rr),true)
                                logs.add("APDU|TUnion|初始化消费取算法标识|$swInit|$initCmd|${if(developerLog) hex(rr) else "[已隐藏]$swInit"}")
                                if (swInit != "9000") wd.df69 = swInit
                                else {
                                    val d = hex(rr).uppercase().dropLast(4)
                                    if(d.length!=30) wd.problems.add("8050长度异常")
                                wd.df69=if(d.length>=22) d.substring(20,22) else "长度异常"
                                }
                            } catch (e: Exception) { wd.df69 = "ERR"; logs.add("APDU|TUnion|初始化消费取算法标识|ERR|8050|${e.message}") }
                            wd.trips=runCatching { TripRecords.read(::extra,wd.cityCode.takeUnless { wd.managementError }.orEmpty(),
                                TripFareBadges.Card(wd.issuer.takeLast(4),wd.cardType.takeUnless { wd.managementError }.orEmpty()),
                                walletBalance=wd.balance.takeUnless { "余额异常" in wd.problems }.orEmpty(),issuer=wd.issuer
                            ) { wd.problems.add("交易记录异常") } }.getOrElse { TripHistory(notes=listOf("交易记录未读到")) }
                            walletDetail = wd
                        }
                    } catch (e: Exception) {
                        if(role=="union" || role=="entry" || name=="交通部电子现金") {
                            val denied=role=="union" && (e is SecurityException ||
                                Regex("securityexception|access denied|permission denied|not allowed|forbidden|权限|禁止访问|拒绝访问|无权访问",RegexOption.IGNORE_CASE).containsMatchIn(e.message.orEmpty()))
                            val status=if(denied) "受限" else "ERR"
                            logs.add("APDU|$cat|$name|$status|$apduHex|${if(developerLog) e.message ?: "读取失败" else "[已隐藏]$status"}")
                        } else logs.add("APDU|$cat|$name|ERR|$apduHex|${e.message ?: "读取失败"}")
                    }
                    progress(12 + (index + 1) * 78 / PROBE_APDUS.size)
                }
                pseAids=readPseLast(isoDep,logs,readAllowed,developerLog)
            } catch (e: Exception) { logs.add("IsoDep失败: ${e.message}") }
            finally { runCatching { isoDep.close() } }
        } else logs.add("此阶段无 IsoDep 接口")
        return TransitRead(cardNo, logs, walletDetail, ssse, unionBins, lingnan, local?.city,
            local?.cards?.values?.toList().orEmpty(), local?.shenzhen==true,pseAids,resetInfo)
    }

    private fun readPseLast(iso:IsoDep, logs:MutableList<String>,readAllowed:()->Boolean,developerLog:Boolean):Set<String> {
        fun exchangePse(cmd:String):String? = try {
            hex(exchange(iso,hexBytes(cmd),readAllowed)).takeIf { it.length>=4 }
        } catch (_:java.io.IOException) { null } catch (_:IllegalStateException) { null }
        for(attempt in 0..1) {
            if(attempt==1) {
                runCatching { iso.close() }
                if(runCatching { checkActive(readAllowed); iso.connect(); iso.timeout=3000 }.isFailure) return emptySet()
            }
            val selected=exchangePse(PseDirectory.SELECT)
            val sw=selected?.takeLast(4)?:"ERR"
            logs.add("APDU|PSE|选择PSE|$sw|${PseDirectory.SELECT}|${selected.orEmpty()}")
            if(selected==null) continue
            if(sw!="9000") return emptySet() // 状态字不是断连；不重试 6A82。
            val sfi=PseDirectory.sfi(selected)
            if(sfi==0) return emptySet()
            val aids=linkedSetOf<String>()
            var interrupted=false
            for(record in 1..16) {
                val cmd=PseDirectory.recordCommand(record,sfi)
                val r=exchangePse(cmd)
                val status=r?.takeLast(4)?:"ERR"
                val entries=r?.let { PseDirectory.recordAids(it) }.orEmpty()
                logs.add("APDU|PSE|目录记录 $record|$status|$cmd|${if(developerLog) r.orEmpty() else entries.joinToString("、")}")
                if(r==null) { interrupted=true; break }
                if(status!="9000") break
                aids.addAll(entries)
            }
            if(!interrupted || attempt==1) return aids
        }
        return emptySet()
    }

    fun readSsse(tag: Tag, logs: MutableList<String>,readAllowed:()->Boolean={true}): SsseInfo {
        val iso = IsoDep.get(tag) ?: return SsseInfo(false)
        var selected = false
        var city = ""; var issue = ""; var init = ""
        var cmd = "00A404000F7378312E73682EC9E7BBE1B1A3D5CF00"
        var step = "选SSSE应用"
        try {
            checkActive(readAllowed)
            iso.connect(); iso.timeout = 3000
            // SELECT SSSE
            val selCmd = cmd
            val sel = exchange(iso,hexBytes(selCmd),readAllowed)
            val selSw = "%02X%02X".format(sel[sel.size-2], sel[sel.size-1])
            logs.add("APDU|社保|选SSSE应用|$selSw|$selCmd|[仅状态]")
            sel.fill(0)
            if (selSw != "9000") return SsseInfo(false)
            selected = true
            for (rec in 1..10) {
                step = "读社保记录$rec"
                cmd = "00B2%02X2C00".format(rec)
                val rr = exchange(iso,hexBytes(cmd),readAllowed)
                try {
                    val sw=if(rr.size<2) "ERR" else "%02X%02X".format(rr[rr.size-2],rr[rr.size-1])
                    val safeMeta=mutableListOf<String>()
                    val masked="身份及未核实字段：[占位，未记录原值]"
                    if(sw!="9000") {
                        val result=if(rr.size==2 && sw in setOf("6A82","6A83"))"未找到记录" else masked
                        logs.add(FeedbackReadLog.MARKER+"社保基本记录$rec｜$cmd｜状态 $sw｜$result")
                        break
                    }
                    // Read only operational region tags. Never encode the entire payload as a string.
                    fun u(index:Int)=rr[index].toInt() and 255
                    fun region(start:Int)= (start until start+3).joinToString("") { "%02X".format(u(it)) }
                    val end=rr.size-2
                    var i=0
                    while(i+2<=end) {
                        val tag=u(i++)
                        var len=u(i++)
                        if(len==0x81) { if(i>=end)break; len=u(i++) }
                        else if(len==0x82) { if(i+2>end)break; len=(u(i) shl 8) or u(i+1); i+=2 }
                        if(i+len>end)break
                        if(tag==0x01 && len>=3) {
                            val code=region(i)
                            if(city.isEmpty()) city=code
                            safeMeta.add("城市代码 $code")
                        } else if(tag==0x04 && len==12) {
                            val issuing=region(i+5)
                            val initial=region(i+8)
                            if(issue.isEmpty())issue=issuing
                            if(init.isEmpty())init=initial
                            safeMeta.add("发卡地区 $issuing / 初始化地区 $initial")
                        }
                        i+=len
                    }
                    logs.add(FeedbackReadLog.MARKER+(listOf("社保基本记录$rec",cmd,"状态 $sw")+safeMeta+masked).joinToString("｜"))
                } finally { rr.fill(0) }
            }
        } catch (_: Exception) {
            if(selected) logs.add(FeedbackReadLog.MARKER+"$step｜$cmd｜状态 ERR｜身份字段：[占位，无法核实；无原值记录]")
            else logs.add("APDU|社保|$step|ERR|$cmd|读取失败")
        } finally {
            runCatching { iso.close() }
        }
        // 选中即为人社。后续读记录失败不应撤销已确认的应用和地区。
        return SsseInfo(selected, city, issue, init)
    }

    fun parseWalletInfo(resp: ByteArray, public15:String=""): WalletInfo {
        val s = hex(resp).uppercase()
        fun fmt(bcd: String) = if (bcd.length == 8 && bcd.all { it.isDigit() })
            "${bcd.substring(0,4)}-${bcd.substring(4,6)}-${bcd.substring(6,8)}" else ""
        // Prefer the validated public file; preserve unrelated SELECT tags.
        val meta=public15.ifEmpty { CardSignals.firstBasic(s) }
        val cardNo=meta.part(10,20).trimStart('0').takeIf { meta.length>=56 }.orEmpty()
        val issue=fmt(meta.part(20,24))
        val expiry=fmt(meta.part(24,28))
        // DF0001XX 算法
        val alg = Regex("DF0001([0-9A-F]{2})").find(s)?.groupValues?.get(1) ?: ""
        // DF11 卡种/状态/互通
        var cType = ""; var cStatus = ""; var interchange = ""
        if (meta.length >= 20) cStatus = meta.substring(18, 20)
        val d11 = s.indexOf("DF11")
        if (d11 >= 0 && d11 + 6 <= s.length) {
            val d11len = s.substring(d11 + 4, d11 + 6).toInt(16)
            val d11data = s.substring(d11 + 6, minOf(d11 + 6 + d11len * 2, s.length))
            if (d11data.length >= 64) {
                cType = d11data.substring(38, 40)
                if (cStatus.isBlank()) cStatus = d11data.substring(40, 42)
                interchange = d11data.substring(58, 62)
            }
        }
        // DF69 算法指示
        val i69 = s.indexOf("DF69")
        val df69 = if (i69 >= 0 && i69 + 8 <= s.length) s.substring(i69 + 6, i69 + 8) else ""
        return WalletInfo(cardNo, issue, expiry, alg, df69, cType, cStatus, interchange, meta)
    }

    /** 八达通 FeliCa 读取（已真机验证） */
    fun readOctopus(nfcF: NfcF, logs: MutableList<String>,readAllowed:()->Boolean={true}): OctopusInfo? {
        try {
            checkActive(readAllowed)
            nfcF.connect()
            logs.add("NfcF.connect() 成功")
            val p = FelicaProto(nfcF,readAllowed) { logs.add(it) }
            var poll: NfcReader.FelicaProto.Poll? = null
            for (attempt in 1..3) {
                try { poll = p.polling(OCTOPUS_SC); break }
                catch (e: Exception) {
                    logs.add("八达通 POLLING 第${attempt}次失败: ${e.message}")
                    try { nfcF.close(); checkActive(readAllowed); nfcF.connect(); logs.add("重连重试") } catch (_: Exception) {}
                }
            }
            if (poll == null) throw Exception("POLLING 3次失败")
            logs.add("八达通 POLLING: IDm=${poll!!.idm} SC=${"%04X".format(poll!!.systemCode)}")
            val pmm = p.readManufacturer()
            val icCode = if (pmm.length >= 4) pmm.substring(0, 4).lowercase() else ""
            // 卡种/透支额度（用户2026-12-10确认：除租用版50外其余均35）
            val (kind, overdraft) = when (icCode) {
                "0120" -> "租用版" to 50
                "0224" -> "销售版" to 35
                "0301" -> "互通行" to 35
                "0332" -> "销售版" to 35
                "043b" -> "全国通" to 35
                else -> "未知卡种" to 35
            }
            val sysCodes = try { p.requestSystemCodes(poll.idm) } catch (e: Exception) { logs.add("读系统码失败: ${e.message}"); emptyList() }
            val bal = p.readOctopusBalance(poll.idm)
            nfcF.close()
            val spendable = if (overdraft > 0) (bal.rawValue - overdraft * 10) / 10.0 else bal.balanceWithOverdraft
            logs.add("八达通余额: 含透支 HK$${"%.1f".format(bal.balanceWithOverdraft)} 可消费 HK$${"%.1f".format(spendable)}")
            logs.add("系统码: ${sysCodes.joinToString(",")}")
            return OctopusInfo(poll.idm, sysCodes, "%04X".format(poll.systemCode), icCode, kind, bal.balanceWithOverdraft, spendable, overdraft)
        } catch (e: Exception) {
            logs.add("八达通读取失败: ${e.message}")
            try { nfcF.close() } catch (_: Exception) {}
            return null
        }
    }

    /** FeliCa 协议（同已验证 APK） */
    class FelicaProto(private val tag: NfcF, private val readAllowed:()->Boolean={true}, val log: (String) -> Unit) {
        private val CMD_POLL = 0x00.toByte()
        private val CMD_READ = 0x06.toByte()
        private val CMD_SYSCODE = 0x0C.toByte() // Request System Code

        private fun send(cmd: Byte, idm: ByteArray?, vararg data: Byte): ByteArray {
            val idmPart = idm ?: ByteArray(0)
            val frame = ByteArray(2 + idmPart.size + data.size)
            frame[0] = frame.size.toByte(); frame[1] = cmd
            System.arraycopy(idmPart, 0, frame, 2, idmPart.size)
            var p = 2 + idmPart.size
            for (b in data) frame[p++] = b
            log("APDU|FeliCa|发送|→|→|${hex(frame)}")
            checkActive(readAllowed)
            val resp = tag.transceive(frame)
            log("APDU|FeliCa|返回|←|←|${hex(resp)}")
            if (resp.size < 2 || resp[1] != (cmd + 1).toByte()) throw Exception("响应命令码不符")
            return resp.copyOfRange(1, resp.size)
        }

        data class Poll(val idm: String, val systemCode: Int)

        fun polling(sc: Int): Poll {
            val resp = send(CMD_POLL, null, (sc and 0xFF).toByte(), (sc shr 8).toByte(), 0x01.toByte(), 0x00.toByte())
            if (resp.size < 19) throw Exception("POLLING响应过短")
            val idm = resp.copyOfRange(1, 9)
            val sys = (resp[17].toInt() and 0xFF) or ((resp[18].toInt() and 0xFF) shl 8)
            return Poll(hex(idm), sys)
        }

        /** Request System Code (0x0C)：读卡内所有系统码，判断八达通(8008)/深圳通(8005)/互通行(两者都有) */
        fun requestSystemCodes(idmHex: String): List<String> {
            val idm = hexBytes(idmHex)
            val resp = send(CMD_SYSCODE, idm)
            // 响应: 01 IDm(8) PMm(8)? + num + codes...; num 位置依卡片而定,从后往前取2字节组
            if (resp.size < 10) return emptyList()
            val codes = mutableListOf<String>()
            // 开源项目: resp[10]=数量, resp[11..]每2字节一个码（resp已去掉命令码,即原始response的第10位）
            val num = resp[9].toInt() and 0xFF
            for (i in 0 until num) {
                val off = 10 + i * 2
                if (off + 1 < resp.size) {
                    val sc1 = resp[off].toInt() and 0xFF
                    val sc2 = resp[off + 1].toInt() and 0xFF
                    codes.add("%02X%02X".format(sc1, sc2))
                }
            }
            log("系统码: ${codes.joinToString(",")}")
            return codes
        }

        fun readManufacturer(): String = hex(tag.manufacturer)

        data class Bal(val balanceWithOverdraft: Double, val rawValue: Int)

        fun readOctopusBalance(idmHex: String): Bal {
            val idm = hexBytes(idmHex)
            val resp = send(CMD_READ, idm, 0x01.toByte(), 0x17.toByte(), 0x01.toByte(), 0x01.toByte(), 0x80.toByte(), 0x00.toByte())
            if (resp.size < 16) throw Exception("Read响应过短")
            val raw = ((resp[12].toInt() and 0xFF) shl 24) or ((resp[13].toInt() and 0xFF) shl 16) or
                      ((resp[14].toInt() and 0xFF) shl 8) or (resp[15].toInt() and 0xFF)
            return Bal(raw / 10.0, raw)
        }
    }
}
