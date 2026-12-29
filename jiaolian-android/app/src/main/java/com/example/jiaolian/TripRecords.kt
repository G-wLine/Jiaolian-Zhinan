package com.example.jiaolian

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.util.Locale

data class TripPoint(val city:String="", val route:String="", val station:String="",
                     val date:String="", val time:String="", val role:String="",val code:String="",val jinhuaBrt:Boolean=false,val raw:String="",val brt:Boolean=false,val stationCode:String="",
                     val recordedAmount:String?=null,val recordedTerminal:String?=null,val busBrandKey:String?=null,
                     val wushiGate:String?=null)
data class Journey(val stamp:String, val mode:Int, val title:String, val action:String,
                   val source:String, val amount:String, val balance:String, val credit:Boolean,
                   val points:List<TripPoint>, val raw:String="",val processRaw:String="",val walletCode:String="",val badgeEvidence:TripBadgeEvidence=TripBadgeEvidence(),val walletOther:Boolean=false,val walletTerminal:String="") {
    val displayAction get()=if(badgeEvidence.newCard)"" else if(walletOther)"其他" else action.takeUnless { it in setOf("行程","复合消费","单次消费","进站","出站","上车","下车") }.orEmpty()
}
data class Offer(val title:String,val body:String,val raw:String="",val pass:TianfuPass?=null)
data class WalletEntry(val title:String,val code:String,val amount:String,val credit:Boolean,val date:String,val time:String,val stamp:String="",val raw:String="",val matched:Boolean=false,val badgeEvidence:TripBadgeEvidence=TripBadgeEvidence(),val walletOther:Boolean=false,val terminal:String="",val balance:String?=null) {
    val displayTitle get()=if(badgeEvidence.newCard)"新卡发行" else if(walletOther)"其他" else if(code=="09") title.replaceFirst("复合消费","消费") else title
}
data class ProcessRecord(val stamp:String,val date:String,val time:String,val raw:String,val recordType:Int=0) {
    val shownByDefault get()=recordType in 1..2
    val title get()=when(recordType) {
        1 -> "城市轨道交通过程记录（1A·01）"
        2 -> "公共汽电车过程记录（1A·02）"
        13 -> "优惠过程记录（1A·0D）"
        14 -> "市郊铁路过程记录（1A·0E）"
        15 -> "公共充电桩过程记录（1A·0F）"
        else -> {
            val label=TripRecords.modeName(recordType)
            if(label.isBlank()) "未识别类型的过程记录（1A）"
            else label+"过程记录（1A·"+String.format(Locale.ROOT,"%02X",recordType)+"）"
        }
    }
}
data class RailJourneyLink(val exit:String,val supplement:String,val entry:String)
data class TripHistory(val journeys:List<Journey> = emptyList(),val wallet:List<WalletEntry> = emptyList(),
                       val notes:List<String> = emptyList(),val offers:List<Offer> = emptyList(),
                       val processRecords:List<ProcessRecord> = emptyList(),val issuerCity:String="",
                       val railJourneyLinks:List<RailJourneyLink>?=null,val wuhanVirtual:Boolean=false){
    val count get()=journeys.size+wallet.count { !it.matched }+processRecords.size

    /** Display-only association: raw records, balances and wallet matches are unchanged. */
    fun displayGroups():List<List<Journey>> {
        val sorted=journeys.sortedByDescending { it.stamp }
        val links=railJourneyLinks.orEmpty().groupBy { it.exit }
        val result=mutableListOf<List<Journey>>()
        var i=0
        while(i<sorted.size) {
            val exit=sorted[i]
            val link=links[exit.stamp]?.singleOrNull()
            val candidates=sorted.subList(i,minOf(i+3,sorted.size))
            val group=link!=null && candidates.map { it.stamp }==listOf(link.exit,link.supplement,link.entry) &&
                candidates.map { it.points.singleOrNull()?.role }==listOf("出站","补票","进站") &&
                candidates.all { j -> sorted.count { it.stamp==j.stamp }==1 } &&
                wallet.none { !it.matched && it.stamp>=link.entry && it.stamp<=link.exit } &&
                processRecords.none { it.stamp.isNotBlank() && it.stamp>=link.entry && it.stamp<=link.exit }
            if(group) {
                result.add(candidates)
                i+=3
            } else {
                result.add(listOf(exit))
                i++
            }
        }
        return result
    }
}

internal object TripRecords {
    fun linkedDisplayTotal(items:List<Journey>):String {
        if(items.isEmpty())return "未核实"
        var total=java.math.BigDecimal.ZERO
        for(item in items) {
            val number=item.amount.removePrefix("¥")
            if(item.credit || !number.matches(Regex("[0-9]+(?:[.][0-9]{1,2})?")))return "未核实"
            total=total.add(number.toBigDecimal())
        }
        return "¥"+total.setScale(2).toPlainString()
    }

    private val stations:Map<String,String> by lazy {
        Gson().fromJson<Map<String,String>>(DataStore.assetText("stations.json"),object:TypeToken<Map<String,String>>(){}.type)
    }
    private val jinhuaBrtTerminals:Map<String,String> by lazy {
        Gson().fromJson<Map<String,String>>(DataStore.assetText("jinhua-brt-terminals.json"),object:TypeToken<Map<String,String>>(){}.type)
    }
    private val routes by lazy {
        stations.filterValues { " · " in it }.entries.groupBy({it.key.take(8)},{it.value.substringBefore(" · ")})
            .mapValues { it.value.distinct().singleOrNull().orEmpty() }
    }
    private val modes=listOf("","轨道交通","公交","水上客运","出租车","租赁汽车","公共自行车","停车","长途客运","轮渡","城际铁路","民航","高速公路","市郊铁路","公共充电桩")
    private val actions=listOf("","进站","出站","进站","出站","单次消费","单次消费","补票","补票","充值","充值")
    internal fun modeName(n:Int)=modes.getOrNull(n).orEmpty()
    internal fun exactStation(key:String)=stations[key]?.substringAfter(" · ").orEmpty()
    private val stampPattern=Regex("(19|20|21)[0-9]{6}([01][0-9]|2[0-3])[0-5][0-9][0-5][0-9]")
    private fun valid(t:String)=stampPattern.matches(t) && '-' in walletDates(t,0,0).issue
    private fun cents(hex:String)=hex.takeUnless { it=="FFFFFFFF" }?.toLongOrNull(16)
    private fun fare(n:Long?)=if(n==null) "未核实" else "¥"+(n/100)+"."+(n%100).toString().padStart(2,'0')
    private fun point(t:String,role:String,city:String="",rawLine:String="",rawNumber:String="",mode:Int=0,text:String=rawLine+rawNumber,terminal:String="",busRuleRegion:String="",suppressBusRoute:Boolean=false,busRoutingArea:String=""):TripPoint {
        var line=rawLine
        var number=rawNumber
        if(text.length==14 && city=="1000" && text.startsWith("55")) {line="5500";number=text.substring(2,6)}
        if(text.length==14 && city=="3320" && text.take(2) in listOf("06","07","08","12")){
            line="00"+text.take(2);number="00"+text.substring(2,4)
        }
        if(city=="5810" && text.startsWith("78") && text.length>=6){line="0078";number=text.substring(2,6)}

        val known=valid(t)
        val date=if(known) t.take(4)+"-"+t.substring(4,6)+"-"+t.substring(6,8) else "日期未核实"
        val time=if(known) t.drop(8).chunked(2).joinToString(":") else "时间未核实"
        if(city.isEmpty()) return TripPoint(date=date,time=time)
        val label=when(city) {
            "0344" -> "香港"
            "1121" -> "天津市"
            "0000" -> "城市未记录"
            else -> TransitCodes.tripCity(city).ifEmpty { "城市码 $city" }
        }
        if(city=="3380" && text.length in listOf(12,14) && text.take(12)=="006200010024"){
            val id=if(terminal.length==16 && terminal.startsWith("0000")) terminal.drop(4) else terminal
            return TripPoint("金华市","自动售货机",jinhuaBrtTerminals[id].orEmpty(),date,time,role,city,true)
        }
        val chenzhou=if(mode==2 && !suppressBusRoute) Transport.chenzhouBus(city,text) else null
        val busBrand=Transport.CHENZHOU_BUS.takeIf { chenzhou!=null }
        fun fromHit(hit:String,brt:Boolean=false):TripPoint =
            TripPoint(label,chenzhou ?: hit.substringBefore(" · ",""),hit.substringAfter(" · "),date,time,role,city,
                brt=brt,busBrandKey=busBrand)
        if(text.length==12 || text.length==14) stations[city+text.take(12)]?.let { return fromHit(it) }
        if(mode==2 && city=="3930" && text.length>=4 && text.startsWith("21")) {
            val stationKey=city+"00"+text.take(2)+"00"+text.substring(2,4)
            stations[stationKey]?.let { return fromHit(it,true) }
        }
        val sid=when {
            number.length==16 && number.startsWith("000000000000") -> number.takeLast(4)
            else -> number
        }
        val keys=when {
            mode !in listOf(1,10,13) -> emptyList()
            city=="0000" -> emptyList()
            line.length==2 && line!="00" -> listOf(city+"00"+line,city+line+"00")
            line.length==4 && line!="0000" -> listOf(city+line)
            else -> emptyList()
        }
        val direct=if(sid.length==4) keys.mapNotNull { stations[it+sid] }.distinct() else emptyList()
        val fromTerminal=if(mode in listOf(1,10,13))Transport.station(city,terminal)?.let { stations[it] } else null
        val hit=direct.singleOrNull() ?: fromTerminal?.takeIf { direct.isEmpty() || it in direct }
        val timeKey=t.takeIf { known }.orEmpty()
        val terminalStop=if(hit==null && direct.isEmpty())Transport.cityTerminalStop(city,mode,terminal) else null
        val lineName=if(mode==2) busRuleRegion.takeIf(String::isNotBlank)
            ?.let { Transport.bus(it,text,terminal,timeKey,busRoutingArea) }?.takeIf(String::isNotBlank)
            ?: Transport.bus(city,text,terminal,timeKey,busRoutingArea) else hit?.substringBefore(" · ","").orEmpty().ifEmpty {
            terminalStop?.first?.takeIf(String::isNotBlank)
                ?: keys.mapNotNull { routes[it]?.takeIf(String::isNotBlank) }.distinct().singleOrNull().orEmpty()
        }
        val route=if(suppressBusRoute) "" else chenzhou ?: lineName.ifEmpty { if(line.all { it=='0' }) "" else "线路码 $line" }
        val stop=hit?.substringAfter(" · ") ?: terminalStop?.second ?: Transport.extra(city,text) ?: if(!sid.valid() || city=="3380" && sid=="0001") "" else "站点码 $sid"
        return TripPoint(label,route,stop,date,time,role,city,brt=mode==2 && (route=="BRT" || route.startsWith("BRT ")),stationCode=sid,busBrandKey=busBrand)
    }
    private data class Payment(val stamp:String,val code:String,val terminal:String,val amount:Long?,val data:String,val index:Int)
    private data class Event(val stamp:String,val mode:Int,val kind:Int,val amount:Long?,val balance:Long?,
                             val verified:Boolean,val point:TripPoint,val raw:String="",val walletCode:String="",val newCard:Boolean=false,val walletOther:Boolean=false,val fareBadges:TripBadgeEvidence=TripBadgeEvidence(),val walletTerminal:String="",val terminal:String="")
    private fun sameRailStop(a:TripPoint,b:TripPoint):Boolean {
        if(a.code.isBlank() || a.code=="0000" || a.code!=b.code)return false
        fun name(p:TripPoint)=p.station.takeUnless { it.startsWith("站点码 ") }.orEmpty()
        if(a.route.isNotBlank() && b.route.isNotBlank() && !a.route.startsWith("线路码 ") &&
            !b.route.startsWith("线路码 ") && a.route!=b.route)return false
        val an=name(a); val bn=name(b)
        if(an.isNotBlank() && bn.isNotBlank())return an==bn
        fun code(p:TripPoint)=p.stationCode.ifBlank { p.station.removePrefix("站点码 ").takeIf { p.station.startsWith("站点码 ") }.orEmpty() }
        return code(a).let { it.isNotBlank() && it.any { ch -> ch!='0' && ch!='F' } && it==code(b) }
    }
    private fun secondsApart(a:String,b:String):Long {
        if(!valid(a) || !valid(b) || a.take(8)!=b.take(8))return Long.MAX_VALUE
        fun seconds(t:String)=t.substring(8,10).toLong()*3600+t.substring(10,12).toLong()*60+t.takeLast(2).toLong()
        return kotlin.math.abs(seconds(a)-seconds(b))
    }

    private fun compatible(kind:Int,code:String)=if(kind==10) code=="02" else kind in listOf(3,4,6,8) && code in listOf("06","09")

    /**
     * SFI 18 carries changes, not post-transaction balances. Anchor at the card's read-time
     * purse balance and walk the newest-first purse ledger backwards, never across gaps.
     */
    private fun ledgerBalances(ledger:List<Payment>, extended:List<String>, walletBalance:String):Map<Payment,Long> {
        val start=Regex("(-?)¥([0-9]+)[.]([0-9]{2})(?:[(]透支额度[^)]*[)])?")
            .matchEntire(walletBalance.trim()) ?: return emptyMap()
        val (_,sign,yuan,fraction)=start.groupValues
        val prefix=yuan.toLongOrNull()?.takeIf { it<=0xFFFFFFFFL/100 } ?: return emptyMap()
        var after=(prefix*100+fraction.toLong())*if(sign=="-")-1 else 1
        // File order is newest first; timestamps inconsistent with that order make the anchor unsafe.
        if(ledger.zipWithNext().any { (newer,older)->valid(newer.stamp) && valid(older.stamp) && newer.stamp<older.stamp })
            return emptyMap()
        val unlisted=extended.mapNotNull { raw ->
            val kind=raw.take(2).toIntOrNull(16)
            val stamp=raw.part(25,32)
            if(kind in listOf(3,4,6,8,10) && valid(stamp) && cents(raw.part(17,21))!=0L &&
                ledger.none { it.stamp==stamp && kind!=null && compatible(kind,it.code) })stamp else null
        }.maxOrNull().orEmpty()
        return buildMap {
            for(record in ledger) {
                if(!valid(record.stamp) || record.stamp<=unlisted)break
                val change=when(record.code) {
                    "02" -> record.amount ?: break
                    "03","06","09" -> -(record.amount ?: break)
                    "07" -> 0L
                    else -> break
                }
                if(after !in -0xFFFFFFFFL..0xFFFFFFFFL)break
                put(record,after)
                after-=change
            }
        }
    }

    // The history is cyclic: only online transaction sequence 0001 proves the initial load.
    internal fun isWuhanVirtual(issuer:String,ledger:List<String>):Boolean =
        issuer=="03765210" && ledger.singleOrNull { it.startsWith("0001") && it.part(9,10)=="02" }
            ?.part(10,16)=="000080000056"

    fun parse(files:Map<String,List<String>>, fareCard:TripFareBadges.Card=TripFareBadges.Card(),
              walletBalance:String="",invalid:()->Unit={}):TripHistory {
        val ledger=files["18"].orEmpty().mapIndexed { i,it-> Payment(it.part(16,23),it.part(9,10),it.part(10,16),cents(it.part(5,9)),it,i) }
        val fromWallet=ledgerBalances(ledger,files["1E"].orEmpty(),walletBalance)
        // A cyclic file may not contain the original record. Require its sequence explicitly.
        val newCard=ledger.singleOrNull { it.code=="02" && it.amount==0L && it.data.startsWith("0001") }
        fun other(payment:Payment?)=payment!=null && payment.code=="02" && payment.amount==0L && payment!==newCard
        val wallet=ledger.map {
            val stamp=point(it.stamp,"")
            WalletEntry((Transport.paymentName(it.code).ifBlank { "交易类型 "+it.code })+(Transport.channel(it.terminal,it.code=="02")?.let { channel->" · "+channel } ?: ""),it.code,if(it.code=="07") "" else fare(it.amount),
                it.code=="02",stamp.date,stamp.time,it.stamp,Transport.raw18(it.data),
                badgeEvidence=TripBadgeEvidence(newCard=it===newCard),walletOther=other(it),terminal=it.terminal,
                balance=fromWallet[it]?.let { value->money(value) })
        }
        val used=mutableSetOf<Payment>()
        val events=files["1E"].orEmpty().map { s ->
            val kind=s.take(2).toInt(16)
            val city=Transport.transactionCity(s)
            val mode=if(city=="1000" && s.part(9,10)=="0E" && s.part(10,11)=="55")13 else s.part(9,10).toInt(16)
            val stamp=s.part(25,32)
            val terminal=s.part(1,9)
            val candidates=ledger.filter { it.stamp==stamp && valid(stamp) && compatible(kind,it.code) }
            val match=candidates.filter { x->x.terminal.any { it!='0' } && terminal.endsWith(x.terminal) }.singleOrNull()
                ?: candidates.singleOrNull()
            val verified=match?.amount!=null && used.add(match)
            val raw=cents(s.part(17,21))
            val after=cents(s.part(21,25))
            val conflict=verified && match?.amount!=raw
            // Never keep even a plausible balance from a conflicting 1E money block.
            val amount=if(verified) match?.amount else raw?.takeIf { it<=0xFFFFFF }
            val balance=(if(verified)match?.let(fromWallet::get) else null)
                ?: after?.takeIf { !conflict && amount!=null && it<=0xFFFFFF }
            val role=if(mode==2 && kind in 1..4) (if(kind%2==1) "上车" else "下车")
                else actions.getOrNull(kind) ?: "交易 "+s.take(2)
            val baseLocation=point(stamp,role,city,s.part(10,12),s.part(12,14),mode,s.part(10,17),terminal,
                if(mode==2)Transport.busRuleRegion(s,fareCard.issuerCity).orEmpty() else "",
                suppressBusRoute=Transport.suppressBusRoute(s),busRoutingArea=s.part(36,38))
            val location=WushiRail.decode1E(city,mode,role,s.part(10,17))?.let { stop ->
                baseLocation.copy(route=WushiRail.LINE,station=stop.station,
                    stationCode=s.part(10,12),wushiGate=stop.gateLabel)
            } ?: baseLocation
            Event(stamp,mode,kind,amount,balance,verified,location,
                (if(verified)Transport.raw18(match!!.data)+"\n" else "")+Transport.raw1E(s,fare(after?.takeIf { !conflict && amount!=null && it<=0xFFFFFF }),mode,location),
                 if(verified)match!!.code else "",newCard=verified && match===newCard,walletOther=verified && other(match),
                fareBadges=TripFareBadges.from1E(s,stamp,valid(stamp),amount.takeUnless { conflict },fareCard),
                walletTerminal=if(verified)match!!.terminal else "",terminal=terminal)
        }
        val journeys=mutableListOf<Journey>()
        val railLinks=mutableListOf<RailJourneyLink>()
        fun withProcess(journey:Journey,raw:String,atExit:Boolean=false):Journey {
            fun join(a:String,b:String)=listOf(a,b).filter(String::isNotBlank).joinToString("\n")
            val index=if(atExit)journey.points.indexOfLast { it.role in listOf("出站","下车") } else -1
            return if(index>=0)journey.copy(raw=join(journey.raw,raw),points=journey.points.mapIndexed { i,p ->
                if(i==index)p.copy(raw=join(p.raw,raw)) else p
            }) else journey.copy(raw=join(journey.raw,raw),processRaw=join(journey.processRaw,raw))
        }
        fun endpoint(event:Event)=event.point.copy(raw=event.raw,recordedAmount=event.amount?.let(::fare),
            recordedTerminal=event.walletTerminal.ifBlank { event.terminal }.takeIf(String::isNotBlank))
        fun add(list:List<Event>,isProcess:Boolean=false,processRaw:String="",entryEvidence:TripPoint?=null) {
            val last=list.last()
            val title=modes.getOrNull(last.mode).orEmpty().ifBlank { "交通交易" }
            val source=when { isProcess -> "进出记录"; last.verified -> "钱包明细核对"
                last.kind in listOf(1,2,5,7,9) -> "电子现金"
                last.kind in listOf(3,4,6,8,10) -> "电子钱包"
                else -> "过程记录" }
            val route=Journey(last.stamp,last.mode,title,if(list.size==2) "行程" else last.point.role,
                source,fare(last.amount),fare(last.balance),last.kind in 9..10,list.mapIndexed { i,event ->
                    val p=endpoint(event)
                    if(i==0 && entryEvidence!=null) p.copy(recordedAmount=entryEvidence.recordedAmount ?: p.recordedAmount,
                        recordedTerminal=entryEvidence.recordedTerminal ?: p.recordedTerminal) else p
                },
                list.map { it.raw }.filter(String::isNotBlank).joinToString("\n"),walletCode=last.walletCode,
                badgeEvidence=TripBadgeEvidence(newCard=list.any { it.newCard },transfer=list.any { it.fareBadges.transfer },
                    transferDiscount=list.any { it.fareBadges.transferDiscount },transferStart=list.any { it.fareBadges.transferStart }),
                walletOther=list.any { it.walletOther },walletTerminal=last.walletTerminal)
            journeys.add(if(processRaw.isBlank())route else withProcess(route,processRaw,isProcess && last.point.role in listOf("出站","下车")))
        }
        var i=0
        while(i<events.size) {
            val end=events[i++]
            val start=events.getOrNull(i)
            if(start!=null && end.kind in listOf(2,4) && start.kind==end.kind-1 && start.mode==end.mode &&
                start.point.city==end.point.city && start.point.date==end.point.date &&
                valid(start.stamp) && valid(end.stamp) && start.stamp<end.stamp) {
                add(listOf(start,end)); i++
            } else add(listOf(end))
        }
        val attached=mutableSetOf<String>()
        val processRecords=linkedMapOf<Int,ProcessRecord>()
        fun orphan(raw:String,stamp:String,recordType:Int):ProcessRecord {
            val p=point(stamp,"")
            return ProcessRecord(stamp.takeIf(::valid).orEmpty(),p.date,p.time,raw,recordType)
        }
        for((recordIndex,s) in files["1A"].orEmpty().withIndex()) {
            val n=Transport.processIndex(s)
            val raw=if(n>0)Transport.raw1A(s,n) else "SFI 0x1A\n原始数据 "+s
            val stamp=if(n in listOf(1,2,10,14)) "" else
                Transport.rules["formats"]?.get(n.toString()).orEmpty().split(",").mapNotNull { field->
                    val f=field.split(":")
                    if(f.size!=3 || !f[0].endsWith("时间")) null
                    else s.part(f[1].toInt(),f[2].toInt()).takeIf(::valid)
                }.maxOrNull().orEmpty()
            processRecords[recordIndex]=orphan(raw,stamp,n)
            if(n !in 1..15 || n==13)continue
            val bus=n==2
            val mode=when(n){14->13;15->14;else->n}
            if(n !in listOf(1,2,10,14)){
                val latest=journeys.filter { it.mode==mode }.maxByOrNull { it.stamp } ?: continue
                if((n !in listOf(5,7,8,15) || latest.stamp in s) && attached.add(mode.toString())) {
                    journeys[journeys.indexOf(latest)]=withProcess(latest,raw)
                    processRecords.remove(recordIndex)
                }
                continue
            }
            val state=s.part(14,15)
            if(state=="00") continue
            if(s.length<170 || state !in listOf("01","02")) { invalid(); continue }
            val points=List(state.toInt()) { idx ->
                val time=if(bus) 46+43*idx else 67+7*idx
                val city=if(bus) 15+43*idx else 15+2*idx
                val line=if(bus) 27+43*idx else 85+idx
                val num=if(bus) 29+43*idx else 35+8*idx
                val stamp=s.part(time,time+7)
                val offset=if(bus) 96 else if(idx==0) 87 else 95
                val amount=cents(s.part(offset,offset+4))?.takeIf { n!=10 && (!bus || idx!=0) && it<=0xFFFFFF }
                val role=if(bus) listOf("上车","下车")[idx] else actions[3+idx]
                val terminal=s.part(if(bus) 38+43*idx else 51+8*idx,if(bus) 46+43*idx else 59+8*idx)
                Event(stamp,mode,3+idx,amount,null,false,point(stamp,role,s.part(city,city+2),
                    if(n==10)"" else s.part(line,line+(if(bus) 2 else 1)),s.part(num,num+(if(bus) 1 else 8)),mode,
                    terminal=terminal),terminal=terminal)
            }
            if(points.any { !valid(it.stamp) } || points.last().stamp<points.first().stamp) { invalid(); continue }
            // 1A can fill a missing endpoint, but must never replace a matched ledger amount.
            val end=points.last()
            val translated=Transport.raw1A(s,n,points.map { it.point })
            processRecords[recordIndex]=orphan(translated,end.stamp,n)
            val hasExit=state=="02" && end.point.role in listOf("出站","下车")
            val relevant=journeys.filter { it.mode==mode && it.points.any { p->p.code==end.point.code } }
            if(relevant.any { it.stamp>end.stamp } || !attached.add("$mode/"+end.point.code))continue
            val matching=relevant.filter { j ->
                j.stamp==end.stamp && j.points.lastOrNull()?.let { it.code==end.point.code && it.role==end.point.role }==true
            }
            if(matching.isNotEmpty()) {
                val existing=matching.singleOrNull() ?: continue
                if(!hasExit)continue
                val a=existing.points.last().station
                val b=end.point.station
                if(a.isNotBlank()&&b.isNotBlank()&&!a.startsWith("站点码 ")&&!b.startsWith("站点码 ")&&a!=b)continue
                val processStart=points.first()
                val beforeSupplement=journeys.filter { j->
                    j.mode==mode && j.points.size==1 && j.action=="补票" && j.points[0].code==end.point.code &&
                    j.stamp>processStart.stamp && j.stamp<end.stamp
                }.maxByOrNull { it.stamp }
                val hasSeparateEntry=beforeSupplement!=null && journeys.count { j->
                    val p=j.points.singleOrNull()
                    j.mode==mode && p?.role==processStart.point.role && p.code==processStart.point.code &&
                        j.stamp.take(12)==processStart.stamp.take(12) && j.stamp<beforeSupplement.stamp &&
                        ((p.stationCode.isNotBlank() && p.stationCode==processStart.point.stationCode) ||
                            (p.station.isNotBlank() && p.station==processStart.point.station))
                }==1
                // Require a complete 1A, both identifiable endpoints, and an unambiguous
                // supplement at the exit station. The time windows are tolerances, not proof.
                val railLink=if(n==1 && mode==1 && existing.points.size==1 && sameRailStop(existing.points.single(),end.point)) {
                    val entry=journeys.filter { j->
                        j.mode==1 && j.points.singleOrNull()?.let { p->
                            p.role=="进站" && sameRailStop(p,processStart.point) && secondsApart(j.stamp,processStart.stamp)<60
                        }==true && j.stamp<end.stamp
                    }.singleOrNull()
                    val supplement=entry?.let { first -> journeys.filter { j->
                        j.mode==1 && j.action=="补票" && j.stamp>maxOf(processStart.stamp,first.stamp) &&
                            j.stamp<end.stamp && secondsApart(j.stamp,end.stamp)<=120 &&
                            j.points.singleOrNull()?.let { sameRailStop(it,existing.points.single()) }==true
                    }.singleOrNull() }
                    if(entry!=null && supplement!=null) {
                        val sequential=journeys.filter { it.stamp>=entry.stamp && it.stamp<=end.stamp }.sortedByDescending { it.stamp }
                        RailJourneyLink(end.stamp,supplement.stamp,entry.stamp).takeIf {
                            sequential==listOf(existing,supplement,entry) &&
                            ledger.none { w -> w.stamp in entry.stamp..end.stamp && w !in used }
                        }
                    } else null
                } else null
                if(railLink!=null)railLinks.add(railLink)
                val merged=if(railLink==null && !hasSeparateEntry && points.size==2 && existing.points.size==1 && existing.action==end.point.role)
                    existing.copy(action="行程",points=listOf(endpoint(points.first()),existing.points.last())) else existing
                journeys[journeys.indexOf(existing)]=withProcess(merged,translated,true)
                processRecords.remove(recordIndex)
                continue
            }
            val starts=if(points.size==2) journeys.filter {
                it.mode==mode && it.stamp==points.first().stamp && it.points.size==1 && it.points.first().code==points[0].point.code && it.action==points.first().point.role
            } else emptyList()
            val start=starts.singleOrNull()
            start?.let { journeys.remove(it) }
            val shared=start?.processRaw.orEmpty()
            val entry=start?.points?.firstOrNull()
            add(if(start!=null)listOf(points[0].copy(raw=entry?.raw.orEmpty()),end) else points,true,
                if(hasExit)translated else "",entryEvidence=entry)
            if(shared.isNotBlank()) {
                journeys[journeys.lastIndex]=withProcess(journeys.last(),shared)
            }
            if(hasExit)processRecords.remove(recordIndex)
        }
        val offers=Transport.offers(files["1A"].orEmpty())
        val offerDetails=offers.map { it.raw }.filter(String::isNotBlank).toSet()
        return TripHistory(journeys.map { j->j.copy(points=j.points.sortedByDescending { p->
            if(p.date.startsWith("日期")||p.time.startsWith("时间")) "" else p.date+p.time
        }) }.sortedByDescending { it.stamp },wallet.mapIndexed { idx,w->w.copy(matched=ledger[idx] in used) },
            offers=offers,processRecords=processRecords.values.filterNot { it.raw in offerDetails }.sortedByDescending { it.stamp },
            railJourneyLinks=railLinks.takeIf { it.isNotEmpty() })
    }

    fun read(query:(String,String)->String,issuerCity:String="",fareCard:TripFareBadges.Card=TripFareBadges.Card(),
             walletBalance:String="",issuer:String="",invalid:()->Unit={}):TripHistory {
        val files=mutableMapOf<String,MutableList<String>>()
        val notes=linkedSetOf<String>()
        fun records(id:String,p:String,length:Int,max:Int) {
            val rows=mutableListOf<String>()
            files[id]=rows
            for(i in 1..max){
                val response=query("00B2%02X%s00".format(Locale.ROOT,i,p),"交通记录 $id/$i").uppercase()
                val sw=response.takeLast(4)
                if(sw!="9000"){
                    if(sw !in listOf("6A82","6A83")) notes.add("$id 未读到 ("+sw.ifBlank { "ERR" }+")")
                    if(id=="1A" && sw=="6A83") continue
                    break
                }
                val s=response.dropLast(4)
                if((if(id=="1A") s.length !in 6..510 || s.length%2!=0 else s.length!=length*2) || !s.all { it in "0123456789ABCDEF" }){
                    notes.add("$id/$i 记录格式异常");invalid();continue
                }
                if(s.all { it=='0' } || s.all { it=='F' } || (id=="1E" && s.startsWith("00"))){
                    if(id=="1A") continue
                    break
                }
                if(id=="1A" && s.part(2,3).toInt(16)+3!=s.length/2){invalid();continue}
                rows.add(s)
            }
        }
        records("18","C4",23,10)
        records("1E","F4",48,10)
        records("1A","D4",0,18)
        val usableBalance=walletBalance.takeUnless { notes.any { it.startsWith("18/") } }.orEmpty()
        return parse(files,fareCard,usableBalance,invalid).copy(notes=notes.toList(),issuerCity=issuerCity,
            wuhanVirtual=isWuhanVirtual(issuer,files["18"].orEmpty()))
    }
}
