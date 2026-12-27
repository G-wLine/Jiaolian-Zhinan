package com.example.jiaolian

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

internal object Transport {
    private fun tables(name:String):Map<String,Map<String,String>> =
        Gson().fromJson(DataStore.assetText(name+".json"),object:TypeToken<Map<String,Map<String,String>>>(){}.type)
    val rules by lazy { tables("trip-rules") }
    private val devices by lazy { tables("equipment") }
    private val namedBus by lazy { tables("trip-named-bus") }
    private val busRegions by lazy { tables("trip-bus-regions") }
    // A narrowly scoped 1E layout with no usable route number, not a BRT identifier.
    internal fun suppressBusRoute(raw1E:String):Boolean =
        raw1E.length==96 && busRaw.matches(raw1E) && raw1E.part(9,10)=="02" &&
            raw1E.part(32,34)=="6410" && raw1E.part(36,38)=="6410" && raw1E.part(14,16)=="6900"

    internal fun busRuleRegion(raw1E:String, issuerRegion:String=""):String? {
        if(raw1E.length!=96 || !busRaw.matches(raw1E) || raw1E.part(9,10)!="02")return null
        val city=raw1E.part(32,34)
        val routingArea=raw1E.part(36,38)
        val routeField=raw1E.part(10,16)
        if(city=="1000" && routeField.substring(8,11)=="900")return "1340"
        if(city=="7050" && raw1E.part(0,1)=="02")return "5540"
        if(city=="3010" && routeField.substring(8,12) in setOf("0010","0019"))return "3142"
        busRegions["pair"]?.get("$city/$routingArea")?.let { return it }
        busRegions["plain"]?.get(city)?.let { return it }
        // The original transaction city and the 8-byte acquiring-institution field are separate.
        if(routingArea=="3050" && issuerRegion!="0000" && issuerRegion.matches(busIssuerRegion) && city==issuerRegion) return "3050"
        return busRegions["institution"]?.get(raw1E.part(34,38))
    }
    private data class AcquirerArea(val acquirer:String?,val area:String?)
    private val acquirerPrefix=Regex("[0-9]{8}")
    private val acquirerCities by lazy {
        val rows=Gson().fromJson<List<AcquirerArea>>(DataStore.assetText("iin-table.json"),
            object:TypeToken<List<AcquirerArea>>(){}.type).orEmpty()
        rows.filter { it.acquirer.orEmpty().matches(acquirerPrefix) }
            .groupBy { it.acquirer.orEmpty() }
            .mapNotNull { (prefix,group)->
                val candidate=prefix.takeLast(4)
                val areas=group.mapNotNull { it.area?.trim()?.takeIf(String::isNotBlank) }.distinct()
                if(areas.isNotEmpty() && areas.all { TransitCodes.acquirerAreaMatches(candidate,it) })
                    prefix to candidate else null
            }.toMap()
    }
    private fun acquirerCity(raw1E:String):String? {
        val prefix=raw1E.part(34,38)
        if(!prefix.matches(acquirerPrefix))return null
        // MTR's observed acquiring identifier and the other Hong Kong identifier recorded in the IIN table.
        if(prefix in setOf("10019101","11119101"))return "0344"
        return busRegions["institution"]?.get(prefix) ?: acquirerCities[prefix]
    }
    internal fun transactionCity(raw1E:String):String {
        val raw=raw1E.part(32,34)
        return if(TransitCodes.isTripCity(raw))raw else acquirerCity(raw1E) ?: raw
    }
    private fun transactionCityNote(raw1E:String,city:String,point:TripPoint):String {
        if(point.code.isNotBlank() && point.code!=city) return "按收单机构匹配："+point.city
        val label=if(city=="0344")"香港" else TransitCodes.tripCity(city).takeUnless { city=="0000" }.orEmpty()
        val byAcquirer=acquirerCity(raw1E)?.takeUnless { it==city } ?: return label
        val other=if(byAcquirer=="0344")"香港" else TransitCodes.tripCity(byAcquirer)
        if(label.isNotBlank() && other.isNotBlank() && other!=label) return "$label；收单机构对应$other"
        return label
    }
    private val busIssuerRegion = Regex("[0-9]{4}")
    private val busRaw = Regex("[0-9A-F]+")
    private val engineeringLineName = Regex("(?:[A-Z]+[0-9]+[A-Z]?|[0-9]+[A-Z])")
    private fun namedBusRoute(city:String,text:String):String? {
        val rows=namedBus[city] ?: return null
        if(!busRaw.matches(text))return null
        val name=rows.entries.firstOrNull { (pattern,_) ->
            text.length>=pattern.length && pattern.indices.all { i->pattern[i]=='?' || pattern[i]==text[i] }
        }?.value ?: return null
        return if(name.all(Char::isDigit) || engineeringLineName.matches(name)) name+"路" else name
    }
    private val logos by lazy {
        Gson().fromJson<Map<String,String>>(DataStore.assetText("trip-logos.json"),object:TypeToken<Map<String,String>>(){}.type)
    }
    private val brands by lazy { tables("trip-brands") }
    const val CHENZHOU_BUS="BUS5630_6"
    private val chenzhouRoute=Regex("6[0-9]{3}")
    internal fun chenzhouBus(city:String,text:String):String? =
        text.take(4).takeIf { city=="5630" && chenzhouRoute.matches(it) }
            ?.drop(1)?.toIntOrNull()?.let { "${it}路" }

    data class Brand(val logo:String,val label:String,val color:String,val blendWhite:Boolean=false)
    fun issuerBrand(name:String):Brand? {
        val entry=brands.entries.singleOrNull { it.value["label"]==name } ?: return null
        val mark=logos[entry.key] ?: return null
        return Brand(mark,name,entry.value.getValue("color"))
    }
    fun brand(p:TripPoint,mode:Int):Brand? {
        val key=when {
            p.jinhuaBrt -> "BRT3380"
            p.brt -> if(p.code=="3930") "BRT3930" else return null
            p.code=="2900" && p.route=="磁浮线" && mode in listOf(1,10,13) -> "MAGLEV2900"
            p.code=="3350" && p.route=="杭海城际" && mode in listOf(1,10,13) -> "3350"
            mode==2 -> p.busBrandKey ?: "B"+p.code
            mode in listOf(1,13) && !Regex("城际|市域|副中心|铁路|磁浮|机场联络线|有轨电车|BRT").containsMatchIn(p.route) -> p.code
            else -> return null
        }
        val mark=logos[key] ?: return null
        val info=brands[key] ?: return null
        return Brand(mark,info.getValue("label"),info.getValue("color"),key==CHENZHOU_BUS)
    }
    fun logo(p:TripPoint,mode:Int):String? = brand(p,mode)?.logo
    fun color(city:String,line:String,mode:Int)=rules["colors"]?.get((if(mode==2)"B" else "")+city+"/"+line)
    // Trip Reader 1.7.17 Xuzhou: the route field carries the operator marker
    // at positions 9–12. A full record with an unknown marker is not a route.
    internal fun xuzhouBus(text:String):String? {
        if(text.length<12)return null  // Older/short records lack the discriminator.
        val marker=text.substring(8,12)
        if(marker=="0060" || marker=="0100") {
            val n=text.substring(if(marker=="0060") 1 else 0,4).toIntOrNull() ?: return ""
            return if(n==0) "" else (if(marker=="0060") "沛县" else "邳州")+"${n}路"
        }
        if(marker !in "0001".."0009")return ""
        return when(val n=text.take(4).toIntOrNull() ?: 0) {
            1003 -> "3附"
            in 401..403 -> "游${n%10}路"
            in 404..499 -> "${n%100}附"
            in 501..599 -> "${n%100}支"
            in 711..799 -> "${n%100}快"
            in 1..999 -> "${n}路"
            else -> ""
        }
    }
    private fun bengbuBus(text:String):String {
        val code=text.take(4).takeIf { it.length==4 }?.drop(1)?.trimStart('0') ?: return ""
        if(code=="300") {
            val sub=text.getOrNull(9)?.takeIf { it.isDigit() } ?: return ""
            return if(text.getOrNull(8)=='0') "怀远${sub}路" else ""
        }
        if(code.isNotEmpty())return code.takeIf { it.all(Char::isDigit) }?.plus("路").orEmpty()
        return text.takeIf { it.length>=8 }?.substring(4,8)?.toIntOrNull()?.takeIf { it>0 }?.let { "${it}路" }.orEmpty()
    }
    private fun kunshanBus(text:String):String {
        if(text.length<12)return ""
        val offset=if(text.substring(4,12)=="00003052")0 else 2
        val n=text.substring(offset,offset+4).toIntOrNull() ?: return ""
        return when(n) {
            401->"C1路"; 444->"C2路"; 701->"T1路"; 2101->"210a路"
            in 1..999->"${n}路"
            in 3201..3209->"微巴${n%10}号线"
            in 3501..3599->"W${n%1000}路"
            3906->"示范区6"; in 5001..5010->"C${n%100}路"; 9001->"1区间"
            else->""
        }
    }
    private fun jurongBus(text:String,marker:String):String {
        val n=text.take(4).toIntOrNull() ?: return ""
        return if(marker=="0010") when(n) {
            6732->"句容西站–句容客运中心"; 9730->"拥军线"; 9731->"拥军2线"
            in 701..720, in 9701..9720->"${n%100}路"
            in 1..999->"${n}路"
            in 9001..9999->"${n%1000}路"
            else->""
        } else when(n) {
            9100->"城乡公交"
            in 1..999, in 9001..9999->"${n%1000}路"
            else->"城乡公交"
        }
    }
    // Trip Reader 1.7.17: Beijing's hexadecimal route number is qualified by its operator marker.
    // These exact exceptions apply only to operator 0001, never to another city's same number.
    private val beijingFixed = mapOf(
        11001 to "雄安高铁巴士1线", 11002 to "雄安高铁巴士2线", 11052 to "雄安高铁巴士2线旅游专线",
        13501 to "朝阳文旅公交专线", 13502 to "朝阳文旅公交专线区间", 28101 to "S101路",
        37100 to "凤河营通勤班车", 37833 to "通勤朱家坟", 37844 to "通勤礼贤",
        37848 to "通勤海子角", 37890 to "通勤苹果园", 37917 to "通勤东湖港",
        37918 to "通勤关上", 37951 to "通勤石花洞", 37955 to "通勤东方太阳城",
        37969 to "通勤向阳", 38021 to "快速直达专线139", 38025 to "快速直达专线25",
        38052 to "快速直达专线52", 38061 to "快速直达专线61", 38081 to "快速直达专线81",
        38103 to "快速直达专线21", 38104 to "快速直达专线36", 38120 to "快速直达专线141",
        38153 to "快速直达专线153", 38157 to "快速直达专线157", 38159 to "快速直达专线213",
        38160 to "快速直达专线160", 38161 to "快速直达专线161", 38163 to "快速直达专线163",
        38165 to "快速直达专线165", 38183 to "快速直达专线183", 38202 to "快速直达专线22",
        38203 to "快速直达专线23", 38207 to "快速直达专线207", 38210 to "快速直达专线91",
        38211 to "快速直达专线211", 38213 to "快速直达专线109", 38215 to "快速直达专线215",
        38302 to "快速直达专线24", 38305 to "快速直达专线45", 38310 to "快速直达专线97",
        38315 to "快速直达专线120", 38318 to "快速直达专线131", 38325 to "快速直达专线145",
        38326 to "快速直达专线146", 38329 to "快速直达专线181", 38330 to "快速直达专线182",
        38403 to "快速直达专线26", 38404 to "快速直达专线39", 38412 to "快速直达专线178",
        38413 to "快速直达专线179", 38503 to "快速直达专线15", 38706 to "快速直达专线54",
        38806 to "快速直达专线58", 38807 to "快速直达专线59", 38903 to "快速直达专线35",
        38907 to "快速直达专线94", 38908 to "儿研所专线", 38911 to "北京后花园临线",
        38921 to "快速直达专线201", 38923 to "快速直达专线203", 40001 to "燕郊专线",
        40113 to "集体出行3", 40121 to "北京密码通勤班车", 40122 to "高家坡班车",
        40404 to "北京朝阳站地铁摆渡车", 40405 to "北京丰台站夜间摆渡车", 40406 to "副中心三大建筑摆渡车",
        40903 to "北京妇产医院东院专线", 40904 to "少年宫专线"
    )
    private val beijingOperatorPrefix = mapOf("002E" to "平", "0027" to "通", "0021" to "昌",
        "0014" to "运通", "0012" to "T")
    private val beijingGroupPrefix = mapOf(21 to "C", 22 to "F", 23 to "X",
        24 to "专", 29 to "T", 31 to "房",
        32 to "Y", 33 to "M", 34 to "H",
        42 to "临", 43 to "特", 62 to "夜")

    private fun beijingBus(text:String):String? {
        if(text.length<12 || !busRaw.matches(text))return null
        val n=text.take(4).toInt(16)
        if(n==0 || n==0xFFFF)return ""
        val number=n%1000
        val group=n/1000
        val mark=text.substring(8,12)
        beijingOperatorPrefix[mark]?.let { return it+number+"路" }
        return when(mark) {
            "002F" -> if(n==53090)"平谷–三河" else "郊${number}路"
            "002D" -> when(n) {
                71 -> "空港10路"; 72 -> "空港15路"; 74 -> "空港11路"
                75 -> "空港5路区间"; 83 -> "空港3路区间"
                in 61..99 -> "空港${n-60}路"
                else -> ""
            }
            "002C" -> when(n) {
                21012 -> "顺42路"; 22074 -> "国门智慧城专线"; 57566 -> "顺73路"
                else -> "顺${number}路"
            }
            "0023","0024" -> when(number) {
                1,2 -> "兴航城${number}路"; 36 -> "兴环一线"; 60 -> "兴西环线"
                330 -> "兴环二线"; 680 -> "兴68路"; 720 -> "兴72路内"; 721 -> "兴72路外"
                else -> "兴${number}路"
            }
            "001F","0020" -> (if(number in 1..79)"密" else "郊")+number+"路"
            "0013" -> if(group==24)"专${number}路" else ""
            "0001" -> {
                if(group in setOf(30,50) || group==0)return if(number>0)"${number}路" else ""
                beijingFixed[n]?.let { return it }
                beijingGroupPrefix[group]?.let { return it+number+"路" }
                when(group) {
                    2 -> "${number}路区间"
                    12 -> "通医专线"+number
                    13 -> "通游专线"+number
                    37 -> "${number}通勤快车"
                    38 -> "快速直达专线"
                    51 -> "${number}路内"
                    52 -> "${number}路外"
                    55 -> "特${number}路内"
                    56 -> "特${number}路外"
                    57 -> "${number}路快内"
                    58 -> "${number}路快外"
                    60 -> "${number}路快"
                    else -> ""
                }
            }
            else -> null // Preserve existing dictionary/fallback for layouts not proven to be this operator.
        }
    }

    // 4520 has decimal 4/6-digit layouts and a hexadecimal fallback for non-decimal fields.
    private fun qingdaoBus(text:String):String {
        val first=text.take(4)
        if(first.length!=4 || !busRaw.matches(text) || first=="FFFF")return ""
        val decimal=first.toIntOrNull()
        val n=if(decimal==null)first.toInt(16)
            else if(text.length>=10 && text.substring(4,6)!="00" && text.substring(6,10)=="0000")
                text.take(6).toIntOrNull() ?: return ""
            else decimal
        return when(n) {
            0 -> ""; 180 -> "隧道6"; 181 -> "隧道1"; 899 -> "青西快线"
            7111 -> "临1"; 7113 -> "临3"; 880889 -> "理工大学校园专线"
            else -> "${n}路"
        }
    }

    // 3050's decoder uses a separate auxiliary field. Treating 3052 as a city override
    // would incorrectly apply the independently defined Kunshan decoder to this layout.
    private fun suzhouBus(text:String,routingArea:String):String? {
        if(text.length<12 || !busRaw.matches(text))return null
        if(text.startsWith("0024C9"))return "半岛旅游线"
        if(routingArea!="3052" && text.startsWith("004"))return null  // Wujiang dictionaries read chars 5–8.
        val start=if(routingArea=="3052")0 else if(routingArea.isNotEmpty())2 else return null
        val n=text.substring(start,start+4).toIntOrNull() ?: return null
        if(n<=0)return ""
        if(n in 9801..9809)return "夜专${n%100}路"
        if(n==9002)return "9002/夜专2"
        if(n==6802)return "2路"
        if(n==6501)return "6501路"
        return when(text.substring(0,start)){
            "01" -> when(n){
                in 1001..1009->"假日${n%10}路"
                2001->"购物1路"
                3003->"穹窿山光福专线"
                5301->"通学4路";5401->"通学15路";5402->"通学16路";5403->"通学17路";5501->"通学1路";5502->"通学18路"
                in 1..9999->"游${n}路"
                else->null
            }
            "02" -> "快${n}路"
            "08" -> "夜${n}路"
            "00","09","" -> "${n}路"
            else -> if(n>0 && start==2)"${n}路" else null
        }
    }

    private data class RegionalBusLayout(
        val f:List<Int>,val secondWhenZero:List<Int>?=null,val when0000:List<Int>?=null,
        val before:List<String>?=null,val fallback:List<String>?=null,
        val exact:Map<String,String>?=null,val ranges:List<List<String>>?=null)
    private val regionalBus by lazy {
        Gson().fromJson<Map<String,RegionalBusLayout>>(DataStore.assetText("trip-regional-bus.json"),
            object:TypeToken<Map<String,RegionalBusLayout>>(){}.type)
    }
    // Existing exact dictionaries stay authoritative. Return null for conditions not covered
    // by this compatibility table; return empty only for a proven no-route case.
    private fun regionalBus(city:String,text:String,stamp:String):String? {
        val r=regionalBus[city] ?: return null
        if(!busRaw.matches(text))return null
        fun read(f:List<Int>):Int? {
            val (start,end,radix)=f
            if(text.length<end)return null
            val field=text.substring(start,end)
            if(field.all { it=='F' })return null
            return field.toIntOrNull(radix)
        }
        fun route(n:Int)=if(n<=0) "" else "${n}路"
        fun calc(mode:String,n:Int,m:Int)=when(mode){
            "zero"->0; "mod"->n%m; "offsetmod"->(0x20000+n)%m; "plusmod"->n%m+100; "divide"->n/m;else->n
        }
        val marker=text.drop(8).take(4)
        val middle=text.drop(4).take(4)
        if(city=="2640" && text.length>=8){
            val base=when(middle){"0001"->16;"0000"->if(stamp.isEmpty())return null else if(stamp<"20220101080000")10 else 16;else->null}
            return route(if(base==null)read(r.f) ?: 0 else read(listOf(0,4,base)) ?: 0)
        }
        val selector=if(middle=="0000")r.when0000 ?: r.f else r.f
        var n=read(selector)
        if(n==0)r.secondWhenZero?.let { n=read(it) }
        val raw=n ?: return null
        var v=raw
        r.before?.let { v=calc(it[0],v,it[1].toInt()) }
        when(city){
            "1121" -> {
                if(text.length<12)return null
                if(marker!="0004")return route(v%1000)
                return when(v){
                    748->"大沙河专线"
                    in 7401..7408->"宝${v%100+1}路"
                    in 7409..7414->"蓟${v%100-8}路"
                    8001->"观光1路";8002->"观光2路";8203->"观光3路"
                    8101->"快速1路";8102->"快速2路";else->route(v%1000)
                }
            }
            "1340" -> if(text.length>=11 && text.substring(8,11)=="900"){
                if(v in 2..6)return "雄县${v+100}路"
                if(v==113)return "雄县201路"
                if(v==115)return "602路"
                return route(v)
            }
            "1210" -> if(read(r.f)==0 && v>0)return route(v)
            "1750" -> if(v>1000 && v/100 !in listOf(99,70,71)) {
                if(v%100==1)return route(v/100)
                if(v%100==2)return "${v/100}支"
            }
            "2330" -> if(v in 1..5)return "${v}环" else if(v in 10..9990)return if(v%10==0)route(v/10) else ""
            "3010" -> if(text.length>=12) {
                if(marker=="0013")return "高淳公交"
                if(marker=="0098")return if(v==5001 || v==9001)"中山陵旅游专线" else ""
                if(marker=="0018" && v in 9001..9999)return "镇江${v%1000}路"
                if(marker=="0011" || marker=="0005") when(v){
                    in 6001..6999->if(marker=="0011")return "Y${v%1000}路"
                    in 7001..7999->return "G${v%1000}路"
                    in 8001..8999->return "D${v%1000}路"
                    in 9001..9999->return route(v%1000)
                }
                if(marker in setOf("0001","0006","0012","0021","0022","0023","0024"))return when(v){
                    315->"仪征青东线"
                    in 1..999->"仪征${v}路"
                    in 6001..6999->"Y${v%1000}路"
                    in 7001..7999->"K${v%1000}路"
                    in 8001..8999->"D${v%1000}路"
                    in 5001..5999, in 9001..9999->route(v%1000)
                    else->""
                }
            }
            "3120" -> if(marker.length==4) {
                val zone=marker[2]
                if(zone=='7')return if(v in 7001..7099)"仪征K${v%100}路" else "仪征公交"
                if(zone=='8')return when(v) {
                    511->"高邮K21路";880->"送桥/郭集专线";890->"邮扬新干线"
                    in 10..9999->"高邮${v/10}路";else->""
                }
                if(zone in "0123"){
                    if(v in 460..480 && v%10==0)return "游${49-v/10}路"
                    when(v){
                        944->return "扬镇旅游专线";1070->return "107 / K7";1150->return "115 / K5"
                        6120->return "612 / K12";9160->return "大学城专线";9210->return "世园会专线"
                        9710->return "古城微巴1号线";9720->return "古城微巴2号线"
                        9880->return "K1路";9890->return "K2路";9900->return "K3路"
                    }
                }
                if(zone in "012349" && v>=10) {
                    val prefix=when(zone){'4'->"江都";'9'->"宝应";else->""}
                    return when(v%10){0->prefix+route(v/10);1->prefix+route(v/10)+"晚";2->prefix+route(v/10)+"区间";else->""}
                }
            }
            "3370" -> if(marker.length==4){
                if(marker!="0000")return route(read(listOf(0,4,10)) ?: 0)
                return when(v){
                    in 19020..19023->"袍江灵活公交"
                    19024->"地铁1号线支线接驳专线"
                    900271->"微0001";900277->"越城灵活公交/微0002"
                    else->route(v%10000)
                }
            }
            "6140" -> if(text.length>=8 && text.substring(2,8)=="000000" && text.take(2)!="00"){
                val n2=read(listOf(0,2,16))
                if(n2!=null && text.take(2) !in setOf("0A","15","40","41","42","43","45","46","47","48","49","4A","55","9A","BD","BE","BF","F5","F6","F7","F9","FA","FB","FC","FD","FF"))return route(n2)
            }
            "5850" -> if(text.length>=4 && text.substring(2,4)=="01" && text[1]=='F'){
                return when(val c=text[0]){'0'->"K10路";'1'->"K1/K11";in '2'..'9'->"K${c}路";else->null}
            }
            "3020" -> if(v in 2001..2999)return if(v==2661)"宜兴266溧阳高铁站" else "宜兴${v/10}-${v%10}"
            "3320" -> if(text.length>=4){
                if(text.startsWith("09201")||text.startsWith("09202"))return null
                if(v==498)return "定制8号线"
                if(v==0)return ""
                val suffix=text[3]
                return if(suffix=='0')route(v) else if(suffix.isDigit())"${v}-${suffix}路" else null
            }
            "3750" -> if(middle=="0001")return if(v>0)"全椒${v}路" else ""
        }
        r.exact?.get(v.toString())?.let { return it }
        val range=r.ranges?.firstOrNull { v in it[0].toInt()..it[1].toInt() }
        if(range!=null)return range[2]+(if(range[3]=="zero")"" else calc(range[3],v,range[4].toInt()).toString())+range[5]
        return r.fallback?.let { route(calc(it[0],v,it[1].toInt())) }
            ?: if(city in setOf("1710","2280","4220","4330","4930"))route(v) else null
    }

    fun bus(city:String,text:String,terminal:String,stamp:String="",routingArea:String=""):String {
        if(city=="3030") xuzhouBus(text)?.let { return it }
        chenzhouBus(city,text)?.let { return it }
        if(city=="5840") {
            // Shenzhen bus only: numeric line wins; old terminal associations are a historical fallback.
            val n=text.take(4).takeIf { it.length==4 && busRaw.matches(it) && it!="FFFF" }?.toInt(16)
            if(n!=null && n>=10 && n%10!=0)return "${n/10}路"
            val beforeCutover=stamp.matches(Regex("(19|20|21)[0-9]{6}([01][0-9]|2[0-3])[0-5][0-9][0-5][0-9]")) &&
                stamp<"20250101040000" && '-' in walletDates(stamp,0,0).issue
            val hit=if(beforeCutover)devices["sz"]?.get(terminal.takeLast(8)) else null
            return hit.orEmpty()
        }
        rules["rawBus"]?.get(city+"/"+text.take(4))?.let { return it }
        namedBusRoute(city,text)?.let { return it }
        if(city=="1000")beijingBus(text)?.let { return it }
        if(city=="4520")return qingdaoBus(text)
        if(city=="3050")suzhouBus(text,routingArea)?.let { return it }
        regionalBus(city,text,stamp)?.let { return it }
        if(city=="3630")return bengbuBus(text)
        if(city=="3052")return kunshanBus(text)
        if(city=="3142" && text.length>=12) {
            val marker=text.substring(8,12)
            if(marker=="0010" || marker=="0019")return jurongBus(text,marker)
        }
        if(city=="8710") {
            if(text.startsWith("B001"))return "BRT"
            val n=text.takeIf { it.length>=4 }?.substring(1,4)?.toIntOrNull()
            if(n!=null && n in 901..909)return "游"+(n%100)+"路"
        }
        if(city=="6110" && text.length>=8) {
            val special=when(text.substring(3,8)) {
                "68004" -> "BK4"
                "26002" -> "城环2"
                "26001" -> "城环1"
                else -> null
            }
            if(special!=null)return special
            for(offset in listOf(0,4)) when(text.substring(offset,offset+4)) {
                "8801" -> return "BRT 1"
                "8802" -> return "BRT 2"
            }
        }
        if(city=="5130") {
            if(text.length<6)return ""
            val offset=if(text.substring(2,6)=="0000")0 else 2
            val n=text.substring(offset,offset+2).toIntOrNull(16)?.takeIf { it!=0 } ?: return ""
            return when(n){112->"Z1";113->"Z2";114->"Z3";else->n.toString()+"路"}
        }
        if(city=="8510") {
            if(text.length<12)return ""
            val marked=text.substring(8,12)=="8510"
            val n=text.take(4).toIntOrNull(if(marked)10 else 16)?.takeIf { it!=0 } ?: return ""
            return when(n){602->"游2";603->"K1";604->"K2";605->"K3";606->"K4";2001->"T2";else->n.toString()+"路"}
        }
        rules["busTrim"]?.get(city)?.split(",")?.map { it.toInt() }?.let { (guardFrom,need,from,to) ->
            if(text.length<need || (guardFrom!=0 && text[guardFrom-1]!='0'))return ""
            val raw=text.substring(from-1,to).trimStart('0')
            if(raw.isEmpty() || raw.all { it=='F' }) return ""
            return raw+(if(raw.all(Char::isDigit)) "路" else "")
        }
        val spec=rules["bus"]?.get(city)?.split(",")?.map { it.toInt() } ?: return ""
        val (base,start,end)=spec
        if(text.length<end)return ""
        val code=text.substring(start-1,end)
        if(code.all { it=='F' })return ""
        val n=code.toIntOrNull(base) ?: return ""
        if(n==0 || (city=="3163" && n<100))return ""
        if(city=="2900"){
            // Historical switch at 04:00 local; a missing timestamp keeps the dictionary fallback.
            if(n==1)return "01路"
            if(stamp.matches(Regex("[0-9]{14}"))) {
                if(n==835 && stamp>="20191026040000")return "71 T2"
                if(n==3719 && stamp>="20190810040000")return "浦东73路"
            }
            rules["sh"]?.get(n.toString())?.let { return it }
        }
        // Trip Reader 1.7.17: Jinhua reads BCD digits 2–4; these ranges use the last digit.
        if(city=="3380") when(n) {
            in 81..85 -> return "B"+(n%10)+"路"
            in 601..609 -> return "Y"+(n%10)+"路"
        }
        if(city=="1000" && n>=1000)return ""
        return rules["special"]?.get("$city/$n") ?: n.toString()+"路"
    }
    // Trip Reader a0.o: these tables are keyed by the city and the actual PSAM,
    // never by the suffix of the route field. Normalize only the defined zero-padded layout.
    private val cityTerminalStops by lazy {
        Gson().fromJson<Map<String,Map<String,List<String>>>>(DataStore.assetText("trip-city-terminal-stops.json"),
            object:TypeToken<Map<String,Map<String,List<String>>>>(){}.type)
    }
    fun cityTerminalStop(city:String,mode:Int,terminal:String):Pair<String,String>? {
        val eligible=when(city){"1610"->mode in listOf(1,13);"3010"->mode==2;"6510"->mode in listOf(1,2,13);else->false}
        if(!eligible)return null
        val key=when {
            terminal.length==12->terminal
            terminal.length==16 && terminal.startsWith("0000")->terminal.drop(4)
            else->return null
        }
        return cityTerminalStops[city]?.get(key)?.let { it[0] to it[1] }
    }

    fun station(city:String,terminal:String):String? {
        val key=terminal.takeLast(12)
        if(key.length!=12)return null
        val area=devices["area"]?.get(key) ?: devices["area"]?.get(key.take(10))
        if(area!=null && area.substringBefore('/')!=city)return null
        return devices["stop"]?.get(key)?.let { city+it }
    }
    fun extra(city:String,text:String)=if(city=="6510") rules["extra"]?.get(text.take(12)) else null
    private val hangzhouIssuerTerminals=mapOf(
        "000000032407" to "城南服务厅自助机", "000000032408" to "城南服务厅自助机",
        "000000032556" to "城南服务厅自助机", "000000032557" to "城南服务厅自助机",
        "000000002010" to "城南服务厅窗口", "000000002896" to "德清公共自行车"
    )
    private val issuerTerminalPattern=Regex("0[0-9A-Fa-f]{11}")
    fun issuerTerminalLocation(issuerName:String,terminal:String):String? {
        if(issuerName.isBlank() || !issuerTerminalPattern.matches(terminal) || terminal.all { it=='0' })return null
        return (if(issuerName=="杭州市民卡")hangzhouIssuerTerminals[terminal] else null) ?: "发卡机构自有终端"
    }
    fun channel(terminal:String,credit:Boolean)=rules[if(credit)"charge" else "intercity"]?.get(terminal)
    private fun amount(s:String)=if(s=="FFFFFFFF") "未核实" else money(s.toLong(16),"")
    private val walletTypes=mapOf("02" to "圈存","03" to "圈提","06" to "消费","07" to "修改透支限额","09" to "复合消费")
    fun paymentName(code:String)=walletTypes[code].orEmpty()
    private fun annotated(code:String,value:String)=if(value.isBlank())code else "$code($value)"
    private fun formatStamp(stamp:String):String {
        if(!stamp.matches(Regex("[0-9]{8}([01][0-9]|2[0-3])[0-5][0-9][0-5][0-9]")))return stamp
        val date=walletDates(stamp,0,0).issue
        return annotated(stamp,if('-' in date)date+" "+stamp.drop(8).chunked(2).joinToString(":") else "")
    }
    private fun terminalName(raw:String,point:TripPoint?=null):String {
        val key=when {
            raw.length==12 -> raw
            raw.length==16 && raw.startsWith("0000") -> raw.drop(4)
            else -> return ""
        }
        if(point?.jinhuaBrt==true)return point.station
        val area=devices["area"]?.get(key)?.substringBefore('/')
        val city=point?.code?.takeIf { it.isNotBlank() && it!="0000" } ?: area ?: return ""
        if(area!=null && city!=area)return ""
        return devices["stop"]?.get(key)?.let { TripRecords.exactStation(city+it) }.orEmpty()
    }
    fun raw18(s:String):String {
        val code=s.part(9,10);val terminal=s.part(10,16);val limit=s.part(2,5);val value=s.part(5,9)
        return listOf("SFI 0x18  交易类型 "+annotated(code,paymentName(code))+"  # "+s.take(4).toInt(16),
            "终端号 "+annotated(terminal,terminalName(terminal)),"时间戳 "+formatStamp(s.part(16,23)),
            "交易金额 "+amount(value)+" ($value)","透支限额 "+if(limit=="FFFFFF")limit else amount(limit)+" ($limit)").joinToString("\n")
    }
    fun raw1E(s:String,balance:String,mode:Int,point:TripPoint):String {
        val type=s.take(2);val aux=s.part(9,10);val terminal=s.part(1,9);val city=s.part(32,34);val value=s.part(17,21)
        val action=when(type){
            "01","02","03","04" -> point.role.takeIf { it in setOf("进站","出站","上车","下车") }
                ?: if(type=="01" || type=="03") "进站" else "出站"
            "05","06" -> "单次消费"
            "07","08" -> "补票"
            "09","0A" -> "充值"
            else -> ""
        }
        val place=listOf(point.route.takeUnless { it.startsWith("线路码 ") }.orEmpty(),
            point.station.takeUnless { it.startsWith("站点码 ") }.orEmpty()).filter(String::isNotBlank).joinToString(" · ")
        return listOf("SFI 0x1E  交易类型 "+annotated(type,action)+"  辅助类型 "+annotated(aux,TripRecords.modeName(mode)),
            "终端号 "+annotated(terminal,terminalName(terminal,point)),"时间戳 "+formatStamp(s.part(25,32)),
            "线路和站点 "+annotated(s.part(10,17),place),"交易金额 "+amount(value)+" ($value)",
            "余额 "+balance.removePrefix("¥")+" ("+s.part(21,25)+")",
            "城市 "+annotated(city,transactionCityNote(s,city,point))+
                "  收单机构 "+s.part(34,42),
            "预留字段 "+s.part(42,48)).joinToString("\n")
    }
    fun processIndex(s:String):Int = if(s.startsWith("27"))s.part(1,2).toIntOrNull(16) ?: 0 else 0
    private fun value1A(label:String,value:String,n:Int,points:List<TripPoint>):String {
        if(("金额" in label || "余额" in label) && value.length==8) return amount(value)+" ($value)"
        val endpoint=when {
            label.startsWith("进闸") || label.startsWith("上车") -> points.firstOrNull { it.role in listOf("进站","上车") }
            label.startsWith("出闸") || label.startsWith("下车") -> points.firstOrNull { it.role in listOf("出站","下车") }
            else -> null
        }
        val decoded=when {
            label=="记录长度" -> value.toIntOrNull(16)?.let { "$it 字节" }.orEmpty()
            label=="记录ID标识" -> mapOf("2701" to "城市轨道交通","2702" to "公共汽电车","270D" to "优惠记录")[value].orEmpty()
            label=="交易状态" && n in listOf(1,2,10,14) -> when(value){
                "00" -> "初始状态"
                "01" -> if(n==2) "已上车" else "已进站"
                "02" -> if(n==2) "已下车" else "已出站"
                else -> ""
            }
            label=="应用有效标识" && value=="01" -> "有效"
            label=="互联互通交易标识" -> when(value) { "01" -> "分段扣费/复合消费"; "02" -> "预授权消费"; else -> "" }
            label=="应用锁定标志" -> when(value) { "00"->"未锁定"; "01"->"已锁定"; else->"" }
            label.endsWith("城市代码") && value!="0000" -> TransitCodes.tripCity(value)
            label.endsWith("站点") -> endpoint?.station?.takeUnless { it.startsWith("站点码 ") }.orEmpty()
            label.endsWith("线路号") -> endpoint?.route?.takeUnless { it.startsWith("线路码 ") }.orEmpty()
            label.endsWith("时间") && value.matches(Regex("[0-9]{8}(?:[0-9]{6})?")) -> {
                val date=walletDates(value,0,0).issue
                if('-' !in date) "" else if(value.length==8) date else {
                    val t=value.drop(8)
                    if(t.matches(Regex("([01][0-9]|2[0-3])[0-5][0-9][0-5][0-9]"))) date+" "+t.chunked(2).joinToString(":") else ""
                }
            }
            else -> ""
        }
        return if(decoded.isEmpty()) value else "$value($decoded)"
    }
    fun raw1A(s:String,n:Int,points:List<TripPoint> = emptyList()):String {
        val lines=mutableListOf("SFI 0x1A  # $n")
        var cursor=0
        for(field in rules["formats"]?.get(n.toString())?.split(",").orEmpty()){
            val f=field.split(":")
            val label=f[0];val start=f[1].toInt();val end=f[2].toInt()
            if(end*2>s.length)break
            if(start>cursor)lines.add("预留字段 "+s.part(cursor,start))
            val value=s.part(start,end)
            lines.add(label+" "+value1A(label,value,n,points))
            cursor=end
        }
        if(cursor*2<s.length)lines.add("剩余字段 "+s.drop(cursor*2))
        return lines.joinToString("\n")
    }
    fun offers(process:List<String>,journeys:List<Journey>):List<Offer> {
        val result=mutableListOf<Offer>()
        for((city,policy) in rules["policies"].orEmpty()){
            val applies=journeys.any { j-> j.mode in listOf(1,13) && j.points.any { pt->
                pt.code==city && (city!="2900" || (j.stamp>="20261201" && "磁浮" !in pt.route && "金山铁路" !in pt.route))
            } }
            if(applies)result.add(Offer(policy.substringBefore('|')+" · 月度累计优惠",policy.substringAfter('|')))
        }
        for(s in process){
            if(processIndex(s)!=13 || s.length!=60 || !s.drop(12).valid())continue
            val dates=walletDates(s,7,11)
            val count=s.part(15,16)
            val body="有效期 "+dates.issue+" 至 "+dates.expiry+(if(count=="FF")"" else "\n优惠计次 "+count.toInt(16)+" 次")
            result.add(Offer("卡内优惠 · 类型 "+s.part(6,7),body,raw1A(s,13)))
        }
        return result
    }
}
