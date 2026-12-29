package com.example.jiaolian

/** Manufacturer hints from activation metadata; never from UID, an AID or a wallet record. */
object CardManufacturers {
    private val fullCode=Regex("[0-9A-Fa-f]{4}")
    private val leadingCode=Regex("^([0-9A-Fa-f]{4})(?=\\s|$)")
    fun normalizedCode(input:String):String=input.trim().takeIf { fullCode.matches(it) }?.lowercase(java.util.Locale.ROOT).orEmpty()
    fun codeFromDisplay(input:String):String=leadingCode.find(input.trim())?.groupValues?.get(1)?.let(::normalizedCode).orEmpty()
    private val chip86 = Regex("^86(?:[0-9A-Fa-f]{2})?(?=\\s|$)")
    fun isChip86(input:String):Boolean=chip86.containsMatchIn(input.trim())
    fun chipCandidates(labels:List<String>):List<String> = labels.filterNot(::isChip86)
    fun rememberExportField(index:Int,input:String):Boolean = index!=8 || !isChip86(input)
    fun display(input:String):String=input.trim().let { original ->
        val code=codeFromDisplay(original)
        if(code.isEmpty()) original else code+original.drop(4)
    }
    // The reader assigns card/chip by layout position, not by code prefix.
    fun nameForCode(input:String,names:Map<String,String>):String =
        names[normalizedCode(input).uppercase(java.util.Locale.ROOT)].orEmpty()
    private val codePattern = Regex("(00|FF|86)[0-9A-F]{2}")
    private val hexPattern = Regex("(?:[0-9A-F]{2}){1,64}")
    data class Result(val card: String = "未知", val chip: String = "未知")
    fun table(lines: Sequence<String>): Map<String,String> = lines.mapNotNull { line ->
        val p = line.split('\t', limit=2)
        if(p.size==2 && codePattern.matches(p[0]) && p[1].isNotBlank()) p[0] to p[1] else null
    }.toMap()

    fun resolve(value: String, names: Map<String,String>): Result {
        val hex = value.trim().replace(Regex("[\\s:-]"), "").uppercase()
        if(!hexPattern.matches(hex)) return Result()
        val size=hex.length/2
        if(size<8)return Result()
        // The two codes cannot share a byte. Always check the 14-byte layout first.
        val used=mutableSetOf<Int>()
        fun pick(vararg offsets:Int):String {
            for(i in offsets) {
                if(i+2>size || used.any { kotlin.math.abs(it-i)<2 }) continue
                val code=hex.substring(i*2,i*2+4)
                val name=names[code]?.takeIf { codePattern.matches(code) } ?: continue
                used.add(i)
                return "${code.lowercase(java.util.Locale.ROOT)} $name"
            }
            return "未知"
        }
        val chip=pick(2,0)
        return Result(card=pick(6,5,4,2),chip=chip)
    }
}
