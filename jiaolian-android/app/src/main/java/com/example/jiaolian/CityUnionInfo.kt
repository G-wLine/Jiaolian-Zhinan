package com.example.jiaolian

import com.google.gson.Gson


internal class TransitRegions {
    val prefixes = emptyMap<String,List<String>>()
    val cities = emptyMap<String,List<String>>()
    val interop = emptyMap<String,List<String>>()
    val local = emptyMap<String,List<String>>()
    val octopus = emptyList<String>()
    val wuhan = emptyMap<String,String>()
}
internal val regions by lazy {
    Gson().fromJson(DataStore.assetText("transit-regions.json"), TransitRegions::class.java)
}
internal fun String.part(i:Int,j:Int) = if (length>=j*2) substring(i*2,j*2) else ""
internal fun String.valid() = isNotEmpty() && !all { it=='0' } && !all { it=='F' }
internal fun String.body(bytes:Int=0) = if(endsWith("9000") && (bytes==0 || length==bytes*2+4)) dropLast(4) else ""
internal fun money(v:Long,unit:String="¥"):String {
    val n=kotlin.math.abs(v)
    return (if(v<0) "-" else "")+unit+(n/100)+"."+(n%100).toString().padStart(2,'0')
}
internal fun amount(balance:String, combined:String, init:String, transit:Boolean=false):String {
    fun cents(s:String)=s.takeUnless { it.all { c-> c=='F' } }?.toLongOrNull(16)
    val full=combined.body(16)
    fun field(i:Int)=cents(full.part(i,i+4))
    val limit=field(12) ?: cents(init.body(15).part(6,9)) ?: 0L
    var net=cents(balance.body(4))?.let { if(transit) it-limit else it }
    val actual=field(0); val max=field(4); val used=field(8)
    // 综合查询已给出实存与已透支，不能再扣一次额度。
    if(transit && actual!=null && max!=null && used!=null && field(12)!=null &&
        used<=limit && actual<=max && (max>0 || net==null)) net=actual-used
    return money(net ?: return "—")+(if(limit>0) "(透支额度"+money(limit)+")" else "")
}

private fun cuInterchangeText(code:String):String {
    if(code=="0000") return "0000(非互通)"
    if(!code.valid()) return code
    val entry=regions.interop[code] ?: return code
    val status=when(entry.getOrNull(1)) {
        "互通状态正常" -> "互通"
        "非互通机构" -> "非互通"
        "已退出互通" -> "已退出互通"
        else -> return code
    }
    val place=regions.cities[code]?.firstOrNull()?.takeIf { it.isNotBlank() } ?: entry.firstOrNull().orEmpty()
    return if(place.isBlank()) code else "$code($place$status)"
}

private const val JINHUA_CARD_FACE_REASON = "金华市民卡·八婺通住建部不印卡号"

internal class Issuance(mf:String) {
    val dalian=mf.length>=60 && mf.startsWith("869800008600001160")
    val shanghai=mf.length>=48 && mf.startsWith("869875902000")
    private val special=shanghai || (mf.length>=48 && mf.startsWith("86982153"))
    val code=when { dalian -> "1160"; shanghai -> "2000"; else -> mf.part(2,4) }
    val serial=when { dalian -> mf.part(6,14); special -> mf.part(12,20); else -> mf.part(8,16) }
    val kind=if(dalian || special) "" else mf.part(16,18)
}

// Public CU data (CJ/T 331-2016 table 5; cross-checked with TrafArch).
private fun cuPublicDate(value:String):String {
    if (!Regex("[0-9]{8}").matches(value)) return ""
    val year=value.substring(0,4).toInt()
    val month=value.substring(4,6).toInt()
    val day=value.substring(6,8).toInt()
    val leap=year%4==0 && (year%100!=0 || year%400==0)
    val days=intArrayOf(31,if(leap) 29 else 28,31,30,31,30,31,31,30,31,30,31)
    return if(year>0 && month in 1..12 && day in 1..days[month-1])
        value.substring(0,4)+"-"+value.substring(4,6)+"-"+value.substring(6,8) else ""
}

internal data class WalletDates(val issue:String="", val expiry:String="")
internal fun walletDates(data:String,startOffset:Int,endOffset:Int):WalletDates {
    val issueRaw=data.part(startOffset,startOffset+4)
    val expiryRaw=data.part(endOffset,endOffset+4)
    val issue=cuPublicDate(issueRaw)
    val expiry=cuPublicDate(expiryRaw)
    fun shown(raw:String,date:String)=date.ifEmpty {
        when(raw) { "" -> "未读到"; "00000000","FFFFFFFF" -> raw; else -> "未核实" }
    }
    return if(issue.isNotEmpty() && expiry.isNotEmpty() && issue>expiry) WalletDates("未核实","未核实")
        else WalletDates(shown(issueRaw,issue),shown(expiryRaw,expiry))
}

internal fun walletDateConflict(first:String,second:String,offset:Int,label:String):String {
    val left=cuPublicDate(first.part(offset,offset+4))
    val right=cuPublicDate(second.part(offset,offset+4))
    return if(left.isNotEmpty() && right.isNotEmpty() && left!=right)
        label+"不一致：9F0C 为 "+left+"；SFI 0x15 为 "+right+"。" else ""
}
private fun detailReadStatus(response:String):String {
    val sw=response.takeLast(4)
    val meanings=mapOf("6A82" to "文件未找到","6A83" to "记录未找到","6982" to "安全状态不满足","6985" to "使用条件不满足")
    if(Regex("[0-9A-F]{4}").matches(sw) && sw!="9000") {
        val note=meanings[sw]?.let { " "+it }.orEmpty()
        return "未读到($sw$note)"
    }
    return if(sw=="9000" && response.length>4) "未核实" else "未读到"
}
data class CityUnionInfo(
    val number:String, val typeText:String, val balanceText:String,
    val name:String, val channelIin:String?, val remark:String,
    val channelsUnlisted:Boolean, val cityCode:String,
    val printed:Boolean=false, val numberIsRaw:Boolean=false,
    val faceNumber:String="", val cityTitle:String="", val hasMfDirectory:Boolean=false,
    val standardNumber:String="", val faceNumberReason:String="", val jinhuaUnprinted:Boolean=false,
    val issueDate:String="", val expiryDate:String="", val cardStatus:String="",
    val interchangeId:String="", val keyVersion:String="", val algorithmMark:String="",
    val issueDateConflict:String="", val expiryDateConflict:String="",
    val issuerDisplay:String="", val regionDisplay:String="",val trips:TripHistory?=null,
    private val dualSerialDisplay:String=""
) {
    internal data class NumberUi(val serial:String,val face:String,val reason:String)
    internal fun numberUi(dual:Boolean,printed:String=faceNumber):NumberUi =
        if(!dual) NumberUi(number,printed,faceNumberReason)
        else NumberUi(dualSerialDisplay.ifEmpty { standardNumber }.ifEmpty { if(CuFaceNumber.serial(number) || faceNumber.isNotEmpty()) "未核实" else "未读到" },"",
            if(jinhuaUnprinted) JINHUA_CARD_FACE_REASON else "有交通部应用的卡，卡面通常不印住建部卡号。")

    companion object {
        private val cuSerial = Regex("[0-9A-F]{16}")
        internal fun serialKind(serial:String):String =
            if(cuSerial.matches(serial) && serial.valid()) serial.take(4) else ""

        const val AID="A00000000386980701"
        internal fun validBasic(value:String)=value.valid() && Regex("[0-9A-F]{60}").matches(value)
        fun parse(mf:String,selected:String,file:String,balance:String,init:String,sak:String="",publicReply:String=""):CityUnionInfo? {
            val main=file.takeIf { validBasic(it) }.orEmpty().ifEmpty { selected }
            if(main.isEmpty() && balance.body(4).let { it.isEmpty() || it=="FFFFFFFF" }) return null
            val issue=Issuance(mf)
            val serial=main.part(12,20)
            val code=main.part(2,4)
            val fileCityWins=validBasic(file) && CuFaceNumber.city(code) && CuFaceNumber.city(selected.part(2,4)) && code!=selected.part(2,4)
            val linked=issue.serial.valid() && (!serial.valid() || issue.serial==serial)
                && (!code.valid() || code==issue.code) && (main.isEmpty() || issue.dalian || mf.part(0,2)==main.part(0,2))
            // INFO05 归属通过应用序列号及发卡方互相核对；不同城市值不替代该核对。
            val issueLinked=CuFaceNumber.serial(issue.serial) &&
                (!CuFaceNumber.serial(serial) || issue.serial==serial) &&
                (main.isEmpty() || issue.dalian || mf.part(0,2)==main.part(0,2))
            val issuer=if(main.part(0,2)=="A000" || issueLinked && mf.part(0,2)=="A000") "A000" else ""
            val issuedCity=if(issueLinked && CuFaceNumber.city(issue.code)) issue.code else ""
            val cityCode=when { fileCityWins -> code; issuedCity.isNotEmpty() -> issuedCity; issuer=="A000" -> "0560"; CuFaceNumber.city(code) -> code; else -> "" }
            val rawNo=when {CuFaceNumber.serial(serial)->serial;issueLinked->issue.serial;else->""}
            val region=regions.prefixes[rawNo.take(6)]?.takeIf { cityCode.isNotEmpty() && rawNo.startsWith(cityCode) }
                ?: regions.cities[cityCode]
            val city=region?.get(0) ?: "济南".takeIf { cityCode=="9000" }
            val inter=regions.interop[cityCode]?.firstOrNull()?.substringAfterLast('-')?.takeIf { main.part(10,12)==cityCode }
            val brand=region?.get(1)?.ifBlank { inter ?: city+"城市一卡通" } ?: "住建部城市一卡通"
            val tj=cityCode=="3000"
            val isJinhua=cityCode=="3210"
            val isSuzhou=cityCode=="2150"
            val inferredKind=serialKind(rawNo)
            val jinhuaKind=if(isJinhua) inferredKind else ""
            val jinhuaUnprinted=jinhuaKind=="0080"
            val displayBrand=when {
                isJinhua -> if(jinhuaUnprinted) "金华市民卡" else "金华公交集团城市一卡通"
                isSuzhou -> if(rawNo.getOrNull(4)=='1') "吴江市民卡" else "苏州·市民卡"
                else -> brand
            }
            val iin=if(isJinhua) "31048805".takeIf { jinhuaKind=="0080" } else region?.get(2)?.takeIf { it.isNotEmpty() }
            val sh=cityCode=="2000" && rawNo.valid()
            val face = CuFaceNumber.number(if(fileCityWins && issuedCity!=code) "" else issuedCity,rawNo,issuer,issueLinked && issue.shanghai,sak)
            // 金华卡即使没有印刷号，也有独立的 16 位显示规则：保留后 12 位。
            val yiwuKindSerial = cityCode == "3220" && CuFaceNumber.serial(rawNo) && rawNo.startsWith("0300")
            val display = if (yiwuKindSerial) "3220" + rawNo.drop(4) else if(CuFaceNumber.serial(rawNo) && cityCode.isNotEmpty() && (rawNo.startsWith(cityCode) || cityCode=="3100" && rawNo.startsWith("4880"))) rawNo else CuFaceNumber.serial16(cityCode,face).ifEmpty {
                if (isJinhua && face.isEmpty() && CuFaceNumber.serial(rawNo)) cityCode + rawNo.drop(4) else ""
            }
            // Shared 4880 prefixes do not replace the raw CU number or the card kind.
            val dualSerialDisplay=if((cityCode=="3100" || cityCode=="3220") &&
                CuFaceNumber.serial(rawNo) && rawNo.startsWith("4880")) cityCode+rawNo.drop(4) else ""
            val mismatchedPrefix=CuFaceNumber.city(cityCode) && CuFaceNumber.serial(rawNo) && !rawNo.startsWith(cityCode)
            val rawOnly=display.isEmpty() && face.isEmpty() && rawNo.isNotEmpty()
            val number=display.ifEmpty { if(rawOnly) rawNo else "—" }
            val faceReason=when {
                face.isNotEmpty() -> ""
                rawNo.isEmpty() -> "本次未读到有效的应用序列号。"
                jinhuaUnprinted -> JINHUA_CARD_FACE_REASON
                sh && !issue.shanghai -> "本次未核实上海发卡信息，无法计算卡面卡号。"
                issuedCity.isEmpty() && issuer!="A000" -> if (yiwuKindSerial) "已识别发卡地区为义乌，但未能核实发卡信息，无法计算卡面卡号。" else "本次未核实发卡城市，无法计算卡面卡号。"
                isJinhua && !rawNo.startsWith("3210") -> "暂不支持识别这类金华卡的卡面卡号。"
                else -> "本次读到的数据未命中该城市或卡种的卡面卡号规则。"
            }
            // 上海序列号中段只是原始参考码，无独立卡种含义。
            val kindCode=when { linked && issue.kind.length==4->issue.kind; sh->rawNo.part(4,6).takeIf { it.valid() }.orEmpty(); else->"" }
            val displayKindCode=if(isJinhua || mismatchedPrefix) inferredKind else kindCode.ifEmpty { inferredKind }
            // 苏州 02：已核对归属的 MF 卡类字节；兼容 0002 补零表示。
            val suzhouOrdinary=isSuzhou && linked && (mf.part(16,17)=="02" || issue.kind=="0002")
            val kind=when {
                cityCode=="3100" && inferredKind=="4880" -> "4880(交通部卡)"
                suzhouOrdinary -> "02(普通卡)"
                displayKindCode.isEmpty() -> "—"
                jinhuaUnprinted -> displayKindCode+"(八婺通)"
                displayKindCode=="0001" -> displayKindCode+"(普通卡)"
                else -> displayKindCode+"(未知卡种)"
            }
            val note=when {
                isJinhua -> if(iin!=null) "仅匹配金华市民卡充值渠道" else "无渠道"
                tj -> "天津住建部充值渠道与天津交联不同，暂未收录"
                city==null -> "未识别发卡城市，暂不匹配充值渠道"
                iin!=null -> "充值渠道参考"+city+"交联，以渠道实际支持为准"
                else -> city+"充值渠道暂未收录"
            }
            // Prefer the actual public file; never use MF or the TU wallet for these fields.
            val publicInfo=listOf(file,selected).firstOrNull { validBasic(it) }.orEmpty()
            val readIssuer=cuPublicIssuer(selected,file,if(issueLinked) mf else "")
            val shownRegion=issuingRegion(cityCode,city.orEmpty())
            val enabled=publicInfo.part(8,9)
            val publicMissing=if(publicInfo.isEmpty() && (file.isNotEmpty() || selected.isNotEmpty()))
                "未核实" else detailReadStatus(publicReply)
            val dates=if(publicInfo.isEmpty()) WalletDates(publicMissing,publicMissing) else walletDates(publicInfo,20,24)
            // Reuse the successful 15-byte 8050 response already used for overdraft.
            fun conflictDate(offset:Int,label:String):String {
                if(!validBasic(selected) || !validBasic(file)) return ""
                return walletDateConflict(selected,file,offset,label)
            }
            val issueConflict=conflictDate(20,"启用日期")
            val expiryConflict=conflictDate(24,"有效日期")
            val purchase=init.body(15)
            val algorithm=purchase.part(10,11)
            return CityUnionInfo(number,kind,amount(balance,"",init).let { if(it=="—") detailReadStatus(balance) else it },displayBrand,iin,note,tj || (isJinhua && iin==null),cityCode,
                numberIsRaw=rawOnly,faceNumber=face,
                cityTitle=cuCityTitle(cityCode,city.orEmpty()),hasMfDirectory=issueLinked,standardNumber=display,faceNumberReason=faceReason,jinhuaUnprinted=jinhuaUnprinted,
                issueDate=dates.issue,expiryDate=dates.expiry,
                issueDateConflict=issueConflict,expiryDateConflict=expiryConflict,
                cardStatus=when(enabled) { "" -> publicMissing; "FF" -> enabled; "01" -> "01(已启用)"; "00" -> "00(未启用)"
                    else -> enabled },
                interchangeId=cuInterchangeText(publicInfo.part(10,12)).ifEmpty { publicMissing },
                issuerDisplay=readIssuer,regionDisplay=shownRegion,
                keyVersion=purchase.part(9,10).ifEmpty { detailReadStatus(init) },
                algorithmMark=TransitName.algorithmMark(algorithm) ?: detailReadStatus(init),
                dualSerialDisplay=dualSerialDisplay)
        }
    }
}

internal fun cuCityTitle(code:String, name:String):String =
    if(CuFaceNumber.city(code) && name.isNotBlank()) "($code)$name" else ""

internal fun localCuCityTitle(name:String):String {
    val rows=regions.cities.entries.filter { it.value.firstOrNull()==name && CuFaceNumber.city(it.key) }
    return if(rows.size==1) cuCityTitle(rows.first().key,name) else ""
}

private val lingnanCities=mapOf("01" to "广州","25" to "珠海","30" to "汕尾","35" to "江门","40" to "肇庆",
    "42" to "中山","48" to "惠州","50" to "湛江","51" to "汕头","52" to "韶关","53" to "河源","54" to "阳江",
    "55" to "清远","56" to "茂名","57" to "梅州","59" to "揭阳","60" to "云浮","61" to "潮州")
internal fun lingnanCityTitle(place:String)=localCuCityTitle(lingnanCities[place].orEmpty())

// CU public application data starts with two bytes each for issuer and issuing city.
internal fun cuPublicIssuer(selected:String,file:String,matchedMf:String=""):String {
    val fromPublic=listOf(file,selected).filter { CityUnionInfo.validBasic(it) }.map { it.part(0,2) }
        .filter { Regex("[0-9A-F]{4}").matches(it) && it.valid() }
    val value=fromPublic.firstOrNull().orEmpty().ifEmpty { matchedMf.part(0,2) }
    return if(value.length==4 && value.valid()) "$value(未核实)" else ""
}
internal fun issuingRegion(code:String,name:String):String = when {
    !CuFaceNumber.city(code) -> ""
    name.isBlank() -> "$code(未核实)"
    else -> "$code(${TransitCodes.shortPlace(name)})"
}
internal fun regionFromCityTitle(title:String):String {
    val m=Regex("^\\(([0-9]{4})\\)(.+)$").matchEntire(title) ?: return ""
    return issuingRegion(m.groupValues[1],m.groupValues[2])
}
internal fun localPublicRegion(file:String,selected:String,expectedTitle:String):List<String> {
    val expected=Regex("^\\(([0-9]{4})\\)").find(expectedTitle)?.groupValues?.get(1) ?: return emptyList()
    val primary=listOf(file,selected).firstOrNull { CityUnionInfo.validBasic(it) } ?: return emptyList()
    val city=primary.part(2,4)
    if(city!=expected) return if(CuFaceNumber.city(city)) listOf("未核实","","未核实") else emptyList()
    if(!CuFaceNumber.serial(primary.part(12,20))) return emptyList()
    return listOf(cuPublicIssuer("",primary),"",regionFromCityTitle(expectedTitle))
}
