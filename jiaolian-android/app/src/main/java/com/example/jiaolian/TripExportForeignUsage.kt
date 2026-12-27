package com.example.jiaolian

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

internal object TripExportForeignUsage {
    private val rules:Map<String,Map<String,List<List<String>>>> by lazy {
        Gson().fromJson<Map<String,Map<String,List<List<String>>>>>(
            DataStore.assetText("trip-export-foreign-usage.json"),
            object:TypeToken<Map<String,Map<String,List<List<String>>>>>(){}.type).orEmpty()
    }
    private val sites:Map<String,String> by lazy {
        val parsed=com.google.gson.JsonParser.parseString(DataStore.assetText("trip-tunionfans-choices.json")).asJsonArray
        parsed[0].asJsonObject.entrySet().associate { it.key to it.value.asString }
    }
    private val regional:Map<String,Map<String,Map<String,List<List<String>>>>> by lazy {
        Gson().fromJson<Map<String,Map<String,Map<String,List<List<String>>>>>>(
            DataStore.assetText("trip-export-regional-usage.json"),
            object:TypeToken<Map<String,Map<String,Map<String,List<List<String>>>>>>(){}.type).orEmpty()
    }
    private val regionalIssuers=mapOf("3020" to "31048312","3022" to "31048312","3023" to "31048312",
        "3040" to "31048305","3050" to "31048303","3052" to "31048315")
    private val regionPrefix=Regex("^(苏州|无锡|常州|昆山|太仓|张家港|江阴|宜兴|常熟|金坛|溧阳)")
    private fun routeKey(value:String)=value.trim().replace('（','(').replace('）',')')
        .replace(regionPrefix,"").removeSuffix("路").removeSuffix("线").uppercase(java.util.Locale.ROOT)
    private fun samePlace(expected:String,actual:String)=actual.trim().split('(' ,'（')
        .any { routeKey(it.trimEnd(')', '）'))==routeKey(expected) }
    private fun chargeCents(value:String):Int? {
        val m=Regex("""^(\d{1,7})(?:\.(\d{1,2}))?$""").matchEntire(value.trim().removePrefix("¥").trim()) ?: return null
        return m.groupValues[1].toInt()*100 + m.groupValues[2].padEnd(2,'0').toInt()
    }
    // An integer-yuan base means one yuan contributes exactly [rate] cents after discount.
    // A compatible transfer amount supports the same policy label, not proof of a transfer.
    private fun assess(rows:List<List<String>>,place:String,amount:String):String {
        val exact=rows.filter { it[0].isNotEmpty() && samePlace(it[0],place) }
        val chosen=exact.ifEmpty { rows.filter { it[0].isEmpty() } }
        val cents=chargeCents(amount) ?: return chosen.filter { it[4]=="auto" }.map { it[1] }.distinct().singleOrNull().orEmpty()
        if(cents<=0 || chosen.isEmpty() || chosen.any { it[4]!="auto" })return ""
        val matches=chosen.filter { row ->
            val deduction=row[3].toInt()
            row[2].split(',').mapNotNull { it.toIntOrNull() }.any { rate ->
                rate>0 && (cents%rate==0 || deduction>0 &&
                    ((cents+deduction)%rate==0 || (cents*100L+deduction.toLong()*rate)%(rate*100L)==0L))
            }
        }.map { it[1] }.distinct()
        return matches.singleOrNull() ?: if(matches.isEmpty() && cents%100==0 && chosen.all { it[4]=="auto" }) "基准价" else ""
    }
    private fun dedicatedSuzhou(destination:String,system:String,place:String)=destination=="3205" &&
        system=="苏州公交" && (listOf("专线","定制公交").any { it in place } || samePlace("示范区2路",place))

    private fun regionalRows(city:String,issuerCity:String,system:String,cardNumber:String):List<List<String>>? {
        val destination=(sites[city] ?: "3204".takeIf { city=="3042" }) ?: return null
        val rawIin=Regex("^3104[0-9]{4}").find(cardNumber.trim())?.value
        val selectedIin=rawIin ?: regionalIssuers[issuerCity]
        val active=regional[destination]?.get(system)
        selectedIin?.let { active?.get(it) }?.let { return it }
        val origin=sites[issuerCity]
        val provinceGroup=when {
            selectedIin in regionalIssuers.values -> null
            origin?.startsWith("32")==true || rawIin?.startsWith("310483")==true -> "JS_OTHER"
            origin!=null -> "OUTSIDE"
            else -> null
        }
        return provinceGroup?.let { active?.get(it) }
    }

    /** Preserve negotiated card/route scopes, but recompute the price under the new integer/half rules. */
    internal fun scopedPlainRates(city:String,issuerCity:String,system:String,place:String,cardNumber:String):List<Pair<String,Int>> {
        val destination=(sites[city] ?: "3204".takeIf { city=="3042" }) ?: return emptyList()
        if(dedicatedSuzhou(destination,system,place))return listOf("基准价" to 100)
        val rows=regionalRows(city,issuerCity,system,cardNumber) ?: return emptyList()
        val exact=rows.filter { it.size>=5 && it[0].isNotEmpty() && samePlace(it[0],place) }
        val chosen=exact.ifEmpty { rows.filter { it.size>=5 && it[0].isEmpty() } }
        return chosen.filter { it[4]=="auto" }.flatMap { row ->
            row[2].split(',').mapNotNull { rate -> rate.toIntOrNull()?.takeIf { it in 1..100 }?.let { row[1] to it } }
        }.distinct()
    }

    fun suggest(city:String,issuerCity:String,system:String,place:String,ordinaryFare:String,amount:String="",cardNumber:String=""):String {
        if(ordinaryFare!="基准价")return ordinaryFare
        val destination=(sites[city] ?: "3204".takeIf { city=="3042" }) ?: return ordinaryFare
        val systemName=system.trim()
        if(dedicatedSuzhou(destination,systemName,place))return "基准价"
        regionalRows(city,issuerCity,systemName,cardNumber)?.let { return assess(it,place,amount) }
        val origin=sites[issuerCity]
        if(origin==null)return ordinaryFare
        if(origin==destination)return ordinaryFare
        val province=origin.take(2)
        val corridor=province in setOf("11","12","13")
        val hits=rules[city]?.get(system.trim()).orEmpty().mapNotNull { row ->
            if(row.size!=3)return@mapNotNull null
            val (scope,line,label)=row
            val matches=when(scope) {
                "*" -> true
                "京津冀" -> corridor
                "京津冀外" -> !corridor
                "省外" -> province!=destination.take(2)
                else -> false
            }
            if(!matches || line.isNotEmpty() && !Regex("(?<![0-9])"+Regex.escape(line)+"(?:路|(?=\\)$|$))").containsMatchIn(place))null
            else ((if(line.isEmpty())0 else 2)+(if(scope=="*")0 else 1)) to label
        }
        val priority=hits.maxOfOrNull { it.first } ?: return ordinaryFare
        return hits.filter { it.first==priority }.map { it.second }.distinct().singleOrNull() ?: ordinaryFare
    }
}
