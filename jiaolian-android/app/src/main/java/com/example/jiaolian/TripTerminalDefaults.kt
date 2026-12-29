package com.example.jiaolian

import com.google.gson.JsonParser
import java.text.Normalizer
import java.util.GregorianCalendar
import java.util.TimeZone
import java.util.Locale

/** Workbook-backed suggestions; only exact receiving system and route/station matches supply evidence. */
internal object TripTerminalDefaults {
    data class Entry(val model:String,val date:Int,val count:Int)
    data class SystemRow(val city:String,val name:String,val top:String,val choices:List<String>,
                         val routes:Map<String,List<Entry>>)
    fun key(value:String)=Normalizer.normalize(value,Normalizer.Form.NFKC)
        .replace(Regex("\\s+"),"").lowercase(Locale.ROOT)
    private val numerical=Regex("[0-9]+")
    private const val SHANGHAI_BUS="31010001"
    private const val SUZHOU_BUS="32050001"
    private const val SUZHOU_HUAJIE="华捷HJ-G70"
    // Workbook 系统时间表: other models last seen 2022-08-06; first newer-only
    // sighting 2022-08-11. Use the latter as the user-confirmed default boundary,
    // not as the historical installation day.
    private const val SUZHOU_HUAJIE_DEFAULT_FROM=20220811
    private val suxiOne=Regex("苏锡(?:公交)?0*1(?:号|路|线)?(?![0-9])")
    private fun suxiException(id:String,place:String)=id==SUZHOU_BUS && suxiOne.containsMatchIn(key(place))
    internal fun fleetDefault(id:String,place:String,date:Int?):String =
        if(id==SUZHOU_BUS && place.isNotBlank() && date!=null && date>=SUZHOU_HUAJIE_DEFAULT_FROM &&
            !suxiException(id,place)) SUZHOU_HUAJIE else ""
    internal fun pendingModel(value:String)=TripExportReview.pending(6,value)
    internal fun bareModel(value:String)=TripExportReview.strip(value)
    private val catalog by lazy {
        runCatching { parse(DataStore.assetText("trip-terminal-defaults.json")) }.getOrDefault(emptyMap())
    }
    data class Period(val first:Int,val last:Int=first) {
        init { require(first<=last) }
        operator fun contains(day:Int)=day in first..last
    }
    internal data class Sighting(val model:String,val periods:List<Period>,val count:Int)
    internal data class Timeline(val city:String,val name:String,val routes:Map<String,List<Sighting>>)
    data class ModelOption(val model:String,val periods:List<Period> = emptyList()) {
        fun evidence():String {
            fun day(value:Int)=value.toString().let { it.take(4)+"-"+it.substring(4,6)+"-"+it.takeLast(2) }
            if(periods.isEmpty())return ""
            if(periods.size==1 && periods[0].first==periods[0].last)return "实测日 "+day(periods[0].first)
            return "实测区间 "+periods.joinToString(" / ") {
                if(it.first==it.last)day(it.first) else day(it.first)+" 至 "+day(it.last)
            }
        }
    }
    private val timelines by lazy {
        runCatching { parseTimeline(DataStore.assetText("trip-terminal-chronology.json")) }.getOrDefault(emptyMap())
    }
    private val systems by lazy {
        catalog + timelines.filterKeys { it !in catalog }.mapValues { (_,r)->SystemRow(r.city,r.name,"",emptyList(),emptyMap()) }
    }
    private val lookup by lazy { systems.entries.groupBy { (_,r)->r.city to key(r.name) } }

    internal fun parseTimeline(raw:String):Map<String,Timeline> = JsonParser.parseString(raw).asJsonObject
        .entrySet().associate { (id,rawRow)->
            val row=rawRow.asJsonObject
            val routes=row.getAsJsonObject("routes").entrySet().associate { (place,entries)->
                key(place) to entries.asJsonArray.map { item->
                    val pair=item.asJsonArray
                    val periods=pair[1].asJsonArray.map {
                        if(it.isJsonArray)Period(it.asJsonArray[0].asInt,it.asJsonArray[1].asInt)
                        else Period(it.asInt)
                    }
                    Sighting(pair[0].asString,periods,pair[2].asInt)
                }.filter { it.periods.isNotEmpty() }
            }
            id to Timeline(row["city"].asString,row["name"].asString,routes)
        }
    private val formerModelNames by lazy {
        runCatching {
            JsonParser.parseString(DataStore.assetText("trip-terminal-model-aliases.json")).asJsonObject
                .entrySet().associate { (name, former) -> name to former.asString }
        }.getOrDefault(emptyMap())
    }

    private val generalAliases=mapOf("渤海化学FJZ-09X" to listOf("环球鸡蛋","09X"),
        "渤海化学FJZ-211" to listOf("环球反人类","刷屏","211"))

    internal fun parse(raw:String):Map<String,SystemRow> = JsonParser.parseString(raw).asJsonObject
        .entrySet().associate { (id,value)->
            val objectRow=value.asJsonObject
            val routes=objectRow.getAsJsonObject("routes").entrySet().groupBy { (route,_)->key(route) }
                .mapValues { (_,named)->named.flatMap { (_,entries)->entries.asJsonArray.map { item->
                    val cells=item.asJsonArray
                    Entry(cells[0].asString,cells[1].asInt,cells[2].asInt)
                } }.distinct() }
            id to SystemRow(objectRow["city"].asString,objectRow["name"].asString,objectRow["top"].asString,
                objectRow.getAsJsonArray("choices").map { it.asString },routes)
        }

    private fun selected(siteCity:String,system:String):Pair<String,SystemRow>? {
        val code=system.trim()
        systems[code]?.takeIf { siteCity.isBlank() || it.city==siteCity.trim() }?.let { return code to it }
        val city=siteCity.trim()
        if((city.isBlank() && code=="上海公交") ||
            (city=="2900" && code in setOf("上海公交",SHANGHAI_BUS)))
            systems[SHANGHAI_BUS]?.let { return SHANGHAI_BUS to it }
        val direct=lookup[city to key(system)].orEmpty()
        val aliases=if(city=="8200" && system.trim() in setOf("澳门巴士","澳門巴士"))
            lookup[city to key("澳门巴士")].orEmpty()+lookup[city to key("澳門巴士")].orEmpty()
            else emptyList()
        val entry=(direct+aliases).distinctBy { it.key }.singleOrNull() ?: return null
        return entry.key to entry.value
    }
    private fun evidence(id:String,place:String):List<Sighting> {
        val route=key(place)
        val routes=timelines[id]?.routes.orEmpty()
        return routes[route] ?: if(id=="31010001" && numerical.matches(route))routes[route+"路"].orEmpty()
            else emptyList()
    }
    private val utc=TimeZone.getTimeZone("UTC")
    private fun dayNumber(code:Int):Long? {
        val year=code/10000
        if(year !in 1900..2199)return null
        return runCatching {
            GregorianCalendar(utc,Locale.ROOT).apply {
                clear()
                isLenient=false
                set(year,code/100%100-1,code%100)
            }.timeInMillis / 86_400_000L
        }.getOrNull()
    }
    internal fun calendarDate(raw:String):Int? {
        val value=raw.trim()
        val digits=when {
            value.matches(Regex("[0-9]{8}(?:[0-9]{6})?")) -> value.take(8)
            value.matches(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}(?: [0-9]{2}:[0-9]{2}:[0-9]{2})?")) ->
                value.take(10).replace("-","")
            else -> return null
        }
        return digits.toIntOrNull()?.takeIf { dayNumber(it)!=null }
    }
    internal fun inferred(seen:List<Sighting>,date:Int):String {
        val model=seen.filter { sighting->sighting.periods.any { date in it } }
            .map { it.model }.distinct().singleOrNull() ?: return ""
        // Interleaving/overlapping evidence remains pending, even inside a period.
        return model.takeUnless { candidate->seen.any { it.model!=candidate &&
            it.periods.first().first<=date && it.periods.last().last>=date } }.orEmpty()
    }
    fun default(siteCity:String,system:String,place:String,date:String=""):String {
        val (id,_)=selected(siteCity,system) ?: return ""
        val day=calendarDate(date) ?: return ""
        return fleetDefault(id,place,day).ifEmpty { inferred(evidence(id,place),day) }
    }

    private val systemFrequency by lazy {
        timelines.mapValues { (_,timeline)->
            timeline.routes.values.flatten().groupBy { it.model }
                .mapValues { (_,samples)->samples.sumOf { it.count } }
        }
    }

    /** The same ranking applies to every receiving system; unrelated systems never supply a fallback. */
    internal fun modelOrder(known:List<Sighting>,frequency:Map<String,Int>,targetDate:Int?):List<String> {
        val target=targetDate?.let(::dayNumber)
        val byModel=known.groupBy { it.model }
        fun distance(samples:List<Sighting>):Long =
            if(target==null)Long.MAX_VALUE else samples.flatMap { it.periods }
                .mapNotNull { period->
                    val first=dayNumber(period.first) ?: return@mapNotNull null
                    val last=dayNumber(period.last) ?: return@mapNotNull null
                    kotlin.math.abs(target-target.coerceIn(first,last))
                }.minOrNull() ?: Long.MAX_VALUE
        val route=byModel.entries.sortedWith(compareBy<Map.Entry<String,List<Sighting>>> { distance(it.value) }
            .thenByDescending { it.value.sumOf { sample->sample.count } }
            .thenByDescending { frequency[it.key] ?: 0 }.thenBy { it.key }).map { it.key }
        val system=frequency.keys.sortedWith(compareByDescending<String> { frequency[it] ?: 0 }.thenBy { it })
        return (route+system).distinct()
    }

    private fun rankedModels(id:String,seen:List<Sighting>,date:Int?):List<String> =
        modelOrder(seen,systemFrequency[id].orEmpty(),date ?: calendarDate(TripExport.localTestDate()))

    /** UI and batch staging carry the marker, while only an unmarked model can be submitted. */
    fun fieldDefault(siteCity:String,system:String,place:String,date:String=""):String {
        val (id,_)=selected(siteCity,system) ?: return ""
        val seen=evidence(id,place)
        val day=calendarDate(date)
        val confirmed=fleetDefault(id,place,day).ifEmpty { day?.let { inferred(seen,it) }.orEmpty() }
        if(confirmed.isNotBlank())return confirmed
        if(suxiException(id,place) || (id==SUZHOU_BUS && place.isBlank()))return ""
        return rankedModels(id,seen,day).firstOrNull()?.let { it+TripExportReview.SUFFIX }.orEmpty()
    }

    internal fun search(id:String,values:List<String>,query:String):List<String> {
        val needle=key(query)
        if(needle.isBlank())return values
        fun keys(model:String):List<String> = (listOfNotNull(model,formerModelNames[model])+generalAliases[model].orEmpty()+
            if(id=="31010001")ShanghaiBusTerminals.aliasesFor(model) else emptyList()).map(::key)
        return (values.filter { needle in keys(it) }+
            values.filter { model->keys(model).any { needle in it } }).distinct()
    }
    fun ranked(siteCity:String,system:String,place:String,query:String,date:String="",current:String=""):List<ModelOption> {
        val (id,row)=selected(siteCity,system) ?: return listOf(bareModel(current)).filter {
            it.isNotBlank() && (pendingModel(query) || key(query) in key(it))
        }.map { ModelOption(it) }
        val day=calendarDate(date)
        val seen=evidence(id,place)
        val byModel=seen.associateBy { it.model }
        val preferred=fleetDefault(id,place,day).ifEmpty { day?.let { inferred(seen,it) }.orEmpty() }
        val values=(listOf(preferred)+rankedModels(id,seen,day)+row.choices+bareModel(current))
            .filter(String::isNotBlank).distinct()
        return search(id,values,if(pendingModel(query))"" else query)
            .map { ModelOption(it,byModel[it]?.periods.orEmpty()) }
    }
    fun suggestions(siteCity:String,system:String,place:String,query:String,current:String=""):List<String> {
        return ranked(siteCity,system,place,query,current=current).map { it.model }
    }
}
