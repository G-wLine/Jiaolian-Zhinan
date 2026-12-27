package com.example.jiaolian

/** Mode pictograms are not operator marks. Only identify a merchant from an explicit matched label. */
internal object TripModeIcon {
    data class Icon(val glyph:String,val meaning:String,val vending:Boolean=false)
    private val modes=listOf(
        Icon("◈","未识别消费方式"),Icon("🚇","城市轨道交通"),Icon("🚌","公交"),
        Icon("🚢","水上客运"),Icon("🚕","出租车"),Icon("🚗","租赁汽车"),
        Icon("🚲","公共自行车"),Icon("🅿️","停车"),Icon("🚍","长途客运"),
        Icon("⛴️","轮渡"),Icon("🚆","城际铁路"),Icon("✈️","民航"),
        Icon("🛣️","高速公路"),Icon("🚉","市郊铁路"),Icon("🔌","公共充电桩")
    )
    enum class Merchant { CONVENIENCE, FUEL, VENDING }
    fun forPoint(mode:Int,point:TripPoint,merchant:Merchant?=null):Icon {
        if(point.jinhuaBrt) return Icon("","自动售货机",vending=true)
        if(point.brt) return Icon("🚏","快速公交")
        return when(merchant) {
            Merchant.CONVENIENCE -> Icon("🏪","便利店")
            Merchant.FUEL -> Icon("⛽","加油站")
            Merchant.VENDING -> Icon("","自动售货机",vending=true)
            null -> modes.getOrElse(mode) { modes[0] }
        }
    }
}
