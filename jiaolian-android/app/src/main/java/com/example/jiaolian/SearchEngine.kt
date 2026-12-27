package com.example.jiaolian

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

/** 两端使用相同的入口 ID、卡名顺序和原表适用范围。 */
internal object ReaderMode {
    // 仅 NFC 入口调用。一次性口令不影响原有持续会话。
    var persistent=false
        private set
    fun begin(keyword:String):Boolean {
        if(keyword=="114514") persistent=true
        return persistent || keyword=="978" || keyword=="438"
    }
    fun exit() { persistent=false }
}

class SearchEngine {
    data class C(
        var id: String = "", var province: String = "", var city: String = "",
        var iinRaw: String = "", var iin: List<String> = emptyList(),
        var app: String = "", var min: String = "", var digital: Boolean = false,
        var union: Boolean = false, var alipay: Boolean = false, var wechat: Boolean = false,
        var other: String = "", var renew: String = "", var note: String = "",
        var seg: String = "", var districtArea: String = "",
        var placeholder: Boolean = false, var networkStatus:String="",
        var tableIin: String = "", var tableSeg: String = "", var rule: String = "",
        var closed: Boolean = false, var fallback: Boolean = false, var category: String = "", var payTags: List<String> = emptyList()
    ) {
        companion object {
            fun from(ch: Channel) = C(
                id = ch.id.toString(), province = ch.province, city = ch.city,
                iinRaw = ch.iinRaw, iin = ch.iin, app = ch.app, min = ch.min,
                digital = ch.digital, union = ch.union, alipay = ch.alipay, wechat = ch.wechat,
                other = ch.other, renew = ch.renew, note = ch.note
            )
        }
    }


    data class Card(val iin:String, val name:String, val seg:String, val area:String, val aliases:List<String>,
                    val province:String, val yellow:Boolean, val append:Boolean, val ids:List<Int>, val human:List<Int>, val extra:List<Int>,
                    val tags:List<String>, val humanExtra:List<Int>,val catalogOnly:Boolean=false,val face:String="",val issuer:String="",val status:String="",
        val issuerShort:String="", val acquirer:String="") {
        val searchable get() = status=="已发卡" || status=="已退网"
        var index=0
    }
    data class Meta(val category:String, val app:String, val hint:String, val closed:Boolean,
                    val prefix:List<String>,val deny:List<String>,val blocked:List<String>)
    data class Catalog(val meta:Map<Int, Meta>)
    private data class ChannelGroups(val categories:List<String>,val byId:Map<String,String>)
    private val channelGroups by lazy {
        gson.fromJson(DataStore.assetText("channel-groups.json"),ChannelGroups::class.java).byId
    }
    data class IinMatch(val card:Card, val name:String=card.name, val matchedSeg:String="", val isFallback:Boolean=false, val ids:List<Int> = card.ids, val extra:List<Int> = card.extra) {
        val iin get()=card.iin
        val matchedArea get()=card.area
    }
    private val gson=Gson()
    private val meta=gson.fromJson(DataStore.assetText("rules.json"),Catalog::class.java).meta
    private val allCards=gson.fromJson<List<Card>>(DataStore.assetText("iin-table.json"),object:TypeToken<List<Card>>(){}.type)
        .mapIndexed { i,r ->
            r.copy(seg=if(r.seg=="114514") "" else r.seg).apply { index=i }
        }
    private val cards=allCards.filter { it.searchable }
    private val readable=allCards.filter { it.issuer!="114514" }
    private val issuers=readable.filter { Regex("[0-9]{8}").matches(it.issuer) }.distinctBy { it.issuer }.associateBy { it.issuer }
    fun knownIssuer(code:String)=code in issuers
    internal fun issuerName(code:String)=issuers[code]?.issuerShort.orEmpty()
    internal fun transitAreas(no:String):List<TransitCodes.Area> {
        val d=digits(no)
        val rows=byIin[d.take(8)].orEmpty().filter { !it.catalogOnly }
        val length=rows.maxOfOrNull { r->r.seg.split('/','／').filter { it.isNotEmpty() && d.drop(8).startsWith(it) }.maxOfOrNull { it.length } ?: 0 } ?: 0
        val candidates=if(length==0) rows else rows.filter { r->r.seg.split('/','／').any { it.length==length && d.drop(8).startsWith(it) } }
        return candidates.mapNotNull(::transitArea)
    }
    private fun transitArea(card:Card):TransitCodes.Area? {
        if(card.province.isBlank() || card.area.isBlank()) return null
        val tail=if(card.area.startsWith(card.province)) card.area.removePrefix(card.province)
            .replaceFirst(Regex("^(省|市|(?:壮族|回族|维吾尔)?自治区)"),"") else ""
        return TransitCodes.Area(card.province,card.area,Regex("^.+?(?:市|自治州|地区|盟)").find(tail)?.value.orEmpty())
    }
    internal fun primaryTransitArea(no:String, match:IinMatch?):TransitCodes.Area? {
        val d=digits(no)
        val selected=match?.takeUnless { it.isFallback }?.card ?: return null
        if(selected.iin!=d.take(8) || !Regex("[0-9]{8}").matches(selected.issuer) ||
            selected.seg.split('/','／').none { it.isNotBlank() && d.drop(8).startsWith(it) }) return null
        val main=byIin[selected.iin].orEmpty().filter {
            !it.catalogOnly && it.seg.isBlank() && it.tags.isEmpty() && it.issuer==selected.issuer
        }
        return main.mapNotNull(::transitArea).distinct().singleOrNull()
    }
    private val sources=DataStore.channels.filter{it.id in meta}.associateBy { it.id }
    private val byIin=readable.groupBy { it.iin }
    private val areas=cards.flatMap { it.aliases }.map { norm(it) }.toSet()
    private val minTiers=(listOf("无")+sources.values.filter { it.id in meta }.map { tidy(it.min) }.filter { it.isNotBlank() }.distinct()
        .sortedWith(compareBy<String>{Regex("[^0-9.]").replace(it,"").toDoubleOrNull() ?: 1e9}.thenBy{it}))
        .mapIndexed{i,s->i.toString() to s}
    init {
        DataStore.statsChannels=meta.values.map{it.app}.distinct().size
    }
    companion object {
        val CATEGORIES = listOf("官方APP","其他APP","云闪付","云闪付小程序","支付宝","支付宝小程序","微信","微信小程序")
        val PAY_KEYS = listOf("digital", "union", "alipay", "wechat", "other")
        fun payLabel(k: String) = when (k) { "digital" -> "数字人民币"; "union" -> "银联/云闪付"; "alipay" -> "支付宝"; "wechat" -> "微信"; "other" -> "其他"; else -> k }

        private val spaces=Regex("[\\s\\p{Z}\\uFEFF]+")
        private val linebreak=Regex("[\\r\\n]+")
        private fun tidy(v:String)=linebreak.replace(v," ").trim()
        private fun norm(v:String)=spaces.replace(v.replace("澳門","澳门"),"").lowercase()
        private fun base(v:String)=v.substringBefore("(").substringBefore("（")
        private fun digits(s:String)=s.filter { it in '0'..'9' }
    }
    fun getMinTiers() = minTiers

    /** 金额档位排序（同小程序 sortMinTiers）：无+≤20 → 大数字 → 外币 */
    fun sortMinTiers(tiers: List<Pair<String, String>>): List<Pair<String, String>> {
        val small = mutableListOf<Pair<String, String>>()
        val big = mutableListOf<Pair<String, String>>()
        val foreign = mutableListOf<Pair<String, String>>()
        tiers.forEach { (key, label) ->
            val raw = label
            val isForeign = Regex("[A-Za-z]").containsMatchIn(raw)
            val n = Regex("[^0-9.]").replace(raw, "").toDoubleOrNull()
            when {
                raw.trim() == "无" -> small.add(0, key to label)
                !isForeign && n != null && n <= 20 -> small.add(key to label)
                isForeign -> foreign.add(key to label)
                else -> big.add(key to label)
            }
        }
        return small + big + foreign
    }


    fun categoryOf(c:C)=if(c.placeholder) "无" else groupFor(c.id.substringAfterLast('-'),c.category)
    private fun groupFor(id:String,legacy:String)=channelGroups[id] ?: legacy
    private fun inCategory(c:C,key:String)=if(key in CATEGORIES) categoryOf(c)==key else c.category==key
    fun payTags(c: C): List<String> {
        val out = mutableListOf<String>()
        if (c.digital) out.add("数字人民币")
        if (c.union) out.add("银联/云闪付")
        if (c.alipay) out.add("支付宝")
        if (c.wechat) out.add("微信")
        if (c.other.isNotBlank()) out.add(c.other)
        return out
    }
    data class SearchOpts(
        val keyword: String = "", val province: String = "", val area: String = "", val areaName: String = "",
        val pays: List<String> = emptyList(), val cats: List<String> = emptyList(),
        val mins: List<String> = emptyList(), val includeSubCities: Boolean = false,
        val countyName: String = "", val district: String = "",
        val cardno: String = "", val cardnoLabel: String = "", val allMode: Boolean = false,
        val parentCity:String=""
    )

    // 特征按表头排序；号段有证据时用于消歧，证据不足不强行定名。
    private val levels=listOf(
        setOf("单标","双标","三标","数币","岭南通","八达通","澳门通","深圳通","住建","金融借记"),
        setOf("国际","国密","双算法"),setOf("双应用","电子钱包"))
    private data class Decision(val pool:List<Card> = emptyList(), val features:List<String> = emptyList(),
                                val resolved:IinMatch? = null, val conflict:Boolean=false)
    private fun identity(rows:List<Card>, main:Card, probe:Map<String,Any?>, tail:String):Decision {
        val root=base(main.name)
        val human=probe["human"]==true
        val bank=probe["bank"] as? String ?: ""
        if(human || bank.isNotEmpty()){
            val label=if(human) "人社" else if(bank=="仪征农商") "仪征农商行" else bank
            val place=if(human) probe["issueAreaName"] as? String ?: "" else ""
            val simple="$root($label)"
            val remote=place.isNotBlank() && !place.startsWith(root) && !root.startsWith(place)
            val name=if(remote) "$simple($place)" else simple
            val declared=rows.filter{label in it.tags}
            val local=if(place.isEmpty()) null else declared.find{ r->
                r.tags.drop(1).any{it in place} || (base(r.name).startsWith(root) && base(r.name)!=root && base(r.name).drop(root.length) in place)
            }
            val exact=local ?: declared.find{it.name==name} ?: declared.find{it.name==simple} ?: declared.firstOrNull{!human}
            // 表头 1.4。仅检索行不得作为自动卡名，联名银行的渠道仍按银行匹配。
            if (!human && exact?.catalogOnly==true)
                return Decision(resolved=IinMatch(main,simple,ids=exact.ids,extra=exact.extra))
            val display=local?.name ?: if(human) name else exact?.name ?: name
            val match=if(human && exact==null) {
                // 只补充河北省级入口，不套用保定专属入口。
                val regional=if((probe["issueAreaCode"] as? String).orEmpty().startsWith("13"))
                    rows.filter{"人社" in it.tags && it.area.startsWith("河北省")}.flatMap{it.ids}
                        .filter{"仅限河北社保卡" in sources.getValue(it).note}
                    else emptyList()
                IinMatch(main,display,ids=(main.human+regional).distinct(),extra=main.humanExtra)
            } else IinMatch(exact?:main,display)
            return Decision(resolved=match)
        }
        val marks=(probe["marks"] as? List<*>)?.filterIsInstance<String>().orEmpty()
        // 表头 2.4、2.5。只细分上海单标，两个不同的交通部文件必须均命中。
        if(main.iin=="31047700" && "单标" in marks) {
            val suffix=when {
                probe["transit1001"]==true && probe["transit1002"]==true -> "70"
                "双应用" in marks -> "申城通"
                else -> "疑似苹果"
            }
            val row=rows.first{it.name=="上海(单标)-$suffix"}
            return Decision(resolved=IinMatch(row))
        }
        val allowed=rows.filterNot{it.catalogOnly || "人社" in it.tags}
        if(main.iin=="31048312" && tail.startsWith("9000")){
            allowed.firstOrNull { it.seg=="9000" }?.let { return Decision(resolved=IinMatch(it,matchedSeg="9000")) }
        }
        val supported=allowed.filter { r->r.seg.isEmpty() || r.seg.split('/','／').any { k->k.isNotEmpty() && tail.startsWith(k) } }
        fun segments(r:Card)=r.seg.split('/','／').filter { it.isNotBlank() && tail.startsWith(it) }
        val longest=supported.maxOfOrNull { r->segments(r).maxOfOrNull { it.length } ?: 0 } ?: 0
        val specific=if(longest>0) supported.filter { r->segments(r).any { it.length==longest } } else emptyList()
        val compatible=specific.filterNot { r->
            r.tags.any { t->levels.any { g->t in g && t !in marks && marks.any { it in g } } }
        }
        // A feature on a generic row cannot outrank an unambiguous, compatible product range.
        if(compatible.isNotEmpty() && compatible.all { it.name==compatible.first().name })
            return Decision(resolved=IinMatch(compatible.first(),matchedSeg=tail.take(longest)))
        val featureRows=if(compatible.isNotEmpty()) compatible else if(specific.isEmpty()) supported else emptyList()
        for(group in levels){
            val hit=featureRows.filter{r-> r.tags.any{it in group} && r.tags.all{it in marks}}
            val count=hit.maxOfOrNull{it.tags.size} ?: continue
            val best=hit.filter{it.tags.size==count}
            if(best.all{it.name==best.first().name}) return Decision(resolved=IinMatch(best.first(),
                matchedSeg=if(compatible.isNotEmpty()) tail.take(longest) else ""))
            return Decision(best,best.first().tags.filter{t->best.all{t in it.tags}})
        }
        if(specific.isNotEmpty() && compatible.isEmpty())
            return Decision(features=marks.filter { it in setOf("单标","双标","三标") },conflict=true)
        val pool=supported.filterNot{r->r.tags.any{t->levels.any{g->t in g && g.any{it in marks} && t !in marks}}}
        if(pool.isNotEmpty() && allowed.all{it.name==pool.first().name}) return Decision(resolved=IinMatch(pool.first()))
        if(pool.none{it.seg.isNotEmpty()}) {
            // 没有明确号段时只保留“未定”特征，不借用别的号段名称或渠道。
            val observed=levels.firstOrNull { group->allowed.any { r->r.tags.any { it in group } && r.tags.all { it in marks } } }
            if(observed!=null) return Decision(pool,observed.filter { mark->
                mark in marks && allowed.any { r->mark in r.tags && r.tags.all { it in marks } }
            })
        }
        return Decision(pool,marks.filter{it in listOf("单标","双标","三标")})
    }
    fun matchIinTable(no:String,probe:Map<String,Any?>?=null):IinMatch? {
        val d=digits(no)
        val group=byIin[d.take(8)].orEmpty()
        if(group.isEmpty() && allCards.any { it.iin==d.take(8) && it.issuer=="114514" }) return null
        val rows=if(probe==null) group.filter { it.searchable } else group
        val issuer=(probe?.get("issuer") as? String)?.let { issuers[it] }
        fun fromIssuer():IinMatch? {
            val r=issuer ?: return null
            val row=if("人社" in r.tags && probe?.get("human")!=true)
                byIin.getValue(r.iin).firstOrNull { it.seg.isBlank() && "人社" !in it.tags } ?: r else r
            return IinMatch(row)
        }
        if(rows.isEmpty()) return fromIssuer()
        if(rows.none { it.seg.isBlank() } && allCards.any { it.iin==rows.first().iin && it.seg.isBlank() && it !in rows }
            && rows.none { it.seg.split('/','／').any { seg->seg.isNotEmpty() && d.drop(8).startsWith(seg) } }) return fromIssuer()
        val main=rows.find{it.yellow && it.seg.isEmpty()} ?: rows.find{it.seg.isEmpty()} ?: rows.first()
        val decision=if(probe==null) Decision(rows.filterNot{it.catalogOnly}) else identity(rows,main,probe,d.drop(8))
        decision.resolved?.let{return it}
        // 手输或读卡无法唯一判定时才进入号段匹配。
        val tail=d.drop(8)
        val hits=mutableListOf<Card>()
        var length=0
        for(r in decision.pool) for(k in r.seg.split('/','／')){
            if(k.isBlank() || k.length<length || !tail.startsWith(k))continue
            if(k.length>length){length=k.length;hits.clear()}
            hits.add(r)
        }
        val segment=tail.take(length)
        if(hits.isNotEmpty() && (main.iin=="31048800" || hits.all{it.name==hits.first().name}))
            return IinMatch(hits.first(),matchedSeg=segment)
        if(!decision.conflict && issuer!=null && hits.isEmpty()) return fromIssuer()
        if(!decision.conflict && probe!=null && hits.isEmpty() && !main.searchable && main.seg.isEmpty()) return IinMatch(main)
        val root=hits.map{base(it.name)}.distinct().singleOrNull() ?: base(main.name)
        val fallback=rows.find{it.name==root} ?: main
        if(probe==null)return IinMatch(fallback,root,segment)
        val pending=root+decision.features.joinToString(""){"($it)"}
        val r=rows.find{it.name==pending && (it.seg.isEmpty() || it.seg.split('/','／').any{k->k.isNotEmpty() && tail.startsWith(k)})} ?: fallback
        val possible=hits.ifEmpty{decision.pool}
        val common=possible.firstOrNull()?.let{first->(first.ids+first.extra).filter{id->
            possible.all{id in it.ids || id in it.extra}
        }}.orEmpty()
        return IinMatch(r,"$pending-未定",segment,true,common,emptyList())
    }
    private fun rowOf(r:Card,id:Int,match:IinMatch?=null):C {
        val ch=sources[id]
        val m=meta[id]
        val seg=match?.matchedSeg.orEmpty()
        val scope=seg.ifBlank{if(match?.isFallback==true) "" else r.seg}
        val note=if(seg.isNotBlank() && match?.isFallback!=true && r.append) "${r.iin}$seg 对应 ${r.area}" else ""
        return (ch?.let{C.from(it)} ?: C()).apply {
            this.id="${r.index}-$id"; networkStatus=r.status; province=r.province;city=match?.name?:r.name
            iin=listOf(r.iin)
            iinRaw=if(scope.isNotBlank()) "${r.iin}\n($scope)" else if(ch?.iin?.size==1) ch.iinRaw else r.iin
            app=m?.app ?: "无"; min=ch?.min ?: "无"; category=m?.category ?: "无"
            placeholder=ch==null; closed=m?.closed==true; fallback=match?.isFallback==true
            tableSeg=seg; tableIin=r.iin; districtArea=if(r.append) r.area else ""
            this.note=listOfNotNull(m?.hint,ch?.note,note).filter{it.isNotEmpty()}.joinToString("；")
            payTags=payTags(this)
        }
    }
    // 渠道限定号段独立判断，不能改变已确认卡名。
    private fun permits(id:Int,t:IinMatch,d:String,probe:Map<String,Any?>?):Boolean {
        val n=sources.getValue(id).note
        val rule=meta.getValue(id)
        val tail=d.drop(8)
        if(tail.isNotEmpty() && rule.prefix.isNotEmpty() && rule.prefix.none{tail.startsWith(it)||it.startsWith(tail)})return false
        if(rule.deny.any{tail.startsWith(it)} || rule.blocked.any{d.startsWith(it)})return false
        if(probe==null)return true
        val marks=probe["marks"] as? List<*> ?: emptyList<String>()
        if("仅限含岭南通应用" in n && !("除广州外" in n && t.iin=="31048703") && "岭南通" !in marks)return false
        if("仅限含深圳通应用" in n && "深圳通" !in marks)return false
        if("仅广州支持单标" in n && t.iin!="31048703" && "单标" in marks)return false
        if(probe["housing"]!=true && "仅限含住建部应用" in n)return false
        if(probe["cardType"]=="13" && "卡类13除外" in n)return false
        if(probe["virtual"]==true && ("虚拟卡除外" in n || "虚拟卡暂时无法" in n))return false
        if(probe["human"]!=true && (probe["bank"] as? String).isNullOrEmpty() && marks.any{(it=="单标"||it=="双标") && "${it}除外" in n})return false
        return true
    }
    // 卡面只从已确定的同名行取值，不参与卡名或渠道筛选。
    fun faceName(no:String,probe:Map<String,Any?>):String {
        val hit=matchIinTable(no,probe) ?: return ""
        val social=probe["human"]==true
        val row=hit.card
        val tail=digits(no).takeIf { it.startsWith(row.iin) }.orEmpty().drop(8)
        val face=byIin[row.iin].orEmpty().filter { it.name==row.name }
            .flatMap { r->r.seg.split('/','／').filter { it.isNotEmpty() && tail.startsWith(it) }.map { it.length to r.face } }
            .maxByOrNull { it.first }?.second ?: row.face
        if(face.isNotBlank() && (!social || "人社" in row.tags)) return face
        val place=if(social) (probe["issueAreaName"] as? String).orEmpty().ifBlank { base(row.name) } else base(row.name)
        return place+(if(social) "居民服务一卡通" else "交通一卡通")
    }
    fun matchCardNo(no:String,probe:Map<String,Any?>?=null):List<C> {
        val d=digits(no)
        val t=matchIinTable(d,probe) ?: return emptyList()
        val available=if(probe==null) t.ids else (t.ids+t.extra).distinct().sorted()
        val ids=available.filter{permits(it,t,if(d.startsWith(t.iin)) d else t.iin,probe)}
        return ids.ifEmpty{listOf(0)}.map{rowOf(t.card,it,t)}
    }
    private fun paid(c:C,key:String)=when(key){
        "digital"->c.digital; "union"->c.union; "alipay"->c.alipay; "wechat"->c.wechat; "other"->c.other.isNotBlank(); else->false
    }
    fun filterRows(list:List<C>,o:SearchOpts):List<C> {
        val amounts=o.mins.map{minTiers.toMap()[it] ?: it}
        return list.filter { c->(o.pays.isEmpty() || o.pays.any{paid(c,it)}) &&
            (o.cats.isEmpty() || o.cats.any { inCategory(c,it) }) && (amounts.isEmpty() || tidy(c.min) in amounts) }
    }
    private fun hit(r:Card,key:String)=r.aliases.any{norm(it)==key}
    fun hasArea(province:String,area:String)=cards.any{(province.isBlank()||norm(it.province)==norm(province)) && hit(it,norm(area))}
    private val reverse by lazy {
        cards.flatMap{r->r.ids.map{it to r.index}}.groupBy({it.first},{it.second})
    }
    private fun resolveKeyword(pool:List<Card>,term:String,channelHits:MutableSet<Int>,directHits:MutableSet<Int>):List<Card> {
        if(term.isEmpty())return pool
        val exact=pool.filter{norm(it.name)==term}
        if(exact.isNotEmpty())return exact
        val numeric=term.all{it in '0'..'9'}
        val amount=minTiers.drop(1).any{norm(it.second)==term}
        val direct=if(amount)emptyList() else pool.filter{term in norm(it.name) || hit(it,term) || (numeric && !it.catalogOnly && term.length>=4 && term in it.iin+it.seg)}
        direct.forEach{directHits.add(it.index)}
        val pay=when(term){"数字人民币"->"digital";"银联","银联/云闪付","云闪付"->"union";"支付宝"->"alipay";"微信"->"wechat";else->""}
        val indices=hashSetOf<Int>()
        for((id,c) in sources){
            val m=meta.getValue(id)
            val ok=if(amount)norm(c.min)==term else (pay.isNotEmpty() && paid(C.from(c),pay)) || term in norm(m.app+" "+c.other+" "+m.category+" "+groupFor(c.id.toString(),m.category))
            if(ok && id in reverse){
                channelHits.add(id)
                indices.addAll(reverse[id].orEmpty())
            }
        }
        return pool.filter{it.index in directHits || it.index in indices}
    }
    fun search(o:SearchOpts):List<C> {
        val kw=norm(o.keyword);val p=norm(o.province)
        if(kw=="114514") {
            if(!ReaderMode.persistent) return emptyList()
            return filterRows(allCards.filter { !it.searchable }.map { r ->
                rowOf(r,0).apply { city=r.name+"("+r.status+")"; note=r.status; iinRaw=r.iin }
            },o)
        }
        val number=kw.replace("-","")
        if(o.cardno.isNotBlank() || Regex("[0-9]{8,}").matches(number))return filterRows(matchCardNo(o.cardno.ifBlank{number}),o)
        var area=norm(o.area);var term=kw
        if(kw.isNotBlank() && p.isBlank() && area.isBlank() && kw in areas){area=kw;term=""}
        var pool=cards.filter{p.isEmpty() || norm(it.province)==p}
        // 表头第 8 条对文字输入和区县选择使用同一范围。
        val local=if(!(kw.isNotEmpty() && pool.any{norm(it.name)==kw}) && (p.isEmpty() || p=="浙江")) Regex("(?:浙江省?)?(?:金华市?)?(婺城区?|金东区?|武义县?|浦江县?|磐安县?|兰溪市?|义乌市?|东阳市?|永康市?)").matchEntire(kw.ifEmpty{area})?.groupValues?.get(1) else null
        if(local!=null)term=""
        val jin=local!=null || p=="浙江" && o.countyName.isNotBlank() && (area=="金华市"||area=="金华"||o.parentCity=="金华市")
        if(jin) {
            val sub=Regex("(婺城|金东)区?").matches(local ?: o.countyName)
            pool=pool.filter{it.iin=="31048805" && (it.name in listOf("金华(人社)","金华(金华银行)") ||
                (sub && it.name in listOf("金华(单标)","金华(双标)")))}
        }else if(p=="重庆" && o.district.isNotBlank()){
            val hits=pool.filter{it.iin=="31049201" && it.seg.isNotBlank() && hit(it,norm(o.district))}
            pool=hits.ifEmpty{pool.filter{it.name=="重庆通卡"}}
        }else if(area.isNotBlank())pool=pool.filter{hit(it,area)}
        val includeEmpty="0" in o.mins || "无" in o.mins
        val seen=hashSetOf<String>()
        val out=mutableListOf<C>()
        val channelHits=hashSetOf<Int>()
        val directHits=hashSetOf<Int>()
        for(r in resolveKeyword(pool,term,channelHits,directHits)){
            if(r.ids.isEmpty() && !includeEmpty && kw.isEmpty() && area.isEmpty() && o.district.isEmpty() && !jin)continue
            for(id in r.ids.ifEmpty{listOf(0)}){
                if(r.index !in directHits && channelHits.isNotEmpty() && id !in channelHits) continue
                if(seen.add("${r.iin}|${r.name}|$id"))out.add(rowOf(r,id))
            }
        }
        return filterRows(out,o)
    }
}
