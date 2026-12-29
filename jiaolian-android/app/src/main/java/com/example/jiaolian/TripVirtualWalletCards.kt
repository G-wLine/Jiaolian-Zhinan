package com.example.jiaolian

import com.google.gson.JsonParser

/** Original names come from the public card selector; checked wallet rows add brands without replacing them. */
internal object TripVirtualWalletCards {
    data class Choice(val brand:String,val names:List<String>,val count:Int)
    private data class Variant(val iin:String,val main:String,val brand:String,val name:String)
    private data class Catalog(val counts:Map<String,Int>,val brands:List<String>,val variants:List<Variant>,val original:List<Variant>)
    private val catalog by lazy {
        runCatching {
            val obj=JsonParser.parseString(DataStore.assetText("trip-virtual-wallet-cards.json")).asJsonObject
            val counts=obj.getAsJsonObject("brandCount").entrySet().associate { it.key to it.value.asInt }
            val brands=obj.getAsJsonArray("virtualWalletBrands").map { it.asString }.distinct()
            val original=obj.getAsJsonArray("variants").toList()
            val checked=obj.getAsJsonArray("walletSheetAdditions")?.toList().orEmpty()
            fun decode(rows:List<com.google.gson.JsonElement>)=rows.map { row->
                val a=row.asJsonArray
                Variant(a[0].asString,a[1].asString,a[2].asString,a[3].asString)
            }
            Catalog(counts,brands,decode(original+checked),decode(original))
        }.getOrElse { Catalog(emptyMap(),emptyList(),emptyList(),emptyList()) }
    }
    private fun base(cardName:String)=TripExport.card(cardName).substringBefore('(').substringBefore('（').trim()
    fun options(cardNumber:String,cardName:String):List<Choice> {
        val prefix=cardNumber.take(8).takeIf { cardNumber.matches(Regex("[0-9]{8,32}")) }
        val unqualified=base(cardName)
        val canonical=if(unqualified=="武汉通" && (prefix==null || prefix=="31051400"))"武汉" else unqualified
        if(canonical.isBlank())return emptyList()
        val matched=catalog.variants.filter { it.main==canonical && (prefix==null || prefix==it.iin) }
        val published=if(prefix==null && matched.map(Variant::iin).distinct().size>1)emptyMap()
            else matched.groupBy(Variant::brand)
        // Wuhan keeps its individually confirmed list. Other card families use only their
        // existing variants plus the confirmed additions keyed by IIN and unqualified name.
        val wuhan=canonical=="武汉" && (prefix==null || prefix=="31051400")
        val available=if(wuhan)catalog.brands else published.keys.toList()
        return available.distinct().map { brand->
            val names=published[brand].orEmpty().map(Variant::name).distinct()
            Choice(brand,names.ifEmpty { listOf("$canonical($brand)") },catalog.counts[brand] ?: 0)
        }.sortedByDescending { it.count }
    }
    // A published, exact wallet-qualified official name can identify a virtual product.
    // The IIN or a synthesized brand candidate alone must never classify an ordinary card.
    fun isPublishedVariant(cardNumber:String,officialName:String):Boolean {
        if(!cardNumber.matches(Regex("[0-9]{8,32}")))return false
        val clean=TripExport.card(officialName)
        return catalog.original.any { it.iin==cardNumber.take(8) && it.name==clean }
    }
    fun seed(cardNumber:String,cardName:String):String {
        val choices=options(cardNumber,cardName)
        if(choices.isEmpty())return TripExport.card(cardName)
        val clean=TripExport.card(cardName)
        if(choices.any { clean in it.names })return clean
        return base(choices.first().names.first())
    }
    fun matches(choice:Choice,query:String):Boolean {
        val q=query.trim()
        return q.isEmpty() || choice.brand.contains(q,ignoreCase=true) ||
            choice.names.any { it.contains(q,ignoreCase=true) }
    }
}
