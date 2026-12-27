package com.example.jiaolian

import java.util.Locale

/** Called only after selecting the TU electronic cash AID. No bank applications. */
internal object TransitCash {
    private const val fallback="9A039F21039F02069F03069F1A025F2A029F4E149C019F3602"
    private val labels=mapOf("9A" to "日期","9F21" to "时间","9F02" to "交易金额","9F03" to "其他金额",
        "9F1A" to "终端国家","5F2A" to "币种","9F4E" to "商户","9C" to "交易类型","9F36" to "交易序号","9F1C" to "终端号")
    internal fun decode(format:String,data:String):Map<String,String> {
        var i=0
        var pos=0
        val fields=linkedMapOf<String,String>()
        while(i<format.length){
            val start=i
            val first=format.part(i/2,i/2+1).toIntOrNull(16) ?: return emptyMap()
            i+=2
            if(first and 31 == 31) {
                do {
                    val b=format.part(i/2,i/2+1).toIntOrNull(16) ?: return emptyMap()
                    i+=2
                }while(b>=128)
            }
            val key=format.substring(start,i)
            val size=format.part(i/2,i/2+1).toIntOrNull(16) ?: return emptyMap()
            if(key in fields || size==0 || 2*(pos+size)>data.length)return emptyMap()
            i+=2
            fields[key]=data.part(pos,pos+size)
            pos+=size
        }
        return if(pos*2==data.length)fields else emptyMap()
    }
    private fun amount(s:String?)=s?.takeIf { it.matches(Regex("[0-9]{12}")) }?.let { LocalTrips.price(it.toLong()) }
    fun read(history:TripHistory,fci:String,query:(String,String)->String):TripHistory {
        val config=CardSignals.tag(fci,"9F4D").takeIf { it.length==4 }.orEmpty()
        val id=config.take(2).toIntOrNull(16)?.takeIf { it in 1..30 && it!=12 } ?: 11
        val count=config.drop(2).toIntOrNull(16)?.takeIf { it in 1..10 } ?: 10
        fun get(tag:String):String {
            val response=query("80CA"+tag+"00","交通电子现金 "+tag)
            return if(response.endsWith("9000"))CardSignals.tag(response,tag) else ""
        }
        val balance=amount(get("9F79"))
        val format=get("9F4F").ifEmpty { fallback }
        val logs=mutableListOf<WalletEntry>()
        val trips=history.journeys.toMutableList()
        outer@for(file in listOf(id,12)){
            val credit=file==12
            val code="%02X".format(Locale.ROOT,file)
            for(i in 1..(if(credit)10 else count)){
                val cmd="00B2%02X%02X00".format(Locale.ROOT,i,file*8+4)
                val r=query(cmd,"交通记录 $code/$i")
                if(r.isEmpty())break@outer
                val data=r.body()
                if(!data.valid())break
                val fields=decode(format,data)
                val stamp=if(fields["9A"]?.length==6 && fields["9F21"]?.length==6)"20"+fields["9A"]+fields["9F21"] else ""
                val value=if(fields["5F2A"] in listOf(null,"0156"))amount(fields["9F02"]).orEmpty() else ""
                val raw="SFI 0x$code  # $i\n"+if(fields.isEmpty())"原文 $data" else fields.entries.joinToString("\n"){(k,v)->k+" "+labels[k].orEmpty()+" "+v}
                val match=trips.singleOrNull { it.source=="电子现金" && it.stamp==stamp && it.credit==credit && it.amount==value && "SFI 0x$code " !in it.raw }
                if(match!=null && value.startsWith("¥") && stamp.isNotEmpty()) {
                    val selected=match.points.firstOrNull()
                    val points=if(selected==null) match.points else listOf(selected.copy(raw=listOf(selected.raw,raw).filter(String::isNotBlank).joinToString("\n")))+
                        match.points.drop(1)
                    trips[trips.indexOf(match)]=match.copy(raw=match.raw+"\n"+raw,points=points)
                } else logs.add(LocalTrips.entry(if(credit)"电子现金圈存" else "电子现金交易",stamp,code,value,raw,credit))
            }
        }
        return history.copy(journeys=trips,wallet=history.wallet+logs,notes=history.notes+listOfNotNull(balance?.let { "电子现金余额 $it" }))
    }
}
