package com.example.jiaolian

/** 目录仅作声明。实际选择状态独立于目录、BIN 及卡名。 */
internal class PpseInfo(response:String, entrySw:String, private val listed:List<String>,
                        private val status:Map<String,String>, transit:Boolean, union:Map<String,String>, cashResponse:String="") {
    val missingDirectory=entrySw=="6A82"
    val denied=status.values.any { it=="受限" }
    private val wallet="A000000632010105"
    private val cashAid="A000000632010106"
    private val names=union+mapOf(wallet to "电子钱包",cashAid to "电子现金")
    private val absent=setOf("6A82","6A81","6283","6999","6985")
    private val errors=linkedSetOf<String>()
    private val extraAids=linkedSetOf<String>()
    private val priorities=mutableMapOf<String,String>()
    // 未读到的银联应用只作为目录声明展示，不计入已识别应用。
    val unreadUnion=if(entrySw=="9000") union.filterKeys { it in listed && status[it]!="9000" }.values.toList() else emptyList()
    val failedUnion=union.filterKeys { it in listed && status[it]!=null && status[it]!="9000" && entrySw=="9000" }.values.toList()
    fun fake(aid:String)=aid in listed && status[aid] in absent
    val shanghaiDebitOnly=entrySw=="9000" && "A000000333010101" in listed &&
        status[wallet]=="6A82" && status[cashAid]=="6A82"
    val cash=when {
        status[cashAid]=="9000" -> {
            val fields=if(cashResponse.endsWith("9000")) CardSignals.directFields(cashResponse.dropLast(4)) else emptyList()
            if(fields.any { it.second.isNotEmpty() } && fields.none { it.first=="ERR" }) "有" else "空"
        }
        fake(cashAid) || (cashAid in listed && status[cashAid] in listOf("6982","6986")) -> "假"
        status[cashAid] in absent && (entrySw=="9000" || entrySw in absent) -> "无"
        else -> "—"
    }
    private fun read(hex:String, at:String)=CardSignals.directFields(hex).also { rows->
        if(rows.any { it.first=="ERR" }) errors.add("$at 的 TLV格式错误")
    }.filterNot { it.first=="ERR" }

    private fun one(rows:List<Pair<String,String>>,tag:String,at:String):String? {
        val hits=rows.filter { it.first==tag }
        if(hits.isEmpty()) errors.add("$at 缺少标签 $tag")
        else if(hits.size>1) errors.add("$at 标签 $tag 重复（${hits.size} 次）")
        return hits.firstOrNull()?.second
    }

    init {
        if(entrySw=="9000") {
            val root=read(response.dropLast(4),"PPSE 顶层")
            val extras=root.map { it.first }.filter { it!="6F" }.distinct()
            if(extras.isNotEmpty()) errors.add("PPSE 顶层多出标签 "+extras.joinToString("、"))
            val fci=one(root,"6F","PPSE 顶层")?.let { read(it,"6F") }
            val aids=mutableListOf<String>()
            if(fci!=null) {
                val dfName=one(fci,"84","6F")
                if(dfName!=null && dfName!="325041592E5359532E4444463031")
                    errors.add("6F 内 84 目录名不符（实际 ${dfName.ifEmpty { "空" }}）")
                val a5=one(fci,"A5","6F")?.let { read(it,"A5") }
                val directory=a5?.let { one(it,"BF0C","A5") }?.let { read(it,"BF0C") }
                if(directory!=null) {
                    val entries=directory.filter { it.first=="61" }
                    if(entries.isEmpty()) errors.add("BF0C 缺少 61 应用条目")
                    for((index,entry) in entries.withIndex()) {
                        val at="第${index+1}个 61 条目"
                        val fields=read(entry.second,at)
                        val aid=one(fields,"4F",at)
                        val label=one(fields,"50",at)
                        val priority=one(fields,"87",at)
                        val repeated=fields.groupingBy { it.first }.eachCount()
                            .filter { it.value>1 && it.key !in setOf("4F","50","87") }.keys
                        if(repeated.isNotEmpty()) errors.add("$at 标签重复："+repeated.joinToString("、"))
                        if(aid!=null && aid.length !in 10..32) errors.add("$at 的 4F 长度错误：${aid.length/2} 字节（应为 5–16）")
                        if(label!=null && label.length !in 8..32) errors.add("$at 的 50 长度错误：${label.length/2} 字节（应为 4–16）")
                        if(priority!=null && !Regex("0[0-9A-F]").matches(priority)) errors.add("$at 的 87优先级无效（实际 ${priority.ifEmpty { "空" }}）")
                        val kernel=fields.firstOrNull { it.first=="9F2A" }?.second
                        if(kernel!=null) {
                            if(kernel.length!=16) errors.add("$at 的 9F2A 长度错误：${kernel.length/2} 字节（当前规则要求 8）")
                            else if(kernel.take(2).toIntOrNull(16) !in 1..7) errors.add("$at 的 9F2A 内核识别号无效（实际 ${kernel.take(2)}）")
                        }
                        if(!aid.isNullOrEmpty()) {
                            aids.add(aid)
                            priorities[aid]=priority.orEmpty()
                        }
                    }
                }
            }
            val duplicates=(if(aids.isNotEmpty()) aids else listed).groupingBy { it }.eachCount()
                .filterValues { it>1 }.keys
            if(duplicates.isNotEmpty()) errors.add("AID重复："+duplicates.joinToString("、"))
            if((transit || status[wallet]=="9000") && wallet !in listed) errors.add("缺少电子钱包")
            if(transit && status[cashAid]=="9000" && cashAid !in listed) errors.add("电子现金未列出")
            for(aid in listed) {
                val sw=status[aid] ?: continue
                val item=names[aid]?.let { "$it（$aid）" } ?: aid
                if(fake(aid)) extraAids.add("$item SELECT $sw")
                else if(sw!="9000") errors.add("$item 选择失败（$sw）")
            }
        } else if(transit && entrySw in absent) {
            errors.add(if(missingDirectory) "6A82(PPSE未找到)" else "PPSE不存在($entrySw)")
        } else if(entrySw.isNotEmpty() && entrySw !in absent) {
            errors.add("选择PPSE失败（$entrySw）")
        }
    }

    val tone=when {
        errors.isNotEmpty() -> "error"
        extraAids.isNotEmpty() -> "warn"
        else -> ""
    }
    private val extraText=if(extraAids.isEmpty()) "" else "多出假 AID："+extraAids.joinToString("、")
    val text=when {
        tone=="error" -> (errors.toList() + listOf(extraText).filter { it.isNotEmpty() }).joinToString("；")
        tone=="warn" -> extraText
        entrySw=="9000" -> "正常"
        entrySw in absent -> "未提供（$entrySw）"
        else -> "未检测"
    }
    val segments:List<Pair<String,String>> =
        (errors.map { it to "error" } + listOf(extraText to "warn").filter { it.first.isNotEmpty() })
            .ifEmpty { listOf(text to "") }
    val log="PPSE "+text+if(listed.isEmpty()) "" else " "+listed.joinToString("，") {
        it+" 优先级 "+(priorities[it] ?: "—")+" SELECT "+(status[it] ?: "未探测")
    }
}
