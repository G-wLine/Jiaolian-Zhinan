package com.example.jiaolian

import java.util.Locale

/** Local purses have independent record files. Only decode verified layouts. */
internal object LocalTrips {
    fun price(n:Long)=if(n in 0L until 0xFFFFFFL) money(n,"¥") else "未核实"
    private fun valid(t:String)=Regex("(19|20|21)[0-9]{6}([01][0-9]|2[0-3])[0-5][0-9][0-5][0-9]").matches(t) &&
        '-' in walletDates(t,0,0).issue
    fun entry(title:String,stamp:String,code:String,amount:String,raw:String,credit:Boolean=false):WalletEntry {
        val known=valid(stamp)
        return WalletEntry(title,code,amount,credit,if(known)walletDates(stamp,0,0).issue else "其他记录",
            if(known)stamp.drop(8).chunked(2).joinToString(":") else "时间未核实",stamp,raw)
    }
    private fun time(h:String):String {
        val t=h.toLong(16)
        return listOf(t shr 36,(t shr 32) and 15,(t shr 27) and 31,(t shr 22) and 31,(t shr 16) and 63,(t shr 10) and 63)
            .joinToString("") { it.toString().padStart(2,'0') }.takeIf(::valid).orEmpty()
    }
    fun parse(key:String,rows:List<Triple<String,Int,String>>):TripHistory {
        val items=mutableListOf<WalletEntry>()
        val offers=mutableListOf<Offer>()
        val months=mutableSetOf<String>()
        for((id,i,s) in rows) {
            fun p(a:Int,b:Int)=s.part(a,b)
            fun le(a:Int,b:Int)=p(a,b).chunked(2).reversed().joinToString("").toLong(16)
            val head="SFI 0x$id  # $i\n"
            val raw=head+"原文 "+s
            val name=Transport.rules["modes"]?.get(key).orEmpty()
            when {
                key=="2000" && id=="11" && s.length>=32 -> {
                    val stamp="20"+p(1,6)+"00"
                    val month=stamp.take(6)
                    val n=le(12,14)
                    val count=p(11,12).toInt(16)
                    if(valid(stamp) && n!=65535L && count!=255 && months.add(month)){
                        val threshold=if(month>="202612")9000L else 7000L
                        offers.add(Offer("上海轨道交通 · "+month.take(4)+"年"+month.drop(4)+"月",
                            "卡内累计 "+price(n)+" · "+count+" 次\n"+if(n>=threshold)"已达九折门槛" else "距离九折还需 "+price(threshold-n),
                            head+"时间 "+p(1,6)+"\n终端号 "+p(6,9)+"\n本次金额 "+p(9,11)+"\n累计次数 "+p(11,12)+"\n累计金额 "+p(12,14)+"\n原文 "+s))
                    }
                    items.add(entry("上海地铁",stamp,id,price(le(9,11)),raw))
                }
                key=="2000" && id=="07" && s.length==32 -> {
                    val value=le(4,6)
                    items.add(entry("上海交通卡 · 消费",time(p(10,16)),id,price(if(value>32767)65536-value else value),
                        head+"终端号 "+p(0,4)+"\n交易金额 "+p(4,6)+"\n余额 "+price(le(6,10))+" ("+p(6,10)+")\n时间戳 "+p(10,16)))
                }
                id in listOf("18","10","06") && s.length==46 && valid(p(16,23)) && p(9,10) in listOf("02","03","06","07","09") -> {
                    val tag=p(9,10)
                    val credit=tag=="02" || id=="06"
                    val label=if(credit)"充值" else when(tag){"03"->"圈提";"07"->"修改透支限额";"09"->"复合应用消费";else->"消费"}
                    items.add(entry(label,p(16,23),tag,if(key=="mac"||tag=="07")"" else price(p(5,9).toLong(16)),Transport.raw18(s).replace("0x18","0x$id"),credit))
                }
                key=="xm" && id=="19" && s.startsWith("A1") && s.length>=80 ->
                    offers.add(Offer("厦门e通卡 · 换乘优惠","实际扣款 "+price(le(28,32))+"\n本次优惠 "+price(le(36,40)),raw))
                key=="xm" && id=="19" && s.startsWith("A5") && s.length>=116 ->
                    offers.add(Offer("厦门e通卡 · 地铁","卡内当月累计 "+price(p(54,58).toLong(16)),raw))
                key=="xm" && id=="19" && s.startsWith("A2") && s.length>=52 ->
                    items.add(entry("厦门BRT","",id,price(p(24,26).toLong(16)),raw))
                key=="xm" && id=="19" && s.startsWith("A8") && p(25,27).toLongOrNull()!=null ->
                    items.add(entry("厦门e通卡","",id,price(p(25,27).toLong()),raw))
                key in listOf("3100","3121") && id=="19" && s.length>=46 && p(19,23)!="FFFFFFFF" && i==1 ->
                    offers.add(Offer("$name · 月度累计","卡内累计 "+price(p(19,23).toLong(16)),raw))
                else -> {
                    val title=when {
                        key=="etc" -> when(id){"18"->"终端交易";"19"->"联网收费";else->"收费记录"}
                        id=="19" && p(19,22)=="5A5A4D" -> "郑州地铁"
                        else->name+when(id){"19"->"复合交易";"1A"->"循环记录";"18"->"交易记录";"10"->"异地交易";"08"->"自定义记录";"1F"->"充值记录";else->"业务记录"}
                    }
                    items.add(entry(title,"",id,"",raw))
                }
            }
        }
        return TripHistory(wallet=items.sortedByDescending { it.stamp },offers=offers)
    }
    fun read(key:String,query:(String,String)->String):TripHistory? {
        val rows=mutableListOf<Triple<String,Int,String>>()
        val profiles=Transport.rules.getValue("local")
        outer@for(id in (profiles[key]?:profiles.getValue("cu")).split(" ")){
            for(i in 1..10){
                val cmd="00B2%02X%02X00".format(Locale.ROOT,i,id.toInt(16)*8+4)
                val r=query(cmd,"交通记录 $id/$i")
                if(r.isEmpty())break@outer
                val s=r.body()
                if(!s.valid())break
                rows.add(Triple(id,i,s))
            }
        }
        return if(rows.isEmpty())null else parse(key,rows)
    }
}
