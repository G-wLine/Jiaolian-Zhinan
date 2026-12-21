package com.example.jiaolian

/** Development log presentation only. Keep raw transport data and reading behavior separate. */
object ReadLog {
    data class Row(
        val cat:String="", val name:String, val statusCode:String="", val status:String="",
        val color:String="#9AA0A6", val command:String="", val send:String="", val recv:String="", val info:Boolean=false
    ) {
        val title get() = listOf(cat,name).filter { it.isNotBlank() }.joinToString("  ")
    }
    data class View(val rows:List<Row>, val summary:String) {
        val count get() = rows.count { !it.info }
        fun clipboard() = (listOf(summary) + rows.map {
            (listOf(it.title) + (if(it.info) emptyList() else listOf(it.status,it.send,it.recv)))
                .filter(String::isNotBlank).joinToString("\n")
        }).filter(String::isNotBlank).joinToString("\n\n")
    }

    private val missing=setOf("6A82","6A83","6A88")
    private val restricted=setOf("6982","6985","受限")
    private val select=Regex("^00A40400([0-9A-F]{2})([0-9A-F]+)$")
    private fun parse(line:String):Row {
        val p=line.split('|',limit=6)
        if(p.size!=6 || p[0]!="APDU") return Row(name=if("复位" in line || "historicalBytes" in line) line else
            line.replace(Regex("(?i)[0-9a-f]{10,}"),"[已隐藏]"),info=true)
        val cat=p[1]; val name=p[2]; val raw=p[3]; val command=p[4]; val response=p[5]
        val code=raw.trim().ifBlank { "ERR" }.uppercase()
        val (flag,color)=when {
            code=="9000" -> "✓" to "#34A853"
            code=="→" || code=="←" -> "" to "#9AA0A6"
            code in missing -> "–" to "#9AA0A6"
            code in restricted || code.startsWith("受限 ") -> "!" to "#F9AB00"
            else -> "✗" to "#FF7043"
        }
        val send=when {
            code=="→" -> response.takeIf(String::isNotBlank)?.let { "发送: $it" }.orEmpty()
            code=="←" || command.isBlank() -> ""
            else -> "发送: $command"
        }
        val recv=if(code=="→" || response.isBlank()) "" else "返回: $response"
        val hidden="返回: [已隐藏]"+code
        return Row(cat,name,code,flag+code,color,command,
            if(code=="→") "发送: [已隐藏]" else send,
            if(response.length>4 && !response.startsWith("[已隐藏]")) hidden else recv)
    }

    private fun aid(row:Row):String? {
        if(row.info || row.statusCode!="9000" || row.cat in setOf("PSE","PPSE") || row.name.contains("SSSE",ignoreCase=true)) return null
        val m=select.matchEntire(row.command.uppercase()) ?: return null
        val length=m.groupValues[1].toInt(16)*2
        val payload=m.groupValues[2]
        return payload.take(length).takeIf { length in 10..32 && (payload.length==length || payload.length==length+2) }
    }

    fun view(raw:String):View {
        val lines=raw.lineSequence().filter(String::isNotBlank).toList()
        val ppse=lines.lastOrNull { it.startsWith("PPSE ") }.orEmpty()
        val rows=lines.filterNot { it.startsWith("PPSE ") }.map(::parse)
        val hits=linkedMapOf<String,Row>()
        for(row in rows) aid(row)?.let { if(it !in hits) hits[it]=row }
        val names=hits.values.joinToString(", ") { it.name }
        val cats=hits.values.map { it.cat }.filter(String::isNotBlank).distinct().joinToString(", ")
        val head=listOf(ppse,"命中项(${hits.size}): $names || 归类: $cats").filter(String::isNotBlank).joinToString("\n")
        return View(rows,head)
    }
}
