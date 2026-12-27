package com.example.jiaolian

import com.google.gson.Gson
import java.util.Locale

/** Presentation and export defaults only. No inferred label changes ledger amounts or original actions. */
internal object TripRailUpdates {
    data class SystemRule(
        val system:String, val limitMinutes:Int?, val freeUpdateMinutes:Int?,
        val fixedSurchargeCents:Long?, val excludedRouteParts:List<String>,
        val source:String, val freeUpdateSource:String?=null, val note:String="", val effectiveFrom:String?=null
    )
    data class RuleCase(val priority:Int,val key:String)
    data class Dictionary(val labels:Map<String,String>,val remarks:Map<String,String>,
        val headingLabels:Map<String,String>,val cases:List<RuleCase>,val systems:List<SystemRule>)
    private val dictionary by lazy {
        Gson().fromJson(DataStore.assetText("trip-rail-update-rules.json"),Dictionary::class.java)
    }
    enum class Reason(val key:String) {
        OVERSTAY("overstay"), FREE_ENTRY("freeEntry"), PAID_EXIT_UPDATE("paidExitUpdate"),
        EXIT_UPDATE("exitUpdate"), ADD_ENTRY("addEntry");
        val label get()=dictionary.labels.getValue(key)
        val remark get()=dictionary.remarks[key].orEmpty()
        val heading get()=dictionary.headingLabels[key].orEmpty()
    }

    private fun railSystem(point:TripPoint):String {
        if(point.brt || point.jinhuaBrt || point.code.isBlank())return ""
        return TripExport.siteSystem(point.code,1,false,"",Transport.brand(point,1)?.label.orEmpty(),point.route)
    }
    private fun cents(s:String):Long? = s.removePrefix("¥").takeIf {
        it.matches(Regex("[0-9]+(?:[.][0-9]{1,2})?"))
    }?.toBigDecimalOrNull()?.movePointRight(2)?.toLong()
    private fun time(stamp:String):Long? {
        if(!stamp.matches(Regex("[0-9]{14}")) ||
            TripExport.testDate(stamp).isBlank())return null
        val (h,m,s)=listOf(stamp.substring(8,10),stamp.substring(10,12),stamp.substring(12,14)).map(String::toLong)
        if(h>23 || m>59 || s>59)return null
        return 3600*h+60*m+s
    }
    private fun delta(a:String,b:String):Long? {
        if(a.take(8)!=b.take(8))return null
        return (time(b)?:return null)-(time(a)?:return null)
    }
    private fun stamp(p:TripPoint):String = (p.date+p.time).filter(Char::isDigit)
    private fun sameStop(a:TripPoint,b:TripPoint):Boolean {
        val an=a.station.takeUnless { it.startsWith("站点码 ") }.orEmpty()
        val bn=b.station.takeUnless { it.startsWith("站点码 ") }.orEmpty()
        if(an.isNotBlank() && bn.isNotBlank())return an==bn
        if(a.route.isBlank() || a.route!=b.route)return false
        fun key(p:TripPoint)=p.stationCode.ifBlank { p.station.removePrefix("站点码 ") }
            .uppercase(Locale.ROOT).trimStart('0').takeUnless { it.isBlank() || it.all { ch->ch=='F' } }
        return key(a)?.let { it==key(b) }==true
    }
    private fun rule(system:String,points:List<TripPoint>,date:String)=dictionary.systems.singleOrNull {
        it.system==system && (it.effectiveFrom==null || date>=it.effectiveFrom)
    }?.takeUnless { r -> points.any { p -> r.excludedRouteParts.any { it in p.route } } }

    // A close adjacent exit at the same stop can provide a fallback if 1A did not confirm a group.
    // This is an association window, not an operator's passenger time limit.
    private const val CLOSE_EXIT_SECONDS=120L

    fun reasons(history:TripHistory):Map<Journey,Reason> {
        val links=history.displayGroups().filter { it.size==3 }.associateBy { it[1] }
        val rows=history.journeys.sortedBy { it.stamp }
        return buildMap {
            for((i,adjust) in rows.withIndex()) {
                if(adjust.mode!=1 || adjust.action!="补票" || adjust.credit ||
                    time(adjust.stamp)==null || rows.count { it.stamp==adjust.stamp }!=1)continue
                val p=adjust.points.singleOrNull() ?: continue
                val system=railSystem(p)
                if(system.isBlank())continue
                fun compatible(other:Journey,point:TripPoint)=other.mode==1 &&
                    railSystem(point)==system && point.code==p.code
                val linked=links[adjust]
                val nearbyExit=if(linked==null) listOfNotNull(rows.getOrNull(i-1),rows.getOrNull(i+1)).filter { candidate ->
                    val end=candidate.points.lastOrNull() ?: return@filter false
                    end.role=="出站" && compatible(candidate,end) && sameStop(p,end) &&
                        (delta(adjust.stamp,candidate.stamp)?.let { kotlin.math.abs(it) } ?: Long.MAX_VALUE)<=CLOSE_EXIT_SECONDS
                } else emptyList()
                if(nearbyExit.size>1)continue
                val exit=linked?.first() ?: nearbyExit.singleOrNull()
                val exitPoint=exit?.points?.lastOrNull()
                val preceding=rows.getOrNull(if(exit!=null && exit==rows.getOrNull(i-1))i-2 else i-1)
                val openEntry=preceding?.points?.singleOrNull()?.takeIf {
                    it.role=="进站" && compatible(preceding,it) && delta(stamp(it),adjust.stamp)?.let { d->d>0 }==true
                }
                val entry=linked?.last()?.points?.singleOrNull()
                    ?: exit?.points?.takeIf { it.size==2 }?.firstOrNull()?.takeIf { it.role=="进站" && compatible(exit,it) }
                    ?: openEntry
                val policy=rule(system,listOfNotNull(p,entry,exitPoint),TripExport.testDate(adjust.stamp))
                val nextHasUnmatchedExit=exit==null && rows.getOrNull(i+1)?.let { next ->
                    next.points.singleOrNull()?.let { it.role=="出站" && compatible(next,it) &&
                        delta(adjust.stamp,next.stamp)?.let { seconds->seconds>0 }==true }==true
                }==true
                val toAdjust=entry?.let { delta(stamp(it),adjust.stamp) }
                val toExit=entry?.let { start->exitPoint?.let { delta(stamp(start),stamp(it)) } }
                val limit=policy?.limitMinutes?.times(60L)
                val free=policy?.freeUpdateMinutes?.times(60L)
                val charged=cents(adjust.amount)
                val exitCharge=exit?.takeUnless { it.credit }?.let { cents(it.amount) }
                val matchedBoth=linked!=null || (exit?.points?.size==2 && entry!=null)
                val eligible=buildSet {
                    if(matchedBoth && limit!=null && toExit!=null && toExit>limit && toAdjust!=null && toAdjust>limit &&
                        charged!=null && charged>0 && (policy.fixedSurchargeCents==null || policy.fixedSurchargeCents==charged)) add(Reason.OVERSTAY)
                    if(charged==0L && toAdjust!=null && toAdjust>0 && exitPoint!=null &&
                        delta(adjust.stamp,stamp(exitPoint))?.let { it>0 }==true)add(Reason.PAID_EXIT_UPDATE)
                    // "出站免费更新" is retained as user text; it is not inferred from a paid exit.
                    if(exit==null && !nextHasUnmatchedExit && entry!=null && charged==0L && free!=null && toAdjust!=null &&
                        toAdjust in 1..free && sameStop(p,entry))add(Reason.FREE_ENTRY)
                    if(entry==null && !nextHasUnmatchedExit && (exit==null || exitCharge!=null))add(Reason.ADD_ENTRY)
                }
                val reason=dictionary.cases.sortedBy { it.priority }.firstNotNullOfOrNull { c -> eligible.firstOrNull { it.key==c.key } }
                if(reason!=null)put(adjust,reason)
            }
        }
    }

    fun withRemark(note:String,reason:Reason?):String {
        val remark=reason?.remark.orEmpty()
        return when {
            remark.isBlank() || remark in note -> note
            note.isBlank() -> remark
            else -> remark+"；"+note
        }
    }

    fun rowAmountLabel(reason:Reason?,amount:String,linked:Boolean):String {
        val charge=amount.takeIf { linked && cents(it)!=null }
        return listOfNotNull(reason?.label,charge).joinToString(" ")
    }
}
