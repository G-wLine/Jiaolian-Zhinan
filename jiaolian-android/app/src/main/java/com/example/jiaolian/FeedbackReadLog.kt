package com.example.jiaolian

/** Only classification escapes an identity-file read. Never keep its data or encode it as hex. */
internal object HolderFieldCheck {
    enum class Result(val label:String) {
        PLACEHOLDER("未写入身份信息"), ABSENT("未找到身份文件"),
        PRESENT("发现非占位身份字段"), UNREADABLE("身份字段无法确认")
    }

    private fun Byte.atBlank() = (toInt() and 0xff) in setOf(0x00, 0x20, 0xff)

    // Standard 0x16 / 0x37-byte layout. Ignore card/class and document-type flags;
    // inspect name and identifier slots only. Other layouts are not assumed blank.
    fun standard(response:ByteArray?):Result {
        if(response==null || response.size<2) return Result.UNREADABLE
        val sw=((response[response.size-2].toInt() and 255) shl 8) or (response.last().toInt() and 255)
        if(response.size==2 && sw in setOf(0x6a82,0x6a81)) return Result.ABSENT
        if(sw!=0x9000 || response.size!=0x37+2) return Result.UNREADABLE
        return if((2 until 54).all { response[it].atBlank() }) Result.PLACEHOLDER else Result.PRESENT
    }

    fun standardLog(label:String,response:ByteArray?):String {
        val result=standard(response)
        val sw=if(response!=null && response.size>=2)
            "%02X%02X".format(response[response.size-2].toInt() and 255,response.last().toInt() and 255)
            else "ERR"
        val summary=when(result) {
            Result.PLACEHOLDER,Result.PRESENT -> {
                checkNotNull(response)
                fun hex(index:Int)="%02X".format(response[index].toInt() and 255)
                // Construct from harmless metadata and constants, not by copying the original payload.
                val safe=hex(0)+hex(1)+"00".repeat(52)+hex(54)+sw
                "返回（已脱敏）：$safe；姓名及证件号码已用 00 占位，不是卡片原值。"
            }
            Result.ABSENT -> "未找到身份文件；无身份值。"
            Result.UNREADABLE -> "身份字段：[占位，无法读取或核实；无原值记录]。"
        }
        return "$label｜状态 $sw｜${result.label}｜$summary"
    }
}

/** In-memory only. These sections hold sanitized values, and may be selected independently. */
internal class FeedbackReadLog private constructor(val sections:List<Section>) {
    data class Section(val label:String,val content:String)
    companion object {
        const val MARKER="IDENTITY_CHECK|"
        fun of(lines:List<String>):FeedbackReadLog? {
            if(lines.isEmpty())return null
            val sections=mutableListOf<Section>()
            lines.forEach { line ->
                if(line.startsWith(MARKER)) {
                    val summary=line.removePrefix(MARKER)
                    sections.add(Section(summary.substringBefore('｜'),summary))
                } else {
                    val apdu=line.split('|',limit=6)
                    if(apdu.size==6 && apdu[0]=="APDU") {
                        val label="${apdu[1]} · ${apdu[2]}"
                        // Banking application PAN and financial responses are not transit card numbers.
                        val bank=apdu[1] in setOf("金融","金融记录")
                        val content=if(bank) apdu.take(5).joinToString("|")+"|[金融应用响应不附带]" else line
                        sections.add(Section(label,content))
                    } else if(line.isNotBlank()) sections.add(Section(line.take(52),line))
                }
            }
            return FeedbackReadLog(sections)
        }
    }
}
