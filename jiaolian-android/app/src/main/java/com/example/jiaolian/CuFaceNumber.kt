package com.example.jiaolian

internal object CuFaceNumber {
    private val raw="1251 2260 3000 3120 3130 3180 3410 3500 3620 3622 3640 4511 4630 3150 3100 4100 9000 8300 7300 4620 1380".split(' ').toSet()
    private val prefix=setOf("2142","2154","3160","3250","3511","3220")
    private val tail8=setOf("2144","4111","5240","6710","7309","2300")
    private val width=mapOf("1100" to 9,"2230" to 8,"2253" to 12,"3300" to 8,"5720" to 8,"7100" to 8,"5230" to 8)
    fun serial(s:String)=Regex("[0-9A-F]{16}").matches(s) && !s.all { it=='0' } && !s.all { it=='F' }
    fun city(c:String)=Regex("[0-9]{4}").matches(c) && c!="0000"
    /** Normalize the card-face value. The 16-character rules have a four-character city/type slot. */
    fun serial16(c:String,printed:String):String {
        if(!city(c) || printed.isEmpty()) return ""
        var body=when(c) {
            "2000" -> printed.replace(Regex("^[CUJ]"),"")
            "1130" -> printed.removePrefix("A")
            "4120" -> printed.removePrefix("CA")
            "1500" -> printed.removePrefix("C")
            "4500" -> printed.replace(Regex("^6([0-9A-F]{12})X$"),"\$1")
            else -> printed
        }
        if(c in prefix && body.length==20 && body.startsWith(c)) body=body.drop(4)
        if(body.length==16 && (c in raw || c in prefix || c=="4420" || c=="7190")) body=body.drop(4)
        if(!Regex("[0-9A-F]{1,12}").matches(body)) return ""
        return c+body.padStart(12,'0')
    }
    fun shanghaiDebitFace(c:String,printed:String,eligible:Boolean):String =
        if(eligible && c=="2000" && Regex("[CU]?[0-9]{11}").matches(printed)) "J"+printed.takeLast(11) else printed
    private fun decimal(h:String)=h.toLong(16).toString()
    private fun little(h:String)=decimal(h.chunked(2).asReversed().joinToString(""))
    fun number(c:String,s:String,issuer:String="",shanghai:Boolean=false,sak:String=""):String {
        if(!serial(s)) return ""
        if(issuer=="A000") return little(s.take(8))
        val tail=s.takeLast(8)
        if(c=="2000" || c=="2140") {
            if(c=="2000" && !shanghai) return ""
            val digits=decimal(tail).padStart(10,'0').chunked(2).asReversed().joinToString("")
            val sum=digits.withIndex().sumOf { (i,ch) ->
                val x=(ch-'0')*if(i%2==0) 1 else 2
                if(x>9) x-9 else x
            }
            val letter=when {
                c!="2000" -> ""
                sak in setOf("13","33","53")->"C"
                sak in setOf("20","28","38","58")->"U"
                else->""
            }
            return letter+((10-sum%10)%10)+digits
        }
        if(c in raw) return s
        if(c in prefix) return c+s
        if(c=="2120" || c=="5300") return if(Regex("(3[0-9]){8}").matches(s))
            (if(c=="2120") "3030" else "1031")+s.chunked(2).joinToString("") { it[1].toString() } else ""
        if(c in tail8) return tail
        if(c=="3210") return if(s.startsWith("3210")) tail else ""
        if(c=="6430") return s.takeLast(9)
        if(c=="4501") return s.takeLast(10)
        width[c]?.let { return decimal(tail).padStart(it,'0') }
        return when(c) {
            "1130" -> "A"+s.takeLast(7)
            "4120" -> "CA"+tail
            "4420" -> s.take(8)+little(tail).padStart(8,'0')
            "1160" -> "01000"+decimal(tail)
            "1500" -> "C010000"+decimal(tail)
            "4250" -> "74600"+s.takeLast(6)
            "4500" -> "6"+s.takeLast(12)+"X"
            "7190" -> "71900101"+tail
            "2660" -> if(s.startsWith("2660000100")) decimal(s.takeLast(6)).padStart(8,'0') else ""
            else -> ""
        }
    }
}
