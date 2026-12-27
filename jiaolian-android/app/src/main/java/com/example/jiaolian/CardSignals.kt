package com.example.jiaolian

/** 只使用本次已读响应。识别银行时只比对 8/6 位 BIN ，不持久化响应。 */
object CardSignals {
    private val union = linkedMapOf("A000000333010101" to "银联借记","A000000333010102" to "银联贷记","A000000333010103" to "银联准贷记")
    private fun ascii(s:String) = s.chunked(2).map { it.toIntOrNull(16)?.toChar() ?: ' ' }.joinToString("")
    // 仅遍历完整 TLV，既不在字段值内搜索应用号，也不将状态字当作数据。
    private fun fields(response: String, vararg tags: String, direct:Boolean=false): List<Pair<String,String>> {
        val result = mutableListOf<Pair<String,String>>()
        val body = response.uppercase().removeSuffix("9000")
        var complete=false
        fun walk(start: Int, end: Int, depth: Int) {
            if (depth > 8) return
            var pos = start
            fun byte(): Int? {
                if (pos + 2 > end) return null
                pos += 2
                return body.substring(pos - 2, pos).toIntOrNull(16)
            }
            while (pos < end) {
                val begin = pos
                val first = byte() ?: return
                if (first == 0 || first == 255) continue
                if (first and 31 == 31) {
                    do { val part = byte() ?: return } while (part >= 128)
                }
                val tag = body.substring(begin, pos)
                var len = byte() ?: return
                if (len >= 128) {
                    if (len !in 129..130) return
                    val count = len - 128
                    len = 0
                    repeat(count) { len = len * 256 + (byte() ?: return) }
                }
                val stop = pos + 2 * len
                if (stop > end) return
                if (direct || tag in tags) result.add(tag to body.substring(pos,stop))
                if (!direct && first and 32 != 0) walk(pos,stop,depth+1)
                pos = stop
            }
            complete=true
        }
        walk(0,body.length,0)
        if(direct && !complete) result.add("ERR" to "")
        return result
    }

    internal fun fidAid(response: String) = fields(response,"84","4F")
        .firstOrNull { it.second.length in 8..32 }?.second.orEmpty()

    internal fun firstBasic(response:String) = fields(response,"9F0C").firstOrNull()?.second.orEmpty()

    internal fun cityBasic(response: String) = fields(response, "9F0C")
        .map { it.second.take(60) }.firstOrNull { CityUnionInfo.validBasic(it) }

    internal fun binOf(response: String): String {
        for ((_,data) in fields(response,"9F0C")) {
            if (data.length < 8) continue
            val digits = ascii(data.take(16)).takeWhile { it in '0'..'9' }
            if (digits.length >= 6) return digits
            Regex("[0-9]{6,8}").find(data)?.let { return it.value }
        }
        return ""
    }

    internal fun recordBin(response: String): String {
        if (!response.endsWith("9000")) return ""
        val values = fields(response,"5A","57")
        for (tag in listOf("5A","57")) for ((key,value) in values) {
            if (key != tag || value.length > 38) continue
            val digits = if (key == "5A") value.removeSuffix("F") else value.substringBefore('D',"")
            if (digits.length in 12..19 && digits.all { it in '0'..'9' }) return digits.take(8)
        }
        return ""
    }

    internal fun listedApplications(response:String)=fields(response,"4F").map { it.second }.toSet()
    internal fun tag(response:String,key:String)=fields(response,key).firstOrNull()?.second.orEmpty()
    internal fun directFields(hex:String)=fields(hex+"9000",direct=true)
    internal fun ppseRawResponse(session:CardSession):String? =
        session.apduLogs.asSequence().filter { it.startsWith("APDU|PPSE|") }
            .map { it.split('|',limit=6) }
            .firstOrNull { it.size==6 && it[4].startsWith("00A404") }?.get(5)
            ?.takeIf { it.length%2==0 && it.matches(Regex("[0-9A-Fa-f]+")) }

    internal fun directory(session:CardSession):PpseInfo {
        val probes=session.apduLogs.filter { it.startsWith("APDU|") }.map { it.split('|') }
            .filter { it.size>=6 && it[1] in listOf("金融","TUnion","PPSE") && it[4].startsWith("00A404") }
        val entry=probes.firstOrNull { it[1]=="PPSE" }
        val response=entry?.get(5).orEmpty().takeIf { entry?.get(3)=="9000" }.orEmpty()
        val listed=fields(response,"4F").map { it.second }
        val status=probes.associate { p->
            val aid=p[4].part(5,5+(p[4].part(4,5).toIntOrNull(16) ?: 0))
            aid to if(p[1]=="金融" && (p[3].uppercase() in setOf("ERR","6982","6985","6986") || p[3].length<4)) "受限" else p[3]
        }
        val cashResponse=probes.firstOrNull { it[2]=="交通部电子现金" && it[3]=="9000" }?.get(5).orEmpty()
        return PpseInfo(response,entry?.get(3).orEmpty(),listed,status,session.hasTransit,union,cashResponse)
    }
    internal fun hasTransitApp(session:CardSession):Boolean = session.hasTransit || session.apduLogs.any { row ->
        val p=row.split('|',limit=6)
        if(p.size!=6 || p[0]!="APDU" || p[3]!="9000") false
        else {
            val aid=when {
                p[2].startsWith("FID") -> fidAid(p[5])
                p[1]=="TUnion" && p[4].startsWith("00A4040008") -> p[4].part(5,13)
                else -> ""
            }
            aid=="A000000632010105" || aid=="A000000632010106"
        }
    }
    internal fun shanghaiDebitOnly(session:CardSession):Boolean =
        !session.hasTransit && directory(session).shanghaiDebitOnly && session.apduLogs.none { row ->
            val p=row.split('|',limit=6)
            p.size==6 && p[0]=="APDU" && p[2].startsWith("FID") && p[3]=="9000" &&
                fidAid(p[5]).startsWith("A0000006320101")
        }
    fun classify(session: CardSession, area:String, bins:Map<String,String>): Map<String,Any?> {
        val apps = linkedSetOf<String>()
        val counted = linkedSetOf<String>()
        val selected = linkedSetOf<String>()
        val labels = mutableMapOf<String,String>()
        val hits = session.apduLogs.filter { it.startsWith("APDU|") }.map { it.split('|') }
            .filter { it.size >= 6 && it[3] == "9000" }
        var bank = ""
        val transitFids = mutableSetOf<String>()
        var cash = false
        val ppse = directory(session)
        for (p in hits) {
            val name = p[2]
            if (name.startsWith("FID")) {
                val aid=fidAid(p[5])
                when {
                    aid.startsWith("A0000006320101") -> transitFids.add(name.substringAfter("FID").substringBefore("("))
                    listOf("414D544A41564143415244","B0C4C3C5CDA8C7AEB0FC","B0C4C3C5CDA8BBFDB7D6").any{aid.startsWith(it)} -> counted.add("澳门通")
                    aid.startsWith("A000000003869807") -> apps.add("其他住建部")
                }
                continue
            }
            when (p[1]) {
                "金融" -> {
                    selected.add(name)
                    val prefix = session.unionBins[name].orEmpty()
                    val issuer = bins[prefix] ?: bins[prefix.take(6)].orEmpty()
                    if (bank.isEmpty()) bank = issuer
                    labels[name] = when {
                        issuer.isNotBlank() -> issuer + name.removePrefix("银联")
                        prefix.isNotBlank() -> name
                        else -> "空$name"
                    }
                }
                "TUnion" -> if (name == "交通部电子现金") cash = true
                "住建部" -> when {
                    name.startsWith("城市一卡通1-") -> counted.add("住建部")
                    else -> apps.add("其他住建部")
                }
                "羊城通" -> counted.add("岭南通")
                "数字人民币","苏州通","澳门通","龙城通","深圳通" -> counted.add(p[1])
            }
        }
        if(session.local.any { it.id in setOf("xm","metro","ru","cq") } && session.cityUnion==null){
            counted.remove("住建部")
            apps.remove("其他住建部")
        }
        session.local.forEach { counted.add(it.applicationName) }
        if (session.hasOctopus) counted.add("八达通")
        val other = linkedSetOf<String>()
        for ((aid,name) in union) if (ppse.fake(aid) && name !in selected) other.add("假$name")
        for (name in selected) other.add(labels.getValue(name))
        if("住建部" in counted) apps.remove("其他住建部")
        apps.addAll(counted)
        val unidentifiedUnion=ppse.failedUnion + selected.filter { session.unionBins[it].isNullOrEmpty() }
        apps.addAll(ppse.unreadUnion.filterNot { it in selected }.map { "未识别$it" })
        apps.addAll(selected.map { if(it in unidentifiedUnion) "未识别$it" else labels.getValue(it) })
        val marks = mutableListOf(when (counted.size + (if (selected.isEmpty()) 0 else 1)) {0 -> "单标"; 1 -> "双标"; else -> "三标"})
        marks.addAll(counted)
        marks.addAll(other)
        marks.add(when(session.walletDetail?.algorithm) {"01" -> "国密"; "02" -> "双算法"; else -> "国际"})
        marks.add(if (cash) "双应用" else "电子钱包")
        if ("银联借记" in selected) marks.add("金融借记")
        if ("数字人民币" in marks) marks.add("数币")
        if ("住建部" in marks) marks.add("住建")
        return mapOf("human" to (session.ssse?.present == true),"bank" to bank,
            "housing" to apps.any { it.endsWith("住建部") },"issueAreaName" to area,
            "issueAreaCode" to session.ssse?.let{it.issueAreaCode.ifBlank{it.initAreaCode}}.orEmpty(),
            "transit1001" to ("1001" in transitFids), "transit1002" to ("1002" in transitFids),
            "issuer" to session.walletDetail?.issuer.orEmpty(),"marks" to marks,"apps" to apps.toList(),
            "standards" to (counted.toList()+if(selected.isEmpty()) emptyList() else listOf("银联")),
            "unidentifiedUnion" to unidentifiedUnion,"cardType" to session.walletDetail?.cardType,
            "virtual" to (session.walletDetail?.trips?.wuhanVirtual==true))
    }
}
