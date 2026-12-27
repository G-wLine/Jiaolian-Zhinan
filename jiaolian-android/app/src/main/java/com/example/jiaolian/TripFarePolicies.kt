package com.example.jiaolian

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

internal object TripFarePolicies {
    data class Row(val scope:String, val text:String)
    data class Group(val title:String,val city:String="",val rows:List<Row>,val note:String="")
    private val policies:Map<String,Map<String,List<List<String>>>> by lazy {
        Gson().fromJson<Map<String,Map<String,List<List<String>>>>>(DataStore.assetText("trip-fare-policies.json"),
            object:TypeToken<Map<String,Map<String,List<List<String>>>>>(){}.type).orEmpty()
    }
    private val fareCityNames=mapOf("8880" to "巴音郭楞","1364" to "雄安","9101" to "香港","9102" to "澳门","9001" to "澳门")
    private fun city(code:String)=if(code.matches(Regex("[0-9]{4}")) && code!="0000")
        fareCityNames[code] ?: TransitCodes.tripCity(code) else ""
    private fun rows(code:String,kind:String)=policies[code]?.get(kind).orEmpty().mapNotNull {
        if(it.size!=4)null else Row(it[0],it[1])
    }
    fun fromHistory(history:TripHistory):List<Group> {
        val code=history.issuerCity
        val home=city(code)
        fun local(kind:String,title:String):Group {
            val facts=rows(code,kind)
            return Group(title,home,facts,when {
                facts.isNotEmpty() -> ""
                home.isBlank() -> "未识别发卡地区"
                kind=="base" -> "现金原价未核实"
                else -> "暂无已核实的本地优惠"
            })
        }
        val inbound=rows(code,"foreign")
        val foreign=inbound.map { it.copy(scope="$home · "+it.scope) }.toMutableList()
        if(home.isNotBlank() && foreign.isEmpty())foreign.add(Row("外地卡在"+home,"是否优惠未核实。能刷卡不代表能享受本地折扣。"))
        val seen=mutableSetOf(home)
        if(home.isNotBlank()) for(journey in history.journeys)for(point in journey.points) {
            val dst=city(point.code)
            if(dst.isBlank() || seen.size>=9 || !seen.add(dst))continue
            val facts=rows(point.code,"foreign")
            if(facts.isEmpty())foreign.add(Row("本卡在"+dst,"是否优惠未核实。"))
            else foreign.addAll(facts.map { it.copy(scope="$dst · "+it.scope) })
        }
        return listOf(
            local("base","本地基准价"),
            local("local","本地刷卡优惠"),
            Group("异地交联卡优惠",rows=foreign,note=if(foreign.isEmpty())"暂无已核实的异地优惠" else "")
        )
    }
}
