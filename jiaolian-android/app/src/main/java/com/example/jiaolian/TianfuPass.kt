package com.example.jiaolian

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** FID 1002 is independent of the cash wallet. Store observations, not a stale status. */
data class TianfuPass(val count:Int?,val start:String?,val end:String?) {
    fun status(today:String):String = when {
        start==null || end==null -> "有效期未读到"
        today<start -> "未生效"
        today>end -> "已过期"
        else -> "有效"
    }
    fun display(today:String=SimpleDateFormat("yyyyMMdd",Locale.ROOT).format(Date())):String {
        val period=if(start==null || end==null) "未读到" else "$start-$end"
        return "剩余次数  "+(count?.let { "$it 次" } ?: "未读到")+"\n有效期  "+period+
            (if(start!=null && end!=null) "\n状态  "+status(today) else "")
    }
    companion object {
        fun read(account:String,serial:String,amount:String):Offer? {
            if(serial.length!=16 || account.part(12,20)!=serial || !serial.valid() || !serial.all { it in '0'..'9' })return null
            val first=account.part(20,24)
            val last=account.part(24,28)
            val fmt=SimpleDateFormat("yyyyMMdd",Locale.ROOT).apply { isLenient=false }
            fun validDay(s:String)=s.matches(Regex("(19|20|21)[0-9]{6}")) && runCatching { fmt.parse(s)!=null }.getOrDefault(false)
            val ok=validDay(first) && validDay(last) && first<=last
            val count=amount.takeIf { it.matches(Regex("[0-9A-Fa-f]{8}")) }?.toLongOrNull(16)?.takeIf { it in 0..65534L }?.toInt()
            val pass=TianfuPass(count,first.takeIf {ok},last.takeIf {ok})
            return Offer("天府通次卡",pass.display(),"1002 · SFI 0x15  $account\n1002 · 805C  "+amount.ifBlank { "未读到" },pass)
        }
    }
}
