package com.example.jiaolian

internal object TripDetailsDisplay {
    private val codeAndName=Regex("^([^ ]+) ([0-9A-F]+)\\(([^()]*)\\)(.*)$")
    private val namesInHeader=Regex("(交易类型|辅助类型) ([0-9A-F]{2})\\(([^()]*)\\)")
    private val moneyAndHex=Regex("^(交易金额|出闸交易金额|余额) ([^()]+) \\(([0-9A-F]+)\\)$")
    private fun stripCurrency(s:String)=s.removePrefix("+").removePrefix("¥")
    private fun stamp(date:String,time:String)=if(date.matches(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")) &&
        time.matches(Regex("[0-9]{2}:[0-9]{2}:[0-9]{2}"))) "$date $time" else ""
    private data class Context(
        val points:List<TripPoint> = emptyList(), val current:TripPoint?=null,
        val amount:String="",val balance:String="",val roles:Set<String> = emptySet(),
        val mode:String="",val dateTime:String=""
    )
    private fun render(raw:String,c:Context):String {
        val cities=c.points.map { it.city }.toSet()
        val times=(c.points.map { stamp(it.date,it.time) }+c.dateTime).filter(String::isNotBlank).toSet()
        val places=c.points.map { it.station }.filter(String::isNotBlank).toSet()
        val routes=c.points.map { it.route }.filter(String::isNotBlank).toSet()
        val location=c.current?.let { listOf(it.route,it.station).filter(String::isNotBlank).joinToString(" · ") }.orEmpty()
        return raw.lineSequence().joinToString("\n") { line ->
            val field=codeAndName.matchEntire(line)?.let { m->
                val (label,code,name,tail)=m.destructured
                val repeated=when {
                    label=="城市" || label.endsWith("城市代码") -> name in cities
                    label=="时间戳" || label.endsWith("时间") -> name in times
                    label=="线路和站点" -> name==location || name in places || name in routes
                    label.endsWith("站点") || label=="终端号" -> name in places
                    label.endsWith("线路号") -> name in routes
                    label=="交易状态" -> name.removePrefix("已") in c.roles
                    else -> false
                }
                if(repeated) "$label $code$tail" else null
            }
            val money=moneyAndHex.matchEntire(line)?.let { m->
                val (label,value,hex)=m.destructured
                val visible=if(label=="余额")c.balance else c.amount
                if(visible.isNotBlank() && value.trim()==stripCurrency(visible)) "$label $hex" else null
            }
            // 1E transaction type is a field in its own right, not a duplicate of the timeline icon.
            val rendered=field ?: money ?: if(line.startsWith("SFI 0x1E  交易类型 ")) {
                line.replaceFirst("  交易类型 ","\n交易类型 ").replaceFirst("  辅助类型 ","\n辅助类型 ")
            } else if(line.startsWith("SFI"))namesInHeader.replace(line) { m->
                val (label,code,name)=m.destructured
                if((label=="交易类型" && name in c.roles) || (label=="辅助类型" && name==c.mode)) "$label $code" else m.value
            } else line
            if(rendered.startsWith("终端号 ")) rendered.replaceFirst("终端号 ","PSAM号 ") else rendered
        }
    }
    fun journey(item:Journey,point:TripPoint?,raw:String):String {
        val first=item.points.firstOrNull()
        val roles=buildSet {
            if(item.points.size>1) item.points.map { it.role }.filter(String::isNotBlank).forEach { add(it) }
        }
        val visibleMoney=point!=null && point===first
        return render(raw,Context(item.points,point,if(visibleMoney)item.amount else "",if(visibleMoney)item.balance else "",roles,
            first?.let { Transport.brand(it,item.mode)?.label }.orEmpty().ifBlank { if(first?.jinhuaBrt==true) TripExport.JINHUA_VENDING_SYSTEM else item.title }))
    }
    fun wallet(item:WalletEntry):String=render(item.raw,Context(amount=item.amount,roles=setOf(item.displayTitle.substringBefore(" · ")),
        dateTime=stamp(item.date,item.time)))
}
