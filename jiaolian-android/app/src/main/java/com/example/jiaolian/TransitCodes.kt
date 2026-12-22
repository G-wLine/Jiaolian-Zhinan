package com.example.jiaolian

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

internal object TransitCodes {
    data class Area(val province:String,val area:String,val city:String)
    data class Result(val issuer:String,val province:String,val city:String,val mismatch:Boolean) {
        val rows get()=listOf(issuer,province,city)
    }
    private val regions:Map<String,List<String>> by lazy {
        Gson().fromJson<Map<String,List<String>>>(DataStore.assetText("transit-code-regions.json"),
            object:TypeToken<Map<String,List<String>>>(){}.type)
    }
    private val provincesByPrefix by lazy {
        regions.entries.groupBy({it.key.take(2)},{it.value.first()}).mapValues { it.value.distinct() }
    }
    private fun normal(s:String)=s.replace(Regex("[市省]$"),"").replace(Regex("(?:壮族|回族|维吾尔)?自治区$"),"")
    private val preserve=setOf("上饶县","上饶市","乌鲁木齐县","乌鲁木齐市","九江县","九江市","伊宁县","伊宁市","兴安县","兴安盟","南昌县","南昌市","吉安县","吉安市","吉林市","吉林省","大同县","大同市","安阳县","安阳市","宜宾县","宜宾市","宜昌县","宜昌市","岳阳县","岳阳市","开封县","开封市","承德县","承德市","抚顺县","抚顺市","新乡县","新乡市","本溪县","本溪市","濮阳县","濮阳市","绍兴县","绍兴市","芜湖县","芜湖市","衡阳县","衡阳市","许昌县","许昌市","辽阳县","辽阳市","通化县","通化市","遵义县","遵义市","邢台县","邢台市","邯郸县","邯郸市","邵阳县","邵阳市","铜陵县","铜陵市","长治县","长治市","阜新县","阜新市")
    internal fun shortPlace(s:String)=if(s in preserve) s else s.replace(Regex("(?:特别行政区|(?:壮族|回族|维吾尔)?自治区|地区|盟|省|市|县)$"),"")
    private fun pretty(code:String,label:String)=if(code.isEmpty()) "未读到" else "$code(${label.ifBlank { "未核实" }})"
    fun decode(wd:WalletInfo?,issuerName:String,areas:List<Area>):Result {
        val p=wd?.provinceCode.orEmpty()
        val c=wd?.cityCode.orEmpty()
        val city=regions[c].orEmpty()
        // XX00 stores the two-digit province code padded with 00.
        val province=if(Regex("[1-9][0-9]00").matches(p)) provincesByPrefix[p.take(2)]?.singleOrNull()
            ?: regions[p]?.firstOrNull().orEmpty() else regions[p]?.firstOrNull().orEmpty()
        val expected=areas.map{normal(it.province)}.filter{it.isNotBlank()}.distinct()
        val read=listOfNotNull(province.takeIf{it.isNotEmpty()},city.firstOrNull()).map(::normal)
        val provinceMismatch=(read.size==2 && read[0]!=read[1]) ||
            (expected.size==1 && read.any{it!=expected[0]})
        val cityMismatch=city.size>1 && Regex("[0-9]{3}0").matches(c) && areas.isNotEmpty() &&
            areas.all { it.city.isNotEmpty() && it.city==areas[0].city } &&
            city.drop(1).none { label->areas.any { normal(label) in it.area } }
        return Result(pretty(wd?.issuer.orEmpty(),issuerName),pretty(p,shortPlace(province)),
            pretty(c,shortPlace(city.getOrNull(1).orEmpty())),provinceMismatch||cityMismatch)
    }
}
