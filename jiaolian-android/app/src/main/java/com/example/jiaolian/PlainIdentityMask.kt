package com.example.jiaolian

/** Best-effort protection for non-standard cleartext. No identity value leaves this call. */
internal object PlainIdentityMask {
    private const val NOTE="［疑似明文身份信息：对应字段已用占位值替换］"
    private const val ZEROS="［疑似明文身份信息：对应字段已用 00 占位，不是原值］"
    private val labels = listOf("持卡人姓名","持卡人名称","姓名","身份证件号码","身份证号码","身份证号","证件号码",
        "身份证","联系电话","手机号码","手机号","cardholder name","identity number","document number","phone number")
    private val named=Regex(
        """(${labels.sortedByDescending(String::length).joinToString("|",transform=Regex::escape)})[ \t]*[:：=][ \t]*""",
        RegexOption.IGNORE_CASE
    )
    private val nationalId=Regex("(?<![0-9A-Za-z])[0-9]{17}[0-9Xx](?![0-9A-Za-z])")
    private val idRegions=setOf("11","12","13","14","15","21","22","23","31","32","33","34","35","36","37",
        "41","42","43","44","45","46","50","51","52","53","54","61","62","63","64","65","71","81","82")
    private val weights=intArrayOf(7,9,10,5,8,4,2,1,6,3,7,9,10,5,8,4,2)
    private val byteCharsets=listOf(Charsets.UTF_8,java.nio.charset.Charset.forName("GB18030"))
    private data class EncodedLabel(val text:String,val needle:String,val charset:java.nio.charset.Charset)
    private val encodedLabels=byteCharsets.flatMap { charset ->
        labels.flatMap { label -> listOf(":","：","="," :"," ："," =").map { sep ->
            EncodedLabel(label,String((label+sep).toByteArray(charset),Charsets.ISO_8859_1),charset)
        } }
    }.distinctBy { it.needle }
    private val nameField=Regex("姓名|名称|name",RegexOption.IGNORE_CASE)
    private val digitsHex=Regex("(?:[0-9A-Fa-f]{2})+")

    private fun corroboratedId(v:String):Boolean {
        if(v.length!=18 || v.take(2) !in idRegions || v.substring(14,17)=="000")return false
        val y=v.substring(6,10).toInt()
        val m=v.substring(10,12).toInt()
        val d=v.substring(12,14).toInt()
        if(y !in 1880..java.util.Calendar.getInstance().get(java.util.Calendar.YEAR) || m !in 1..12)return false
        val feb=if(y%4==0 && (y%100!=0 || y%400==0))29 else 28
        if(d !in 1..intArrayOf(31,feb,31,30,31,30,31,31,30,31,30,31)[m-1])return false
        return "10X98765432"[weights.indices.sumOf { (v[it]-'0')*weights[it] } % 11]==v.last().uppercaseChar()
    }

    private fun namedValue(label:String,value:String):Boolean {
        if(value.all { it in "*.-0" })return false
        val l=label.lowercase()
        return when {
            l.contains("姓名") || l.contains("名称") || l.contains("name") ->
                value.count(Char::isLetter)>=2 && value.all { it.isLetter() || it in " ·-.\t" }
            l.contains("电话") || l.contains("手机") || l.contains("phone") ->
                value.count(Char::isDigit) in 7..15
            else -> value.count(Char::isDigit)>=4 || value.length in 7..20
        }
    }

    private fun redactText(line:String):String {
        var changed=false
        val matches=named.findAll(line).toList()
        val ranges=matches.mapIndexedNotNull { index,match ->
            val label=match.groupValues[1]
            val start=match.range.last+1
            val end=minOf(matches.getOrNull(index+1)?.range?.first ?: line.length,start+72)
            val value=line.substring(start,end)
                .takeWhile { it.isLetterOrDigit() || it in "·*+.-" || (it in " \t" && nameField.containsMatchIn(label)) }.trimEnd()
            if(namedValue(label,value)) start until start+value.length else null
        }
        var result=ranges.asReversed().fold(line) { output, range ->
            changed=true
            output.replaceRange(range,"[占位]")
        }
        // Do not infer identity from any field which explicitly identifies itself as a card number.
        if(!line.contains(Regex("卡号|卡序列号|应用序列号|card number|card serial",RegexOption.IGNORE_CASE))) {
            result=nationalId.replace(result) { match ->
                if(!corroboratedId(match.value))match.value else { changed=true; "[身份证号占位]" }
            }
        }
        return if(changed) "$result $NOTE" else line
    }

    private fun redactHex(payload:String,allowUnlabelled:Boolean,hasStatusWord:Boolean):String {
        if(payload.length<6 || !digitsHex.matches(payload))return payload
        val count=payload.length/2-if(hasStatusWord)2 else 0 // FeliCa frames have no ISO 7816 status word.
        val data=ByteArray(count) { i->((payload[i*2].digitToInt(16) shl 4) or payload[i*2+1].digitToInt(16)).toByte() }
        val toMask=BooleanArray(count)
        fun mark(start:Int,length:Int) {
            if(start>=0 && start+length<=count) for(i in start until start+length)toMask[i]=true
        }

        val latin=String(data,Charsets.ISO_8859_1)
        if(allowUnlabelled) {
            nationalId.findAll(latin).forEach { if(corroboratedId(it.value))mark(it.range.first,it.value.length) }
        }

        // Match exact labels. Stop at the next separator, or at the next labelled field.
        val candidates=encodedLabels.flatMap { item ->
            generateSequence(latin.indexOf(item.needle,ignoreCase=true)) { start->
                latin.indexOf(item.needle,start+item.needle.length,ignoreCase=true).takeIf { it>=0 }
            }.takeWhile { it>=0 }.map { it to item }.toList()
        }.groupBy { it.first+it.second.needle.length }.values.map { group->group.minBy { it.first } }.sortedBy { it.first }
        for((i,pair) in candidates.withIndex()) {
            val (hit,item)=pair
            var start=hit+item.needle.length
            while(start<count && data[start]==32.toByte())start++
            val fieldEnd=candidates.subList(i+1,candidates.size).firstOrNull { it.first>=start }?.first ?: count
            var end=start
            while(end<fieldEnd && end-start<72 && (data[end].toInt() and 255) !in
                setOf(0,9,10,13,44,59,124,255))end++
            val value=String(data,start,end-start,item.charset)
                .takeWhile { it.isLetterOrDigit() || it in "·*+.-" || (it==' ' && nameField.containsMatchIn(item.text)) }.trimEnd()
            if(namedValue(item.text,value))mark(start,value.toByteArray(item.charset).size)
        }
        data.fill(0)
        if(toMask.none { it })return payload
        return buildString {
            for(i in 0 until count) {
                if(toMask[i])append("00") else append(payload,i*2,i*2+2)
            }
            if(hasStatusWord)append(payload.takeLast(4))
            append(' ').append(ZEROS)
        }
    }

    fun line(line:String):String {
        if(line.startsWith(FeedbackReadLog.MARKER))return line
        val fields=line.split('|',limit=6)
        if(fields.size!=6 || fields[0]!="APDU")return redactText(line)
        val command=fields[4]
        // SFI15 and public serial files have defined card-number fields. Keep those numbers.
        // This exception only affects unlabelled matching; an actual name/ID label is still masked.
        val serialContext=command.startsWith("00B095") || command.startsWith("00B085") ||
            fields[2].contains(Regex("卡号|卡序列号|应用序列号")) || command.startsWith("00A4")
        val raw=fields[5]
        val safe=if(digitsHex.matches(raw))redactHex(raw,!serialContext,fields[1]!="FeliCa") else redactText(raw)
        return if(safe==raw)line else fields.take(5).joinToString("|")+"|"+safe
    }
}

internal class SafeReadLog:ArrayList<String>() {
    override fun add(element:String):Boolean=super.add(PlainIdentityMask.line(element))
}
