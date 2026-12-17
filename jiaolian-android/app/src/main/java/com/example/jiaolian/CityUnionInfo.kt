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

internal class Issuance(mf:String) {
    val dalian=mf.length>=60 && mf.startsWith("869800008600001160")
    val shanghai=mf.length>=48 && mf.startsWith("869875902000")
    private val special=shanghai || (mf.length>=48 && mf.startsWith("86982153"))
    val code=when { dalian -> "1160"; shanghai -> "2000"; else -> mf.part(2,4) }
    val serial=when { dalian -> mf.part(6,14); special -> mf.part(12,20); else -> mf.part(8,16) }
    val kind=if(dalian || special) "" else mf.part(16,18)
}

data class CityUnionInfo(
    val number:String, val typeText:String, val balanceText:String,
    val name:String, val channelIin:String?, val remark:String,
    val channelsUnlisted:Boolean, val cityCode:String,
    val printed:Boolean=false
) {
    // 上海单应用保留原始序列号，双标仅使用同次读到的交联卡号。
    fun verifyNumber(transitNo:String):CityUnionInfo {
        if(cityCode=="3100" && transitNo.matches(Regex("31048801[0-9]{10,12}")) && number.matches(Regex("4880[0-9]{12}")))
            return copy(number="3100"+number.drop(4))
        if(cityCode=="2000" && Regex("31[0-9]{16,18}").matches(transitNo))
            return copy(number="20000"+transitNo.takeLast(13),printed=true)
        return this
    }

    companion object {
        const val AID="A00000000386980701"
        internal fun validBasic(value:String)=value.length==60 && value.valid()
        fun parse(mf:String,selected:String,file:String,balance:String,init:String):CityUnionInfo? {
            val main=selected.ifEmpty { file }
            if(main.isEmpty() && balance.body(4).let { it.isEmpty() || it=="FFFFFFFF" }) return null
            val issue=Issuance(mf)
            val serial=main.part(12,20)
            val code=main.part(2,4)
            val fileCode=file.part(2,4)
            val conflict=fileCode.valid() && code.valid() && fileCode!=code
            val linked=!conflict && issue.serial.valid() && (!serial.valid() || issue.serial==serial)
                && (!code.valid() || code==issue.code) && (main.isEmpty() || issue.dalian || mf.part(0,2)==main.part(0,2))
            val cityCode=when { conflict -> ""; code.valid() -> code; linked -> issue.code; else -> "" }
            val rawNo=when {serial.valid()->serial;linked->issue.serial;else->""}
            val region=regions.prefixes[rawNo.take(6)]?.takeIf { cityCode.isNotEmpty() && rawNo.startsWith(cityCode) }
                ?: regions.cities[cityCode]
            val city=region?.get(0)
            val inter=regions.interop[cityCode]?.firstOrNull()?.substringAfterLast('-')?.takeIf { main.part(10,12)==cityCode }
            val brand=region?.get(1)?.ifBlank { inter ?: city+"城市一卡通" } ?: "住建部城市一卡通"
            val tj=cityCode=="3000"
            val iin=region?.get(2)?.takeIf { it.isNotEmpty() }
            val sh=cityCode=="2000" && rawNo.valid()
            val number=when {
                cityCode=="2660" && Regex("2660000100[0-9A-F]{6}").matches(rawNo) ->
                    "26600001"+rawNo.takeLast(6).toInt(16).toString().padStart(8,'0')
                else -> rawNo.ifEmpty { "—" }
            }
            // 上海序列号中段只是原始参考码，无独立卡种含义。
            val kindCode=when { linked && issue.kind.valid()->issue.kind; sh->rawNo.part(4,6); else->"" }
            val kind=when(kindCode) { ""->"—"; "0001"->"0001(普通卡)"; else->kindCode+"(未知卡种)" }
            val note=when {
                tj -> "天津住建部充值渠道与天津交联不同，暂未收录"
                city==null -> "未识别发卡城市，暂不匹配充值渠道"
                iin!=null -> "充值渠道参考"+city+"交联，以渠道实际支持为准"
                else -> city+"充值渠道暂未收录"
            }
            return CityUnionInfo(number,kind,amount(balance,"",init),brand,iin,note,tj,cityCode)
        }
    }
}
