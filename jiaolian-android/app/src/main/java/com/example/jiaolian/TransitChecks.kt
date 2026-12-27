package com.example.jiaolian

/** Only compare successful responses. A transport error provides no evidence of malformed data. */
internal object TransitChecks {
    fun public15(reply:String)=reply.body(30).takeIf { it.valid() && Regex("[0-9A-F]{60}").matches(it) }.orEmpty()

    fun basic(selected:String, fileReply:String):Set<String> {
        val problems=linkedSetOf<String>()
        val file=public15(fileReply)
        if(fileReply.endsWith("9000") && fileReply.length!=64) problems.add("15长度异常")
        if(selected.isNotEmpty() && selected.length!=60) problems.add("9F0C长度异常")
        val data=file.ifEmpty { selected }
        if(data.length>=56) {
            val number=data.part(10,20).trimStart('0')
            if(!Regex("[0-9]{19}").matches(number)) problems.add("卡号异常")
            if(!Regex("[0-9]{8}").matches(data.take(8))) problems.add("机构代码异常")
            val dates=walletDates(data,20,24)
            if(!dates.issue.contains('-')) problems.add("启用日期异常")
            if(!dates.expiry.contains('-')) problems.add("到期日期异常")
        }
        if(selected.length>=56 && file.isNotEmpty()) {
            if(selected.part(10,20)!=file.part(10,20)) problems.add("卡号不一致")
            if(selected.take(8)!=file.take(8)) problems.add("机构代码不一致")
            if(selected.part(9,10)!=file.part(9,10)) problems.add("启用标识不一致")
            if(selected.part(20,24)!=file.part(20,24)) problems.add("启用日期不一致")
            if(selected.part(24,28)!=file.part(24,28)) problems.add("到期日期不一致")
        }
        return problems
    }

    fun balance(short:String,full:String):Boolean {
        if(short.endsWith("9000") && short.length!=12 || full.endsWith("9000") && full.length!=36) return true
        val data=full.body(16)
        if(data.isEmpty()) return false
        val (actual,max,used,limit)=data.chunked(8).map { it.takeUnless { value -> value=="FFFFFFFF" }?.toLongOrNull(16) }
        return (used!=null && limit!=null && used>limit) || (actual!=null && max!=null && max>0 && actual>max)
    }
}
