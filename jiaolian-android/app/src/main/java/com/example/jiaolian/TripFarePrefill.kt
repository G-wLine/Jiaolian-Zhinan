package com.example.jiaolian

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.math.BigDecimal
import java.math.RoundingMode

/** New situation rules take precedence. Ordinary billed fares fall back to checked old-table rates. */
internal object TripFarePrefill {
    data class Result(val value:String,val ambiguous:Boolean=false)
    internal data class Rule(val id:String,val city:String,val system:String,val value:String,val detail:String)

    private val ruleIndex by lazy {
        val raw=Gson().fromJson<List<List<String>>>(DataStore.assetText("trip-export-situation-rules.json"),
            object:TypeToken<List<List<String>>>(){}.type).orEmpty()
        raw.filter { it.size==5 }.map { Rule(it[0],it[1],it[2],it[3],it[4]) }
            .groupBy { it.city to it.system }
    }
    private val siteCodes by lazy {
        com.google.gson.JsonParser.parseString(DataStore.assetText("trip-tunionfans-choices.json"))
            .asJsonArray[0].asJsonObject.entrySet().associate { it.key to it.value.asString }
    }
    private fun site(city:String)=siteCodes[city.trim()] ?: city.trim().takeIf { it.matches(Regex("[1-8][0-9]{3}")) }
    fun rules(city:String,system:String):List<Rule> =
        if(city.isBlank()) ruleIndex.filterKeys { it.second==system.trim() }.values.flatten()
        else ruleIndex[site(city) to system.trim()].orEmpty()
    fun options(city:String,system:String)=rules(city,system).map { it.value }.distinct()

    private fun money(text:String):Int? =
        text.trim().removePrefix("¥").removePrefix("￥").trim().removeSuffix("元")
            .takeIf { it.matches(Regex("[0-9]{1,6}(?:\\.[0-9]{1,2})?")) }
            ?.toBigDecimalOrNull()?.movePointRight(2)?.toInt()
    private val percent=Regex("^([0-9]+(?:\\.[0-9]+)?)折$")
    private fun ratio(text:String):BigDecimal? = if(text=="基准价")BigDecimal.ONE
        else percent.matchEntire(text)?.groupValues?.get(1)?.toBigDecimal()?.movePointLeft(1)
            ?.takeIf { it.signum()>0 && it<=BigDecimal.ONE }
    private fun rounded(cents:Int,ratio:BigDecimal)=BigDecimal(cents).multiply(ratio)
        .setScale(0,RoundingMode.HALF_UP).toLong()
    private val xiamenSteps=(100..400 step 15).toList()
    private fun isXiamenBrt(system:String)=system in setOf("厦门BRT","厦门快速公交","厦门 BRT")
    private fun onStep(amount:Int,ratio:BigDecimal,offset:Int):Boolean {
        // Invert then check the adjacent possible prices by exact cent rounding; never round the paid amount.
        val expected=BigDecimal(amount).divide(ratio,0,RoundingMode.FLOOR).toLong()
        val first=((expected-offset)/100).coerceAtLeast(if(offset==0)1L else 0L)
        return (maxOf(if(offset==0)1L else 0L,first-1)..first+1).any { i ->
            val base=i*100+offset
            base<=Int.MAX_VALUE && rounded(base.toInt(),ratio)==amount.toLong()
        }
    }

    internal fun matchedLabels(paid:Int,base:Int?,labels:List<String>,xiamen:Boolean,
                               scopedRates:List<Pair<String,Int>> = emptyList()):List<String> {
        val allowed=(scopedRates.map { it.first to BigDecimal(it.second).movePointLeft(2) } +
            labels.distinct().mapNotNull { label -> ratio(label)?.let { label to it } }).distinct()
        fun match(predicate:(BigDecimal)->Boolean)=allowed.filter { predicate(it.second) }.map { it.first }.distinct()
        if(base!=null)return match { rounded(base,it)==paid.toLong() }
        if(xiamen)return match { rate -> xiamenSteps.any { rounded(it,rate)==paid.toLong() } }
        return match { onStep(paid,it,0) }.ifEmpty { match { onStep(paid,it,50) } }
    }

    private val chargedExact=Regex("^扣费([0-9]+(?:\\.[0-9]+)?)元$")
    private val paidExact=Regex("^优惠至([0-9]+(?:\\.[0-9]+)?)元$")
    private val deduction=Regex("^优惠([0-9]+(?:\\.[0-9]+)?)元$")
    private val multiplier=Regex("^扣费([0-9]+(?:\\.[0-9]+)?)倍基准价$")
    private val timed=Regex("^每天([0-9:]+)至([0-9:]+)、([0-9:]+)至([0-9:]+)\\s*(免费|[0-9.]+折)，(?:其[他它])时间段(基准价|[0-9.]+折)$")
    private fun minute(text:String):Int? {
        val fields=text.split(':').mapNotNull(String::toIntOrNull)
        if(fields.size!=2 || fields[0] !in 0..23 || fields[1] !in 0..59)return null
        return fields[0]*60+fields[1]
    }
    private fun stampMinute(stamp:String):Int? {
        val digits=stamp.filter(Char::isDigit)
        return if(digits.length==14)minute(digits.substring(8,10)+":"+digits.substring(10,12)) else null
    }
    private fun verifies(rule:Rule,paid:Int,base:Int?,origin:String?,stamp:String):Boolean {
        if(rule.value.startsWith("同本地") && rule.city!=origin)return false
        val detail=rule.detail.trim().trimEnd('。','；')
        if(detail=="免费")return false // A naked zero debit does not establish entitlement.
        paidExact.matchEntire(detail)?.let { return paid>0 && money(it.groupValues[1])==paid }
        chargedExact.matchEntire(detail)?.let {
            // Zero debit alone could be entry, free ride, or failed deduction; it is not evidence of an anomaly.
            return paid>0 && money(it.groupValues[1])==paid && base!=null && paid>base
        }
        multiplier.matchEntire(detail)?.let {
            return base!=null && rounded(base,it.groupValues[1].toBigDecimal())==paid.toLong()
        }
        deduction.matchEntire(detail)?.let {
            val discount=money(it.groupValues[1]) ?: return false
            return base!=null && discount<=base && base-discount==paid
        }
        timed.matchEntire(detail)?.let { m ->
            val t=stampMinute(stamp) ?: return false
            val windows=(1..4).map { minute(m.groupValues[it]) ?: return false }
            val label=if(t in windows[0] until windows[1] || t in windows[2] until windows[3])
                m.groupValues[5] else m.groupValues[6]
            return if(label=="免费")paid==0 else base!=null && ratio(label)?.let { rounded(base,it)==paid.toLong() }==true
        }
        return base!=null && ratio(detail)?.let { rounded(base,it)==paid.toLong() }==true
    }

    internal fun evaluate(newRules:List<Rule>,oldLabels:List<String>,system:String,current:String,paid:Int?,
                          base:Int?,origin:String?,stamp:String,scopedOld:String="",scopedRates:List<Pair<String,Int>> = emptyList()):Result {
        if(current !in setOf("基准价","有条件0元") || paid==null) return Result(current)
        val verified=newRules.filter { verifies(it,paid,base,origin,stamp) }.map { it.value }.distinct()
        if(verified.isNotEmpty())return Result(verified.take(2).joinToString(" 或 "),verified.size>1)
        if(paid<=0) {
            // Free/abnormal/entry labels cannot be reconstructed from a bare zero debit.
            val candidates=(newRules.filter {
                it.detail.contains("0元") || it.detail.contains("免费")
            }.map { it.value }+current).distinct()
            return Result(candidates.take(2).joinToString(" 或 "),candidates.size>1)
        }
        val xiamen=isXiamenBrt(system)
        val labels=(listOf(scopedOld)+oldLabels+
            (if(xiamen && origin=="3502")listOf("9折") else emptyList())).distinct()
        val matches=matchedLabels(paid,base,if(scopedRates.isNotEmpty())emptyList() else labels,xiamen,scopedRates)
            .ifEmpty { if(scopedRates.isNotEmpty()) matchedLabels(paid,base,listOf("基准价"),xiamen) else emptyList() }
        if(matches.isNotEmpty())return Result(matches.take(2).joinToString(" 或 "),matches.size>1 ||
            (base==null && matches==listOf("基准价") && ("基准价" to 100) !in scopedRates))
        if(base!=null && base==paid)return Result("基准价")
        val review=labels.filter { it.isNotBlank() && it!="基准价" &&
            (ratio(it)!=null || it.matches(Regex("(?:同本地)?优惠[0-9]+"))) }
        return Result(review.take(2).joinToString(" 或 ").ifBlank { current },true)
    }

    fun suggest(city:String,issuerCity:String,system:String,place:String,current:String,amount:String,
                cardNumber:String="",baseFare:String="",tripStamp:String="",approvalEvidence:Boolean=false):Result {
        val name=system.trim()
        if(name==TripExport.JINHUA_VENDING_SYSTEM)return Result("基准价")
        val selected=TripExport.fareForSystem(name,current,approvalEvidence)
        if(selected!=current)return Result(selected)
        val scoped=TripExportForeignUsage.suggest(city,issuerCity,name,place,current,amount,cardNumber)
            .takeUnless { it==current }.orEmpty()
        val old=TripExportUsageDefaults.options(if(isXiamenBrt(name))"厦门快速公交" else name)
        return evaluate(rules(city,name),old,name,current,money(amount),money(baseFare)?.takeIf { it>0 },
            site(issuerCity),tripStamp,scoped,TripExportForeignUsage.scopedPlainRates(city,issuerCity,name,place,cardNumber))
    }
}
