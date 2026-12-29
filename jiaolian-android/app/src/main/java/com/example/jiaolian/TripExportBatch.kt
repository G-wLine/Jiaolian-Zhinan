package com.example.jiaolian

import android.content.SharedPreferences
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.security.MessageDigest

/** Local cross-card queue for records the user plans to export. */
internal object TripExportBatch {
    data class Draft(val id: String, val fields: List<String>, val confirmed: Boolean = false,
                     val anomaly:TripCardAnomaly?=null, val manufacturersLocked:Boolean=false)

    private val gson=com.google.gson.Gson()
    private const val key = "trip_export_batch_v1"

    private fun fixedFields(values: List<String>) =
        TripExport.fields.indices.map { values.getOrNull(it).orEmpty() }

    fun load(prefs: SharedPreferences): List<Draft> =
        decode(prefs.getString(key, null).orEmpty())

    internal fun decode(raw: String): List<Draft> = runCatching {
        if (raw.isBlank()) return emptyList()
        JsonParser.parseString(raw).asJsonArray.mapNotNull { element ->
            runCatching {
                val row = element.asJsonObject
                val id = row.get("id").asString
                require(id.isNotBlank())
                val locked=row.get("manufacturersLocked")?.asBoolean==true
                val fields = TripExport.exportMakerPolicy(fixedFields(row.getAsJsonArray("fields").map { it.asString }),locked)
                Draft(id, fields, row.get("confirmed")?.asBoolean == true && TripExport.missing(fields) == null,
                    row.get("anomaly")?.let { gson.fromJson(it,TripCardAnomaly::class.java) },locked)
            }.getOrNull()
        }.distinctBy { it.id }
    }.getOrDefault(emptyList())

    internal fun encode(drafts: List<Draft>): String = JsonArray().apply {
        drafts.forEach { draft ->
            add(JsonObject().apply {
                addProperty("id", draft.id)
                add("fields", JsonArray().apply {
                    TripExport.exportMakerPolicy(fixedFields(draft.fields),draft.manufacturersLocked).forEach { add(it) }
                })
                if(draft.manufacturersLocked)addProperty("manufacturersLocked",true)
                addProperty("confirmed", draft.confirmed)
                draft.anomaly?.let { add("anomaly",gson.toJsonTree(it)) }
            })
        }
    }.toString()

    @Synchronized
    fun save(prefs: SharedPreferences, id: String, values: List<String>, confirmed: Boolean = false,
             anomaly:TripCardAnomaly?=null,manufacturersLocked:Boolean=false): Boolean {
        if(id.isBlank())return false
        val drafts = load(prefs).toMutableList()
        val index = drafts.indexOfFirst { it.id == id }
        val prior=drafts.getOrNull(index)
        val locked=manufacturersLocked || prior?.manufacturersLocked==true
        val fields=TripExport.exportMakerPolicy(fixedFields(values),locked)
        if(confirmed && TripExport.missing(fields)!=null)return false
        val next = Draft(id,fields,confirmed,anomaly ?: prior?.anomaly,locked)
        if (index < 0) drafts.add(next) else drafts[index] = next
        return prefs.edit().putString(key, encode(drafts)).commit()
    }

    @Synchronized
    fun remove(prefs: SharedPreferences, id: String): Boolean {
        val drafts = load(prefs)
        val remaining = drafts.filterNot { it.id == id }
        if (remaining.size == drafts.size) return false
        return prefs.edit().putString(key, encode(remaining)).commit()
    }

    /** Remove only versions actually copied or written, not rows edited after the preview. */
    @Synchronized
    fun removeExported(prefs: SharedPreferences, exported: List<Draft>): Boolean {
        val snapshots=exported.toSet()
        val drafts=load(prefs)
        val remaining=drafts.filterNot(snapshots::contains)
        return remaining.size==drafts.size || prefs.edit().putString(key,encode(remaining)).commit()
    }

    internal fun withRestoredFields(drafts:List<Draft>, additions:Map<String,Map<Int,String>>):List<Draft> =
        drafts.map { draft ->
            val edits=additions[draft.id] ?: return@map draft
            val updated=TripExport.exportMakerPolicy(TripExportEdits.merge(draft.fields,edits),draft.manufacturersLocked)
            if(updated==draft.fields)draft else draft.copy(fields=updated,confirmed=false)
        }

    internal fun updateRestoredFields(prefs:SharedPreferences,editor:SharedPreferences.Editor,
                                      additions:Map<String,Map<Int,String>>) {
        val drafts=load(prefs)
        val updated=withRestoredFields(drafts,additions)
        if(updated!=drafts)editor.putString(key,encode(updated))
    }

    fun canExport(drafts: List<Draft>): Boolean =
        drafts.isNotEmpty() && drafts.all { it.confirmed && TripExport.missing(it.fields) == null }

    fun clipboard(drafts: List<Draft>): String =
        if (!canExport(drafts)) "" else {
            val today = TripExport.localTestDate()
            drafts.joinToString("\n") { TripExport.formatFields(TripExport.exportMakerPolicy(it.fields,it.manufacturersLocked), today) }
        }

    private fun csvCell(value: String): String =
        if (value.any { it in ",\"\r\n" }) "\"" + value.replace("\"", "\"\"") + "\"" else value

    fun csv(drafts: List<Draft>): String =
        if (!canExport(drafts)) "" else
            (listOf(TripExport.fields) + drafts.map { draft ->
                val fields=TripExport.exportMakerPolicy(draft.fields,draft.manufacturersLocked)
                TripExport.fields.indices.map { TripExport.exportValue(fields,it) }
            })
                .joinToString("\r\n", postfix = "\r\n") { row -> row.joinToString(",") { csvCell(it) } }

    fun stableId(cardKey: String, recordKey: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest("${cardKey.length}:$cardKey$recordKey".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
