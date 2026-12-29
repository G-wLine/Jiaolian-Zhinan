package com.example.jiaolian

/** The site's slash-separated record format. Missing fields stay empty. */
internal object TripExport {
    fun card(name:String)=name.substringBefore('-').substringBefore('－').trim()
    private fun lineName(line:String)=line.trim().let {
        if(it.endsWith("铁路"))it else it.replace(Regex("(?:号线|线|路)$"),"").trim()
    }
    fun place(station:String,line:String):String = when {
        station.isBlank() -> line
        line.isBlank() || station==line -> station
        else -> "$station(${lineName(line)})"
    }

    fun stationParts(station:String):Pair<String,String> {
        val parts=station.split('/').map(String::trim).filter(String::isNotEmpty)
        return (parts.firstOrNull().orEmpty()) to parts.drop(1).joinToString(" ")
    }
    private val jinhuaVendingPlaces=mapOf("413106115838" to "8CFCA0271249888")

    fun recordPlace(station:String,line:String,jinhuaVending:Boolean=false,terminal:String="")=
        if(jinhuaVending) jinhuaVendingPlaces[terminalNumber(terminal)].orEmpty() else place(stationParts(station).first,line.takeUnless { it.trim()=="自动售货机" }.orEmpty())

    fun recordRemark(station:String,note:String,jinhuaVending:Boolean=false):String {
        val suffix=if(jinhuaVending) station.trim().replace('/', ',') else stationParts(station).second
        return listOf(suffix,note.trim()).filter(String::isNotEmpty).distinct().joinToString("；")
    }

    private val nonFareActions=setOf("充值","圈存","圈提","其他","新卡发行","修改透支限额")
    private val paidActions=setOf("进站","上车","出站","下车","消费","单次消费","复合消费","行程")
    private val ruleLabels=Regex("^(基准价|0元|有条件0元|可出闸|(?:同本地)?优惠[0-9]+|扣费异常[0-9]+|[0-9]+(?:[.][0-9]+)?折)$")

    // Public record terminology. Operator-specific numbered discounts are not universal rules.
    data class FareGroup(val label:String,val values:List<String>)
    private val observedFareGroups=listOf(
        FareGroup("原价与折扣",listOf("基准价","6折","6.4折","8折","8.5折","9折","9.5折")),
        FareGroup("进出场",listOf("可入闸","可上车","可出闸")),
        FareGroup("零元结算",listOf("有条件0元","0元")),
        FareGroup("终端处理",listOf("可处理","可核准")),
        FareGroup("优惠编号",listOf("同本地优惠1","同本地优惠2","同本地优惠3","优惠1","优惠2","优惠3","优惠100","优惠101","优惠103")),
        FareGroup("未成功",listOf("不可用","不可入闸","不可出闸","不可上车","不可处理"))
    )
    fun fareGroups(recommended:String):List<FareGroup> {
        val value=recommended.trim()
        val index=observedFareGroups.indexOfFirst { value in it.values }.let { exact ->
            if(exact>=0)exact
            else if(!ruleLabels.matches(value)) -1
            else if(value.endsWith("折")) 0
            else if("优惠" in value || "扣费异常" in value) 4
            else -1
        }
        if(index<0)return observedFareGroups
        val group=observedFareGroups[index]
        return listOf(group.copy(values=(listOf(value)+group.values).distinct()))+
            observedFareGroups.filterIndexed { i,_->i!=index }
    }
    fun fareGroups(recommended:String,system:String,city:String=""):List<FareGroup> {
        val pinned=TripFarePrefill.options(city,system).ifEmpty { TripExportUsageDefaults.options(system) }
        val fallback=fareGroups(recommended)
        if(pinned.isEmpty())return fallback
        val pinnedSet=pinned.toSet()
        return listOf(FareGroup("表内默认值",pinned))+fallback.mapNotNull { group ->
            group.values.filterNot { it in pinnedSet }.takeIf { it.isNotEmpty() }?.let { group.copy(values=it) }
        }
    }
    fun fareOptions(recommended:String)=fareGroups(recommended).flatMap { it.values }
    private fun charge(amount:String)=amount.trim().removePrefix("¥").takeIf { it.matches(Regex("[0-9]+(?:[.][0-9]+)?")) }
        ?.toDoubleOrNull()?.takeIf { it.isFinite() }
    fun approvalEvidence(amount:String,action:String,credit:Boolean=false)=
        !credit && (action=="核准" || (charge(amount)==0.0 && action in paidActions))
    fun fareForSystem(system:String,ordinaryFare:String,approvalEvidence:Boolean):String =
        if(approvalEvidence && system.contains("核准")) "可核准" else ordinaryFare

    fun fare(amount:String,action:String,credit:Boolean=false,entryRecorded:Boolean=false,
             verifiedFareLabel:String=""):String {
        if(credit || action in nonFareActions)return ""
        if(action in setOf("补票","补进站","进站更新","出站更新","补扣费"))return "可处理"
        val charge=charge(amount)
        if((charge==0.0 || (charge==null && entryRecorded)) && action in setOf("进站","上车"))
            return if(action=="上车") "可上车" else "可入闸"
        if(action !in paidActions || charge==null)return ""
        // A rule label must already be verified for this particular transaction, not just its city.
        val known=verifiedFareLabel.trim()
        if(ruleLabels.matches(known) && when(known) {
                "0元","有条件0元" -> charge==0.0
                "可出闸" -> charge==0.0 && action=="出站"
                "基准价" -> charge>0
                else -> !known.endsWith("折") || charge>0
            })return known
        if(known.isNotBlank())return ""
        // Keep the existing editable fallback for paid records until the agreed fare table is wired in.
        return if(charge>0) "基准价" else "有条件0元"
    }

    data class JourneyEndpoint(val point:TripPoint,val stamp:String,val raw:String,val terminal:String,
                               val amount:String,val role:String,val systemAction:String,val linkedEntry:Boolean,
                               val credit:Boolean,val entryRecorded:Boolean,val approvalEvidence:Boolean)
    fun journeyEndpoints(item:Journey):List<JourneyEndpoint> {
        val primary=item.points.firstOrNull { it.role in setOf("出站","下车","消费","补票","充值") }
            ?: item.points.firstOrNull() ?: return emptyList()
        fun role(p:TripPoint)=when {
            item.action=="补票" -> item.action
            p.brt && p.role=="上车" -> "进站"
            p.brt && p.role=="下车" -> "出站"
            else -> p.role.ifBlank { item.action }
        }
        val primaryRole=role(primary)
        val primaryTerminal=item.walletTerminal.ifBlank { terminal(primary.raw.ifBlank { item.raw }) }
        val first=JourneyEndpoint(primary,item.stamp,item.raw.ifBlank { primary.raw.ifBlank { item.processRaw } },
            primaryTerminal,item.amount,primaryRole,item.action,false,item.credit,
            item.source=="进出记录" && item.points.size==1,
            item.source!="进出记录" && approvalEvidence(item.amount,primaryRole,item.credit))
        if(primary.role !in setOf("出站","下车"))return listOf(first)
        val linked=item.points.filter { it.role in setOf("进站","上车") }
            .map { p->
                // The exit's debit and PSAM must not leak into the entry form.
                val amount=p.recordedAmount.orEmpty()
                val stamp=(p.date+p.time).filter(Char::isDigit).takeIf { it.length==14 }.orEmpty()
                val terminal=terminalNumber(p.recordedTerminal.orEmpty()).ifBlank { terminal(p.raw) }
                JourneyEndpoint(p,stamp,p.raw,terminal,amount,role(p),p.role,true,false,true,
                    approvalEvidence(amount,role(p)))
            }
        return listOf(first)+linked
    }

    fun terminalNumber(value:String):String = value.trim().takeIf { it.matches(Regex("[0-9A-Fa-f]{12}|[0-9A-Fa-f]{16}")) }
        ?.let { if(it.length==16 && it.startsWith("0000"))it.drop(4) else it }
        ?.takeUnless { it.all { c->c=='0' } || it.all { c->c=='F' || c=='f' } }.orEmpty()
    fun ownTerminal(value:String)=terminalNumber(value).startsWith("0")
    fun terminal(raw:String):String = terminalNumber(
        Regex("(?m)^终端号 ([0-9A-Fa-f]{12,16})(?=[( \r\n]|$)").find(raw)?.groupValues?.get(1).orEmpty())

    private val systems:Map<String,Map<String,List<String>>> by lazy {
        com.google.gson.Gson().fromJson<Map<String,Map<String,List<String>>>>(
            DataStore.assetText("trip-tunionfans-systems.json"),
            object:com.google.gson.reflect.TypeToken<Map<String,Map<String,List<String>>>>(){}.type).orEmpty()
    }
    private val choices by lazy {
        val raw=com.google.gson.JsonParser.parseString(DataStore.assetText("trip-tunionfans-choices.json")).asJsonArray
        raw[0].asJsonObject to raw[1].asJsonObject
    }
    fun siteCityCode(city:String):String? = choices.first.get(city)?.asString ?: "3204".takeIf { city=="3042" }
    fun siteOptions(city:String):List<String> {
        val siteCity=siteCityCode(city)
        return siteCity?.let { choices.second.getAsJsonArray(it)?.map { name->name.asString } }
            ?: systems[city]?.get("options").orEmpty()
    }
    const val JINHUA_VENDING_SYSTEM = "金华行互联网流动商业街"

    fun siteSystem(city:String,mode:Int,brt:Boolean,action:String,brand:String,route:String):String {
        val options=siteOptions(city)
        if(hasSpecialUnknown(city,route))return ""
        val specific=if(city=="2900")when {
            "磁浮" in route || "磁悬浮" in route -> "上海磁悬浮"
            "金山铁路" in route -> "上海金山铁路"
            "松江有轨电车" in route -> "上海松江有轨电车"
            "张江有轨电车" in route -> "上海张江有轨电车"
            "临港数轨电车" in route -> "上海临港数轨电车"
            "奉贤BRT" in route -> "上海奉贤BRT"
            else -> ""
        } else if("城际" in route)when(city) { "3320"->"宁波城际铁路"; "3370"->"绍兴城际铁路";else->"" } else ""
        val localBus=if(mode!=2 || brt)null else when(city) {
            "3042"->"金坛公交"; "3043"->"溧阳公交"; "3051"->"太仓公交"
            "3052"->"昆山公交"; "3055"->"常熟公交"; "3056"->"张家港公交"
            "3022"->when {
                brand in options && brand.startsWith("江阴") -> brand
                route.removePrefix("江阴") in setOf("580路","-常州","—常州") -> "江阴公路客运"
                route.removePrefix("江阴") in setOf("128路","501路","502路") -> "江阴城镇公交"
                route.removePrefix("江阴") in setOf("2路","8路","56路","305路") -> "江阴公交"
                else -> ""
            }
            "3023"->when {
                brand in options && brand.startsWith("宜兴") -> brand
                route.removePrefix("宜兴") in setOf("228路","243路") -> "宜兴城乡公交"
                route.removePrefix("宜兴") in setOf("7路","102路","114路") -> "宜兴公交"
                else -> ""
            }
            else->null
        }
        val base=when {
            localBus!=null -> localBus.takeIf { it in options }.orEmpty()
            city=="3052" && mode==1 && "昆山轨道交通" in options -> "昆山轨道交通"
            specific in options -> specific
            city=="3380" && route=="自动售货机" && brand==JINHUA_VENDING_SYSTEM -> JINHUA_VENDING_SYSTEM
            brt -> systems[city]?.get("brt")?.singleOrNull().orEmpty()
            city=="0344" && mode==1 && brand=="港铁" && "香港港鐵" in options -> "香港港鐵"
            brand in options -> brand
            else -> {
                val key=when(mode){1->"rail";2->"bus";3,9->"ship";else->""}
                systems[city]?.get(key)?.singleOrNull().orEmpty()
            }
        }
        // Device names come from the site's city-specific list, not an invented suffix.
        if(action=="补票") {
            if(base.isBlank())return ""
            val bom=base.removeSuffix("BOM")+"BOM"
            return bom.takeIf { it in options }.orEmpty()
        }
        return base
    }
    private fun hasSpecialUnknown(city:String,route:String):Boolean=
        (city=="2900" && ("机场联络线" in route || ("市域" in route && "金山铁路" !in route))) ||
        (city=="3310" && listOf("杭海城际","杭绍城际","杭德城际").any { it in route })

    const val HOME = "https://www.tunionfans.com/record/"
    val fields=listOf("卡片名称","系统","线路站点","使用情况","数据提供",
        "备注","终端型号","卡片厂商","芯片厂商","PSAM号","卡片版本","测试日期")
    fun exportMakerPolicy(values:List<String>,manufacturersLocked:Boolean):List<String> =
        if(!manufacturersLocked)values else values.mapIndexed { i,value -> if(i in 7..8)"" else value }

    fun testDate(raw:String):String {
        val input=raw.trim()
        val digits=when {
            input.matches(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")) -> input.replace("-","")
            input.matches(Regex("[0-9]{8}(?:[0-9]{6})?")) -> input.take(8)
            else -> return ""
        }
        val year=digits.take(4).toInt()
        val month=digits.substring(4,6).toInt()
        val day=digits.substring(6,8).toInt()
        if(year==0 || month !in 1..12)return ""
        val leap=year%4==0 && (year%100!=0 || year%400==0)
        val maxDay=when(month) { 2 -> if(leap)29 else 28; 4,6,9,11 -> 30; else -> 31 }
        if(day !in 1..maxDay)return ""
        return digits.take(4)+"-"+digits.substring(4,6)+"-"+digits.substring(6,8)
    }
    fun localTestDate():String = java.text.SimpleDateFormat("yyyy-MM-dd",java.util.Locale.ROOT).format(java.util.Date())
    fun isSameTestDate(raw:String,today:String=localTestDate()):Boolean =
        testDate(raw).let { it.isNotEmpty() && it==testDate(today) }
    private val platePrefixes: Map<String,String> by lazy {
        com.google.gson.Gson().fromJson<Map<String,String>>(DataStore.assetText("trip-plate-prefixes.json"),
            object:com.google.gson.reflect.TypeToken<Map<String,String>>(){}.type).orEmpty()
    }
    private val iinNames:Map<String,List<String>> by lazy {
        val rows=com.google.gson.JsonParser.parseString(DataStore.assetText("iin-table.json")).asJsonArray
        rows.mapNotNull { row ->
            val obj=row.asJsonObject
            if(obj.get("issuer")?.asString=="114514" || obj.get("seg")?.asString=="114514" ||
                obj.get("catalogOnly")?.asBoolean==true) return@mapNotNull null
            val iin=obj.get("iin")?.asString.orEmpty()
            val name=card(obj.get("name")?.asString.orEmpty())
            (iin to name).takeIf { iin.matches(Regex("[0-9]{8}")) && name.isNotBlank() }
        }.groupBy({it.first},{it.second}).mapValues { (_, names)->names.distinct() }
    }
    fun cardOptions(number:String)=if(number.matches(Regex("[0-9]{8,32}"))) iinNames[number.take(8)].orEmpty() else emptyList()
    fun isBus(system:String)=system.trim().endsWith("公交") && !Regex("快速公交|公交站|公交场站").containsMatchIn(system)
    fun prefix(city:String,system:String)=if(isBus(system)) platePrefixes[city].orEmpty() else ""
    fun prefillRemark(note:String,prefix:String):String = if(prefix.isEmpty() ||
        Regex("^[京津冀晋蒙辽吉黑沪苏浙皖闽赣鲁豫鄂湘粤桂琼渝川贵云藏陕甘青宁新][A-Za-z]").containsMatchIn(note.trimStart()) ||
        note.trimStart().startsWith(prefix)) note else (prefix+" "+note.trim()).trimEnd()
    fun missing(values:List<String>):Int? {
        return (0..4).firstOrNull { values.getOrNull(it).isNullOrBlank() } ?:
            listOf(3,6).firstOrNull { TripExportReview.pending(it,values.getOrNull(it).orEmpty()) } ?:
            TripRemarkParts.required(values[1],values[3],TripRemarkParts.decode(values.getOrNull(5).orEmpty(),values[3],values[1]))?.let { 5 }
    }
    fun exportValue(values:List<String>,index:Int):String {
        val raw=values.getOrNull(index).orEmpty()
        return if(index==5)TripRemarkParts.exported(raw,values.getOrNull(3).orEmpty()) else raw
    }
    fun formatFields(values:List<String>,today:String=localTestDate()):String {
        val indexes=if(isSameTestDate(values.getOrNull(11).orEmpty(),today))0..10 else fields.indices
        return indexes.joinToString("/") { i ->
            val value=exportValue(values,i)
            if(i==7 || i==8)CardManufacturers.codeFromDisplay(value)
            else value.trim().replace('/','／').replace(Regex("[\r\n\t]+")," ")
        }
    }

    fun format(card:String,system:String,place:String,fare:String,user:String,remark:String,
               model:String,cardMaker:String,chipMaker:String,psam:String,version:String="",date:String=""):String =
        formatFields(listOf(card,system,place,fare,user,remark,model,cardMaker,chipMaker,psam,version,testDate(date)))
}
