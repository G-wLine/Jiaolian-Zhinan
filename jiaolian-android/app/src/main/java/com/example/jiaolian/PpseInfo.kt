package com.example.jiaolian

/** 目录仅作声明。实际选择状态独立于目录、BIN 及卡名。 */
internal class PpseInfo(response:String, entrySw:String, private val listed:List<String>,
                        private val status:Map<String,String>, transit:Boolean, union:Map<String,String>) {
    private val wallet="A000000632010105"
    private val cashAid="A000000632010106"
    private val names=union+mapOf(wallet to "电子钱包",cashAid to "电子现金")
    private val absent=setOf("6A82","6A81","6283","6999","6985")
    private val errors=linkedSetOf<String>()
    private val priorities=mutableMapOf<String,String>()
    val denied=union.keys.any { status[it]=="受限" }
    fun fake(aid:String)=aid in listed && status[aid] in absent
    val cash=when {
        status[cashAid]=="9000" -> "有"
        fake(cashAid) -> "假"
        status[cashAid] in absent && (entrySw=="9000" || entrySw in absent) -> "无"
        else -> "—"
    }
    private fun read(hex:String)=CardSignals.directFields(hex).also { rows->
        if(rows.any { it.first=="ERR" }) errors.add("TLV格式")
    }
    private fun one(rows:List<Pair<String,String>>,tag:String):String {
        val hits=rows.filter { it.first==tag }
        if(hits.size!=1) errors.add(tag+if(hits.isEmpty()) "缺失" else "重复")
        return hits.firstOrNull()?.second.orEmpty()
    }
    init {
        if(entrySw=="9000") {
            val root=read(response.dropLast(4))
            val fci=read(one(root,"6F"))
            if(root.size!=1 || one(fci,"84")!="325041592E5359532E4444463031") errors.add("FCI名称或结构")
            val entries=read(one(read(one(fci,"A5")),"BF0C")).filter { it.first=="61" }
            if(entries.isEmpty()) errors.add("61缺失")
            for((_,body) in entries) {
                val fields=read(body)
                val aid=one(fields,"4F")
                val label=one(fields,"50")
                val priority=one(fields,"87")
                if(fields.distinctBy { it.first }.size!=fields.size) errors.add("入口标签重复")
                if(aid.length !in 10..32) errors.add("4F长度")
                if(label.length !in 8..32) errors.add("50长度")
                if(!Regex("0[0-9A-F]").matches(priority)) errors.add("87优先级")
                fields.firstOrNull { it.first=="9F2A" }?.second?.let {
                    if(it.length!=16 || it.take(2).toIntOrNull(16) !in 1..7) errors.add("内核识别号")
                }
                priorities[aid]=priority
            }
            if(listed.distinct().size!=listed.size) errors.add("AID重复")
            if((transit || status[wallet]=="9000") && wallet !in listed) errors.add("缺少电子钱包")
            if(transit && status[cashAid]=="9000" && cashAid !in listed) errors.add("电子现金未列出")
            for(aid in listed) if(fake(aid)) errors.add((names[aid] ?: aid)+"无法选择")
        } else if(transit && entrySw in absent) errors.add("PPSE不存在")
    }
    val text=listed.joinToString("、") { names[it] ?: it }.ifEmpty {
        if(entrySw=="9000" || entrySw in absent) "无" else "—"
    } + if(errors.isEmpty()) "" else "(异常)"
    val log="PPSE命中项 "+text+" "+listed.joinToString("，") {
        it+" 优先级 "+(priorities[it] ?: "—")+" SELECT "+(status[it] ?: "未探测")
    } + if(errors.isEmpty()) "" else " 原因 "+errors.joinToString("、")
}
