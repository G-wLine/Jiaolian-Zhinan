package com.example.jiaolian

/** Manufacturer hints from activation metadata; never from UID, an AID or a wallet record. */
object CardManufacturers {
    private val codePattern = Regex("(00|FF|86)[0-9A-F]{2}")
    private val hexPattern = Regex("(?:[0-9A-F]{2}){1,64}")
    data class Result(val card: String = "未知", val chip: String = "未知")
    private data class Layout(val cardOffset: Int, val chipOffset: Int)

    // Offsets in bytes in observed activation payloads, zero-based.
    private val layouts = mapOf(
        8 to Layout(cardOffset = 2, chipOffset = 0),
        12 to Layout(cardOffset = 4, chipOffset = 2),
        13 to Layout(cardOffset = 5, chipOffset = 0),
        14 to Layout(cardOffset = 6, chipOffset = 2)
    )

    fun table(lines: Sequence<String>): Map<String,String> = lines.mapNotNull { line ->
        val p = line.split('\t', limit=2)
        if(p.size==2 && codePattern.matches(p[0]) && p[1].isNotBlank()) p[0] to p[1] else null
    }.toMap()

    fun resolve(value: String, names: Map<String,String>): Result {
        val hex = value.trim().replace(Regex("[\\s:-]"), "").uppercase()
        if(!hexPattern.matches(hex)) return Result()
        val layout = layouts[hex.length / 2] ?: return Result()
        fun label(offset: Int): String {
            val code = hex.substring(offset * 2, offset * 2 + 4)
            if (!codePattern.matches(code)) return "未知"
            return names[code]?.let { "$code $it" } ?: "未知"
        }
        val primary = Result(card = label(layout.cardOffset), chip = label(layout.chipOffset))
        if (hex.length != 28) return primary
        val used = mutableSetOf<Int>()
        if(primary.card != "未知") used.add(6)
        if(primary.chip != "未知") used.add(2)
        fun fallback(value:String, offsets:List<Int>):String {
            if(value != "未知") return value
            for(pos in offsets) {
                if(used.any { kotlin.math.abs(it-pos)<2 }) continue
                val found=label(pos)
                if(found!="未知"){ used.add(pos); return found }
            }
            return value
        }
        return Result(card=fallback(primary.card,listOf(5,4,2)),chip=fallback(primary.chip,listOf(0)))
    }
}
