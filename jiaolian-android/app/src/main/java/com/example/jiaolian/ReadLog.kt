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
    private fun parse(line:String,full:Boolean):Row {
        val p=line.split('|',limit=6)
        if(p.size!=6 || p[0]!="APDU") return Row(name=if(full || "复位" in line || "historicalBytes" in line) line else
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
        val trip=name.matches(Regex("交通记录 (02|03|04|06|07|08|09|0B|0C|10|11|12|17|18|19|1A|1D|1E|1F)/[0-9]+")) &&
            command.matches(Regex("00B2[0-9A-F]{2}(14|1C|24|34|3C|44|4C|5C|64|84|8C|94|BC|C4|CC|D4|EC|F4|FC)[0-9A-F]{2}")) &&
            response.matches(Regex("[0-9A-Fa-f]+"))
        return Row(cat,name,code,flag+code,color,command,
            if(!full && code=="→") "发送: [已隐藏]" else send,
            if(!full && !trip && response.length>4 && !response.startsWith("[已隐藏]")) hidden else recv)
    }

    private fun aid(row:Row):String? {
        if(row.info || row.statusCode!="9000" || row.cat in setOf("PSE","PPSE") || row.name.contains("SSSE",ignoreCase=true)) return null
        val m=select.matchEntire(row.command.uppercase()) ?: return null
        val length=m.groupValues[1].toInt(16)*2
        val payload=m.groupValues[2]
        return payload.take(length).takeIf { length in 10..32 && (payload.length==length || payload.length==length+2) }
    }

    fun view(raw:String,full:Boolean=false):View {
        val lines=raw.lineSequence().filter(String::isNotBlank).toList()
        val ppseLines=lines.filter { it.startsWith("PPSE ") }
        val ppse=if(full) ppseLines.joinToString("\n") else ppseLines.lastOrNull().orEmpty()
        val rows=lines.filterNot { it.startsWith("PPSE ") }.map { parse(it,full) }
        val hits=linkedMapOf<String,Row>()
        for(row in rows) aid(row)?.let { if(it !in hits) hits[it]=row }
        val names=hits.values.joinToString(", ") { it.name }
        val cats=hits.values.map { it.cat }.filter(String::isNotBlank).distinct().joinToString(", ")
        val head=listOf(ppse,"命中项(${hits.size}): $names || 归类: $cats").filter(String::isNotBlank).joinToString("\n")
        return View(rows,head)
    }
}
