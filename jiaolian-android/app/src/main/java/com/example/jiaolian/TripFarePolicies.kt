package com.example.jiaolian

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

internal object TripFarePolicies {
    data class Row(val scope:String, val text:String)
    data class Group(val title:String,val city:String="",val rows:List<Row>,val note:String="")
    data class Brand(val iin:String,val issuer:String)
    data class Monthly(val city:String,val name:String,val scope:String,val text:String,val kind:String,
                       val apps:Map<String,List<String>>,val brands:List<Brand>,val start:String,val end:String)
    private val monthly by lazy {
        Gson().fromJson(DataStore.assetText("trip-monthly.json"),Array<Monthly>::class.java).toList()
    }
    fun today()=java.text.SimpleDateFormat("yyyyMMdd",java.util.Locale.ROOT).format(java.util.Date())
    internal fun applicable(app:String,code:String,type:String,serial:String="",issuer:String="",date:String=today()):List<Monthly> {
        val number=serial.filter(Char::isDigit)
        val org=issuer.take(8).takeIf { it.length==8 && it.all(Char::isDigit) }
        val kind=type.takeUnless { it in setOf("—","未读到") }.orEmpty()
        return monthly.filter { r->
            val allowed=r.apps[app] ?: return@filter false
            if(kind !in allowed && "*" !in allowed)return@filter false
            if(date<r.start || (r.end.isNotEmpty() && date>r.end))return@filter false
            if(app!="transit")return@filter code==r.city
            r.brands.any { b->
                val exact=number.startsWith(b.iin)
                val fallback=number.length<8 && b.issuer==org
                (exact || fallback) && (org==null || org==b.issuer) &&
                    (code==r.city || code==b.issuer.takeLast(4) || code.isBlank() || code=="0000")
            }
        }
    }
    private data class WalletCatalogue(
        val sharedBase:Boolean,
        val cities:Map<String,Map<String,List<List<String>>>>,
        val cardTypes:Map<String,Map<String,Map<String,List<List<String>>>>>
    )
    private val walletCityCodes:Map<String,String> by lazy {
        Gson().fromJson<Map<String,String>>(DataStore.assetText("trip-wallet-fares/cities.json"),
            object:TypeToken<Map<String,String>>(){}.type).orEmpty()
    }
    private val walletCache=mutableMapOf<String,WalletCatalogue>()
    private fun wallet(id:String?):WalletCatalogue? {
        if(id==null || (!regions.local.containsKey(id) && id !in setOf("cityUnion","lingnan","octopus")))return null
        return walletCache.getOrPut(id) {
            Gson().fromJson(DataStore.assetText("trip-wallet-fares/$id.json"),WalletCatalogue::class.java)
        }
    }
    private val policies:Map<String,Map<String,List<List<String>>>> by lazy {
        Gson().fromJson<Map<String,Map<String,List<List<String>>>>>(DataStore.assetText("trip-fare-policies.json"),
            object:TypeToken<Map<String,Map<String,List<List<String>>>>>(){}.type).orEmpty()
    }
    private val fareCityNames=mapOf("8880" to "巴音郭楞","1364" to "雄安","9101" to "香港","9102" to "澳门","9001" to "澳门")
    private fun city(code:String)=if(code.matches(Regex("[0-9]{4}")) && code!="0000")
        fareCityNames[code] ?: TransitCodes.tripCity(code) else ""
    // CU and local wallet city IDs are not MOT IDs. Resolve their own issuing region
    // before selecting a fare policy; never use the adjacent MOT application's issuing city.
    fun fromHistory(history:TripHistory,page:CardPage?=null,issuedRegion:String="",cardType:String="",
                    walletCityTitle:String="",serial:String="",issuer:String="",date:String=today()):List<Group> {
        val isTransit=page==null || page==CardPage.TRANSIT
        val wallet=if(isTransit) null else wallet(page?.id)
        val regionPattern=Regex("^([0-9]{4})[（(]([^()（）]+)[）)]")
        val titlePattern=Regex("^\\([0-9]{4}\\)(.+)$")
        val issued=regionPattern.find(issuedRegion)
        val regionName=issued?.groupValues?.get(2).orEmpty().takeUnless { it=="未核实" }.orEmpty()
        val regionCode=issued?.groupValues?.get(1).orEmpty()
        val localHome=if(page==CardPage.OCTOPUS)"香港" else regionName.ifBlank {
            titlePattern.matchEntire(walletCityTitle)?.groupValues?.get(1).orEmpty()
        }.ifBlank {
            when(page) {
                CardPage.OCTOPUS -> "香港"
                CardPage.LINGNAN,CardPage.CITY_UNION -> regions.cities[regionCode]?.firstOrNull().orEmpty()
                else -> regions.local[page?.id]?.getOrNull(1).orEmpty()
            }
        }
        val code=if(isTransit) history.issuerCity else
            walletCityCodes[localHome.removeSuffix("市")].orEmpty()
        val cardTypeKey=cardType.substringBefore('(').trim().takeUnless { it in setOf("—","未读到") }.orEmpty()
        val offers=applicable(page?.id ?: "transit",code,cardTypeKey,serial,issuer,date)
        // The catalogue and issuer sometimes use different codes for the same place.
        val localCode=offers.firstOrNull()?.city?.takeIf { code=="6900" || code.isBlank() || code=="0000" } ?: code
        val home=if(isTransit) city(localCode).ifBlank { offers.firstOrNull()?.name.orEmpty() } else localHome
        fun rows(cityCode:String,kind:String):List<Row> {
            val records=if(isTransit) policies[cityCode]?.get(kind) else
                wallet?.cardTypes?.get(cardTypeKey)?.get(cityCode)?.get(kind) ?: wallet?.cities?.get(cityCode)?.get(kind)
            // Share generic fares, never import a local-only scheme into the foreign list.
            val base=records ?: if(kind=="base" && wallet?.sharedBase==true)policies[cityCode]?.get(kind) else null
            val rows=base.orEmpty().filterNot { row->
                kind=="local" && (monthly.any { it.text==row.getOrNull(1) } ||
                    (isTransit && cardTypeKey!="01" && row.getOrNull(1)?.contains("普通卡")==true))
            }.mapNotNull { if(it.size!=4)null else Row(it[0],it[1]) }
            return if(kind!="local")rows else rows+offers.filter { it.kind!="补贴" }.map { Row(it.scope,it.text) }
        }
        fun local(kind:String,title:String):Group {
            val facts=rows(localCode,kind)
            return Group(title,home,facts,when {
                facts.isNotEmpty() -> ""
                home.isBlank() -> "未识别发卡地区"
                kind=="base" -> "现金原价未核实"
                else -> "暂无已核实的本地优惠"
            })
        }
        val inbound=rows(localCode,"foreign")
        val foreign=inbound.map { it.copy(scope="$home · "+it.scope) }.toMutableList()
        if(home.isNotBlank() && foreign.isEmpty())foreign.add(Row("外地卡在"+home,"是否优惠未核实。能刷卡不代表能享受本地折扣。"))
        val seen=listOf(home,city(code)).filter(String::isNotBlank).map { it.removeSuffix("市") }.toMutableSet()
        if(home.isNotBlank()) for(journey in history.journeys)for(point in journey.points) {
            val dst=city(point.code)
            if(dst.isBlank() || seen.size>=9 || !seen.add(dst.removeSuffix("市")))continue
            val facts=rows(point.code,"foreign")
            if(facts.isEmpty())foreign.add(Row("本卡在"+dst,"是否优惠未核实。"))
            else foreign.addAll(facts.map { it.copy(scope="$dst · "+it.scope) })
        }
        val subsidy=offers.filter { it.kind=="补贴" }
        return listOf(
            local("base","本地基准价"),
            local("local","本地刷卡优惠"),
            Group("异地交联卡优惠",rows=foreign,note=if(foreign.isEmpty())"暂无已核实的异地优惠" else "")
        ) + (if(subsidy.isEmpty())emptyList() else listOf(Group("政府公共交通补贴",home,subsidy.map { Row(it.scope,it.text) }))) +
            listOf(Group("适用优惠说明",home,offers.filterNot { it.kind=="补贴" }.map { Row(it.name+" · "+it.scope+" · "+it.kind,it.text) }))
    }
}
