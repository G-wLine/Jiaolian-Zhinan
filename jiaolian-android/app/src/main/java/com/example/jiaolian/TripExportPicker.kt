package com.example.jiaolian

import java.text.CollationKey
import java.text.Collator
import java.text.Normalizer
import java.util.Locale

internal object TripExportPicker {
    data class Entry(val text:String,val heading:Boolean=false)

    fun columns(fieldIndex:Int,posPlacement:Boolean=false):Int = when {
        fieldIndex in 7..8 -> 2 // Card and chip manufacturers.
        fieldIndex==9 -> 3   // PSAM number.
        fieldIndex==12 && posPlacement -> 5
        else -> 1
    }
    fun rows(count:Int,columns:Int):Int = (count+columns-1)/columns

    fun systemsInSiteOrder(site:List<String>,sawVending:Boolean):List<String> =
        site.filter { sawVending || it!=TripExport.JINHUA_VENDING_SYSTEM }.distinct()

    fun pack(entries:List<Entry>,width:Int,gap:Int,fixed:Int=0,measure:(Entry)->Int):List<List<Entry>> {
        val rows=mutableListOf<List<Entry>>()
        val row=mutableListOf<Entry>()
        var used=0
        fun flush() {
            if(row.isEmpty())return
            rows.add(row.toList())
            row.clear()
            used=0
        }
        val usable=width.coerceAtLeast(1)
        for(entry in entries) {
            if(entry.heading) {
                flush()
                rows.add(listOf(entry))
                continue
            }
            val size=measure(entry).coerceIn(1,usable)
            if(row.isNotEmpty() && (if(fixed>0) row.size>=fixed else used+gap+size>usable))flush()
            if(row.isNotEmpty())used+=gap
            row.add(entry)
            used+=size
        }
        flush()
        return rows
    }

    private val tokens=Regex("[0-9]+|[^0-9]+")
    private data class Part(val number:String?,val alphabetical:CollationKey?)

    /** Keep pinned entries in place; sort the rest by Chinese pinyin / Latin letters, then number runs. */
    fun ordered(pinned:List<String>,values:List<String>):List<String> {
        val head=pinned.distinct()
        val excluded=head.toSet()
        val collator=Collator.getInstance(Locale.SIMPLIFIED_CHINESE).apply { strength=Collator.PRIMARY }
        val keys=values.distinct().filterNot(excluded::contains).map { original ->
            original to tokens.findAll(Normalizer.normalize(original,Normalizer.Form.NFKC)).map {
                val value=it.value
                if(value[0] in '0'..'9')Part(value.trimStart('0'),null)
                else Part(null,collator.getCollationKey(value))
            }.toList()
        }
        return head+keys.sortedWith { left,right ->
            for(i in 0 until minOf(left.second.size,right.second.size)) {
                val a=left.second[i]
                val b=right.second[i]
                val cmp=when {
                    a.number!=null && b.number!=null ->
                        a.number.length.compareTo(b.number.length).takeIf { it!=0 } ?: a.number.compareTo(b.number)
                    a.number!=null -> -1
                    b.number!=null -> 1
                    else -> requireNotNull(a.alphabetical).compareTo(requireNotNull(b.alphabetical))
                }
                if(cmp!=0)return@sortedWith cmp
            }
            left.second.size.compareTo(right.second.size).takeIf { it!=0 } ?: left.first.compareTo(right.first)
        }.map { it.first }
    }

    fun search(entries:List<Entry>,query:String):List<Entry> {
        val needle=query.trim()
        if(needle.isEmpty())return entries
        val hits=mutableListOf<Entry>()
        var heading:Entry?=null
        for(entry in entries) {
            if(entry.heading) heading=entry
            else if(entry.text.contains(needle,ignoreCase=true)) {
                heading?.let { hits.add(it) }
                heading=null
                hits.add(entry)
            }
        }
        return hits
    }
}
