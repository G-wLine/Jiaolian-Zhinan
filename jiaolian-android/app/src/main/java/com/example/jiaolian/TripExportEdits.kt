package com.example.jiaolian

import android.content.SharedPreferences
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.text.CollationKey
import java.text.Collator
import java.text.Normalizer
import java.util.Locale

/** Field overrides belong to the original record, never to another fare on the same system. */
internal object TripExportEdits {
    private const val key="trip_export_field_edits_v1"

    private fun records(raw:String):JsonObject = runCatching {
        JsonParser.parseString(raw).asJsonObject
    }.getOrElse { JsonObject() }

    private fun fields(all:JsonObject,id:String):Map<Int,String> {
        val row=all.get(id)?.takeIf { it.isJsonObject }?.asJsonObject ?: return emptyMap()
        return row.entrySet().mapNotNull { (index,value) ->
            val i=index.toIntOrNull()?.takeIf { it in TripExport.fields.indices } ?: return@mapNotNull null
            if(value.isJsonPrimitive && value.asJsonPrimitive.isString)i to value.asString else null
        }.toMap()
    }

    internal fun merge(defaults:List<String>,edits:Map<Int,String>):List<String> =
        defaults.mapIndexed { i,value -> edits[i] ?: value }

    internal fun manualChanges(initial:List<String>,values:List<String>,changed:Set<Int>):Map<Int,String> =
        changed.filter { it in values.indices && values[it]!=initial.getOrNull(it) }.associateWith { values[it] }

    internal fun read(raw:String,id:String):Map<Int,String> = fields(records(raw),id)
    fun load(prefs:SharedPreferences,id:String)=read(prefs.getString(key,null).orEmpty(),id)

    internal fun updated(raw:String,id:String,edits:Map<Int,String>):String {
        val all=records(raw)
        val values=fields(all,id)+edits.filterKeys { it in TripExport.fields.indices }
        all.remove(id)
        if(values.isNotEmpty())all.add(id,JsonObject().apply {
            values.forEach { (i,value) -> addProperty(i.toString(),value) }
        })
        return all.toString()
    }

    private fun collect(all:JsonObject):Map<String,Map<Int,String>> =
        all.keySet().filter(TripExportEditsBackup::validKey).mapNotNull { id ->
            fields(all,id).takeIf { it.isNotEmpty() }?.let { id to it }
        }.toMap()

    fun snapshot(prefs:SharedPreferences):Map<String,Map<Int,String>> =
        collect(records(prefs.getString(key,null).orEmpty()))

    fun previewRestore(prefs:SharedPreferences,incoming:Map<String,Map<Int,String>>) =
        TripExportEditsBackup.plan(snapshot(prefs),incoming)

    @Synchronized
    fun restore(prefs:SharedPreferences,incoming:Map<String,Map<Int,String>>):TripExportEditsBackup.Plan =
        synchronized(TripExportBatch) {
            val all=records(prefs.getString(key,null).orEmpty())
            val plan=TripExportEditsBackup.plan(collect(all),incoming)
            if(plan.fields>0) {
                plan.additions.forEach { (id,values) ->
                    val row=all.get(id)?.takeIf { it.isJsonObject }?.asJsonObject ?: JsonObject().also { all.add(id,it) }
                    values.forEach { (i,value)-> row.addProperty(i.toString(),value) }
                }
                val editor=prefs.edit().putString(key,all.toString())
                TripExportBatch.updateRestoredFields(prefs,editor,plan.additions)
                check(editor.commit())
            }
            plan
        }

    @Synchronized
    fun save(prefs:SharedPreferences,id:String,edits:Map<Int,String>) {
        if(id.isBlank() || edits.isEmpty())return
        prefs.edit().putString(key,updated(prefs.getString(key,null).orEmpty(),id,edits)).apply()
    }
}

internal object TripExportPicker {
    data class Entry(val text:String,val heading:Boolean=false)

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
