package com.example.jiaolian

/** Editor-only view of a vehicle plate. Storage and exports still use one remark value. */
internal object TripPlateFields {
    private const val provinces="京津冀晋蒙辽吉黑沪苏浙皖闽赣鲁豫鄂湘粤桂琼渝川贵云藏陕甘青宁新"
    private val prefixPattern=Regex("^([$provinces])\\s*([A-Za-z]?)$")
    private val fullPattern=Regex("^([$provinces])\\s*([A-Za-z])?\\s*([A-Za-z0-9]{3,8})\\s*([学警挂港澳领使应急]{0,2})$")
    private val bodyPattern=Regex("^([A-Za-z0-9]{3,8})\\s*([学警挂港澳领使应急]{0,2})$")
    data class Plate(val province:String="",val city:String="",val body:String="",val suffix:String="") {
        fun cells()=listOf(province,city,body,suffix)
        fun joined()=cells().joinToString("") { it.trim() }
    }

    // Do not infer a plate from arbitrary legacy notes. Non-plate text remains in its original field.
    fun split(raw:String):Plate? {
        val text=raw.trim().uppercase(java.util.Locale.ROOT)
        if(text.isEmpty())return Plate()
        prefixPattern.matchEntire(text)?.let {
            return Plate(province=it.groupValues[1],city=it.groupValues[2])
        }
        fullPattern.matchEntire(text)?.let {
            val (_,province,city,body,suffix)=it.groupValues
            if(body.any(Char::isDigit))return Plate(province,city,body,suffix)
        }
        bodyPattern.matchEntire(text)?.let {
            if(it.groupValues[1].any(Char::isDigit))return Plate(body=it.groupValues[1],suffix=it.groupValues[2])
        }
        return null
    }

    fun defaultPrefix(raw:String):Plate = prefixPattern.matchEntire(raw.trim().uppercase(java.util.Locale.ROOT))
        ?.let { Plate(province=it.groupValues[1],city=it.groupValues[2]) } ?: Plate()

    data class Entry(val plate:Plate,val next:Int?=null)

    fun entry(current:Plate,index:Int,raw:String):Entry {
        val text=raw.filterNot(Char::isWhitespace).uppercase(java.util.Locale.ROOT)
        if(text.length>=4 && text.first() in provinces) {
            split(text)?.takeIf{it.body.isNotEmpty()}?.let { return Entry(it,if(it.suffix.isEmpty())3 else null) }
        }
        fun alphaNum(c:Char)=c in '0'..'9' || c in 'A'..'Z'
        fun bodyInput(value:String,plate:Plate):Entry {
            val body=value.takeWhile(::alphaNum).take(8)
            val suffix=value.dropWhile(::alphaNum).filter { it in "学警挂港澳领使应急" }.take(2)
            return Entry(plate.copy(body=body,suffix=suffix.ifEmpty { plate.suffix }),
                if(suffix.isNotEmpty() || body.length==6 && plate.province.isNotEmpty())3 else null)
        }
        return when(index) {
            0 -> {
                val province=text.firstOrNull()?.takeIf{it in provinces}?.toString().orEmpty()
                val plate=current.copy(province=province)
                val tail=text.drop(province.length)
                val city=tail.firstOrNull()?.takeIf{it in 'A'..'Z'}
                when {
                    province.isEmpty() -> Entry(plate)
                    city==null -> Entry(plate,1)
                    tail.length==1 -> Entry(plate.copy(city=city.toString()),2)
                    else -> bodyInput(tail.drop(1),plate.copy(city=city.toString())).let { it.copy(next=it.next ?: 2) }
                }
            }
            1 -> {
                val city=text.firstOrNull()?.takeIf{it in 'A'..'Z'}?.toString().orEmpty()
                val plate=current.copy(city=city)
                if(text.length<=1) Entry(plate,if(city.isEmpty())null else 2)
                else bodyInput(text.drop(city.length),plate).let { it.copy(next=it.next ?: 2) }
            }
            2 -> bodyInput(text,current)
            3 -> Entry(current.copy(suffix=text.filter { it in "学警挂港澳领使应急" }.take(2)))
            else -> Entry(current)
        }
    }

    fun prefixOnly(raw:String):Boolean = prefixPattern.matches(raw.trim())
}
