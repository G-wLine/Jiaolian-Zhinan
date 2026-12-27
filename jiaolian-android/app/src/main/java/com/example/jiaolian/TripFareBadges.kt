package com.example.jiaolian

/** Verified read-only subsets of Trip Reader 1.7.17-cn; city-specific rules are not JT/T-wide. */
internal object TripFareBadges {
    data class Card(val issuerCity:String="",val cardType:String="")
    private val hex=Regex("[0-9A-F]{96}")
    private val clock=Regex("20[0-9]{12}")
    private val transferExceptions=setOf("5810","8040","5540","5570","7050")

    fun from1E(row:String,stamp:String,validStamp:Boolean,amount:Long?,card:Card):TripBadgeEvidence {
        if(!validStamp || !hex.matches(row))return TripBadgeEvidence()
        val city=row.substring(64,68)
        val kind=row.take(2)
        val aux=row.substring(18,20)
        // Direct 0x16 path, restricted to known locations/media. Do not generalize to ordinary exits.
        val transfer=kind=="16" && aux in setOf("01","02") && city !in transferExceptions &&
            city!="0000" && TransitCodes.tripCity(city).isNotBlank()
        // Changzhou uses an explicit second BCD time in the tail. Match the actual transaction, not a time window.
        val start=city=="3040" && clock.matches(stamp) && row.substring(84,96)==stamp.drop(2)
        // Jinan: local ordinary card, metro, completed debit and the reader's specific debit values.
        val discount=city=="4510" && card.issuerCity==city && card.cardType=="01" && aux=="01" &&
            kind in setOf("02","04") && amount!=null && amount in setOf(0L,60L,120L)
        return TripBadgeEvidence(transfer=transfer,transferDiscount=discount,transferStart=start)
    }
}
