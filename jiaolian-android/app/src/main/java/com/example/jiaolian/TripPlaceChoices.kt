package com.example.jiaolian

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

/** Export-only suggestions; observed names never modify the transaction decoder. */
internal object TripPlaceChoices {
    private val stationRows by lazy {
        val rows=Gson().fromJson<Map<String,String>>(DataStore.assetText("stations.json"),
            object:TypeToken<Map<String,String>>(){}.type).orEmpty()
        rows.entries.groupBy { it.key.take(4) }
    }
    private data class SiteGroup(val city:String,val system:String,val places:List<String>)
    private val siteGroups by lazy {
        Gson().fromJson<Map<String,SiteGroup>>(DataStore.assetText("trip-tunionfans-places.json"),
            object:TypeToken<Map<String,SiteGroup>>(){}.type).orEmpty()
    }
    private val siteIds by lazy {
        siteGroups.entries.associate { (id,group) -> (group.city to group.system) to id }
    }

    private fun lookup(city:String,system:String):SiteGroup? {
        if(ShanghaiBusTerminals.matches(city.ifBlank { "2900" },system)) {
            return siteGroups["31010001"]
        }
        val siteCity=TripExport.siteCityCode(city) ?: city
        val choice=system.trim().let { if(siteCity=="8200" && it=="澳门巴士")"澳門巴士" else it }
        // Names come from the site's existing catalog. Do not strip BOM/STM or
        // borrow observations from another system even when labels look similar.
        val id=siteIds[siteCity to choice] ?: choice.takeIf { siteGroups[it]?.city==siteCity }
        return id?.let { siteGroups[it] }
    }

    internal fun observed(city:String,system:String):List<String> = lookup(city,system)?.places.orEmpty()

    private enum class Kind { RAIL,BRT,BUS,OTHER }
    private fun kind(system:String):Kind=when {
        Regex("BRT|快速公交",RegexOption.IGNORE_CASE).containsMatchIn(system)->Kind.BRT
        system.contains("公交") || system.contains("公共汽") || system.contains("公共电")->Kind.BUS
        Regex("地铁|轨道|铁路|磁浮|磁悬浮|有轨电车|城际|港铁").containsMatchIn(system)->Kind.RAIL
        else->Kind.OTHER
    }

    fun dictionary(city:String,system:String):List<String> {
        val imported=lookup(city,system)
        val isId=system.trim().matches(Regex("[0-9]{8}"))
        if(isId && imported==null)return emptyList()
        val catalogName=if(isId && !ShanghaiBusTerminals.matches(city,system))
            imported?.system ?: system else system
        return merge(existingDictionary(city,catalogName),imported?.places.orEmpty())
    }

    internal fun existingDictionary(city:String,system:String):List<String> {
        if(ShanghaiBusTerminals.matches(city.ifBlank { "2900" },system)) {
            return ShanghaiBusTerminals.lines()
        }
        if(!city.matches(Regex("[0-9]{4}")) || city=="0000")return emptyList()
        val selected=system.trim().removeSuffix("BOM").removeSuffix("STM")
        val target=kind(selected)
        val offered=TripExport.siteOptions(city)
        val knownSystem=offered.any { it.removeSuffix("BOM").removeSuffix("STM")==selected }
        val allLocal=selected.isBlank() || (target==Kind.OTHER && !knownSystem)
        val values=mutableListOf<String>()
        for(row in stationRows[city].orEmpty()) {
            // A device-type sentinel is not a station. Its terminals add real names below.
            if(row.key=="3380006200010024" && row.value=="金华BRT自动售货机")continue
            val (route,stop)=if(" · " in row.value) row.value.substringBefore(" · ") to row.value.substringAfter(" · ")
                else "" to row.value
            val brt=kind(route)==Kind.BRT || (city=="3930" && row.key.length==12 &&
                row.key.substring(4,8).startsWith("0021")) || (city=="3380" && stop.startsWith("金华BRT"))
            val rail=route.isNotBlank() || (city=="3380" && stop in setOf("春晗","凌云","义乌高铁站"))
            if(!brt && !rail)continue
            val mapped=if(city=="2900" && route.startsWith("BRT奉浦"))"上海奉贤BRT"
                else TripExport.siteSystem(city,if(brt)2 else 1,brt,"","",route)
            val belongs=when(target) {
                Kind.BUS -> false
                Kind.BRT -> brt && (mapped.isBlank() || mapped==selected) &&
                    (city!="3380" || selected=="金华BRT")
                Kind.RAIL -> !brt && (mapped.isBlank() || mapped==selected || !knownSystem) &&
                    !(city=="2900" && route=="机场联络线" && selected=="上海地铁")
                Kind.OTHER -> allLocal
            }
            if(!belongs)continue
            if(route.isNotEmpty())values.add(route)
            val actualRoute=if(city=="3380" && route.isBlank() && !brt)"金义东线" else route
            values.add(TripExport.recordPlace(stop,actualRoute))
        }
        if(target==Kind.BUS || allLocal) {
            for(section in listOf("rawBus","special")) {
                values+=Transport.rules[section].orEmpty().filterKeys { it.startsWith("$city/") }.values
            }
            if(city=="2900" && selected in setOf("","上海公交"))values+=Transport.rules["sh"].orEmpty().values
        }
        return merge(emptyList(),values)
    }

    fun key(city:String,system:String)="trip_place_history_v1:"+city.trim()+":"+system.trim()
    fun merge(history:List<String>,builtIn:List<String>)=(history+builtIn).map(String::trim)
        .filter(String::isNotEmpty).distinct()
    fun remember(history:List<String>,typed:String,initial:String,builtIn:List<String>):List<String> {
        val cleaned=typed.trim()
        if(cleaned.isEmpty() || cleaned in builtIn || (cleaned==initial.trim() && cleaned !in history))return history
        return merge(listOf(cleaned),history)
    }
    fun remove(history:List<String>,item:String)=history.filterNot { it==item }
}
