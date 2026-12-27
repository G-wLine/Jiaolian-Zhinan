package com.example.jiaolian

/** Narrow match for 新城快线 gate records observed in the 黄冈城际铁路 1E transaction area. */
internal object WushiRail {
    const val LINE="武石"
    const val GLYPH="🚅"
    private val stations=mapOf(
        "4110" to "黄冈西", "4111" to "大冶北", "4112" to "黄石北",
        "4113" to "鄂州", "4114" to "葛店南", "4115" to "武汉东"
    )
    data class Stop(val station:String,val gateLabel:String)

    fun decode1E(city:String,mode:Int,role:String,rawRouteStation:String):Stop? {
        if(city!="5330" || mode!=10 || rawRouteStation.length!=14)return null
        val expected=when(role) {"出站"->"15";"进站"->"1A";else->return null}
        if(rawRouteStation.substring(4,6)!=expected)return null
        val station=stations[rawRouteStation.take(4)] ?: return null
        // Preserve the displayed number; don't invent a label for an unknown encoding.
        val gate=rawRouteStation.substring(6,8).takeIf { it.all { c->c in '0'..'9' } }
            ?.toIntOrNull()?.takeIf { it>0 } ?: return null
        return Stop(station,"${gate}号闸机")
    }
}
