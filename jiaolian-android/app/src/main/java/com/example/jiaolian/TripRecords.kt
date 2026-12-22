package com.example.jiaolian

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

internal object TripRecords {
    private val stations:Map<String,String> by lazy {
        Gson().fromJson<Map<String,String>>(DataStore.assetText("stations.json"),object:TypeToken<Map<String,String>>(){}.type)
    }
    private val kinds=listOf("初始","进站","出站","进站","出站","消费","消费","补票","补票","充值","充值")
    private fun whenText(t:String):String {
        if(!Regex("(19|20)[0-9]{12}").matches(t))return "时间未核实"
        return t.take(4)+"-"+t.substring(4,6)+"-"+t.substring(6,8)+"  "+t.drop(8).chunked(2).joinToString(":")
    }
    private fun fare(t:String)=if(t=="FFFFFFFF") "未核实" else money(t.toLong(16))
    fun read(query:(String,String)->String):String {
        val rows=mutableListOf<String>()
        val checks=mutableListOf<String>()
        fun record(p:String,i:Int,n:Int,id:String):String {
            val response=query("00B2%02X%s00".format(i,p),"交通记录 $id/$i")
            val sw=response.takeLast(4)
            if(sw!="9000"){
                if(i==1) checks.add("$id · "+when(sw){"6A82"->"文件未找到";"6A83"->"无记录";else->"未读到("+sw.ifEmpty{"ERR"}+")"})
                return ""
            }
            val s=response.dropLast(4)
            if(s.length!=2*n){checks.add("$id/$i · 长度异常 "+s.length/2+" B");return ""}
            if(s.all{it=='0'} || s.all{it=='F'})return ""
            return s
        }
        val rail=record("D4",1,128,"1A")
        if(rail.isNotEmpty()){
            val state=rail.part(14,15)
            if(!rail.startsWith("27017D")) checks.add("1A · 记录头异常")
            else if(state=="01" || state=="02"){
                fun stop(i:Int):String {
                    val city=rail.part(15+2*i,17+2*i)
                    val line=rail.part(85+i,86+i)
                    val num=rail.part(35+8*i,43+8*i)
                    return stations[city+line.padStart(4,'0')+num.takeLast(4)]?.takeIf{num.take(12).all{it=='0'}} ?: "$city / $line / $num"
                }
                val start=rail.part(67,74)
                val end=rail.part(74,81)
                rows.add("●  "+stop(0)+"\n     "+whenText(start)+if(state=="02") "\n│\n○  "+stop(1)+"\n     "+whenText(end) else "\n│  已进站，尚无出站记录")
                if(state=="02" && end<start)checks.add("1A · 出站早于进站")
            } else if(state!="00")checks.add("1A · 未知状态 "+state)
        }
        for(i in 1..10){
            val s=record("F4",i,48,"1E")
            if(s.isEmpty() || s.startsWith("00"))break
            val city=s.part(32,34)
            val line=s.part(10,12)
            val num=s.part(12,14)
            val place=stations[city+line+num]?.takeIf{s.part(9,10)=="01"} ?: "$city / $line / $num"
            val type=kinds.getOrNull(s.take(2).toInt(16)) ?: s.take(2)
            rows.add("●  $type   "+whenText(s.part(25,32))+"\n     "+place+"\n     金额 "+fare(s.part(17,21))+"     余额 "+fare(s.part(21,25)))
        }
        val history=mutableListOf<String>()
        for(i in 1..10){
            val s=record("C4",i,23,"18")
            if(s.isEmpty())break
            history.add(whenText(s.part(16,23))+"   "+fare(s.part(5,9))+"   类型 "+s.part(9,10))
        }
        if(history.isNotEmpty()) rows.add("钱包明细 · 18\n"+history.joinToString("\n"))
        if(rows.isEmpty())rows.add("暂无可显示的交易记录")
        return (rows+checks.distinct()).joinToString("\n\n")
    }
}
