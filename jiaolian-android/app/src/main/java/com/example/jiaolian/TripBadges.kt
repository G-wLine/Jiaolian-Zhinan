package com.example.jiaolian

/** Only verified card-specific facts (or a remark belonging to this transaction) belong here. */
data class TripBadgeEvidence(
    val transfer:Boolean=false, val monthly:Boolean=false, val transferDiscount:Boolean=false,
    val transferStart:Boolean=false, val newCard:Boolean=false, val remark:String=""
)

internal object TripBadges {
    data class Badge(val glyph:String,val meaning:String)
    private val validStamp=Regex("(19|20|21)[0-9]{6}([01][0-9]|2[0-3])[0-5][0-9][0-5][0-9]")
    fun forRecord(stamp:String,issuerCity:String="",transactionCity:String="",
                  evidence:TripBadgeEvidence=TripBadgeEvidence()):List<Badge> = buildList {
        if(evidence.transfer)add(Badge("🔄","换乘（不论是否享受优惠）"))
        if(evidence.monthly)add(Badge("🈷️","月度累计优惠"))
        if(evidence.transferDiscount)add(Badge("🈹","换乘优惠"))
        if(evidence.transferStart)add(Badge("🏁","换乘优惠起算时间"))
        val home=TransitCodes.tripCity(issuerCity)
        val here=TransitCodes.tripCity(transactionCity)
        if(issuerCity!="0000" && transactionCity!="0000" && home.isNotBlank() && here.isNotBlank() && home!=here)
            add(Badge("🧳","异地用卡"))
        if(validStamp.matches(stamp) && '-' in walletDates(stamp,0,0).issue) {
            val hour=stamp.substring(8,10).toInt()
            if(hour>=23 || hour<4)add(Badge("🌃","夜间用卡"))
            else if(hour<7)add(Badge("🌅","清晨用卡"))
        }
        if(evidence.newCard)add(Badge("🆕 新卡发行","新卡发行"))
        if(evidence.remark.isNotBlank())add(Badge("🗒️","交易备注："+evidence.remark.trim()))
    }
    fun knownBalance(balance:String)=Regex("¥[0-9]+[.][0-9]{2}").matches(balance)
    fun actionIcon(action:String)=when(action) {
        "充值","圈存" -> R.drawable.trip_topup
        "圈提" -> R.drawable.trip_unload
        "补票" -> R.drawable.trip_supplement
        else -> 0
    }
    fun walletIcon(code:String,title:String,credit:Boolean)=when {
        code=="02" && credit || title.startsWith("电子现金圈存") -> R.drawable.trip_topup
        code=="03" && !credit -> R.drawable.trip_unload
        else -> 0
    }
}
