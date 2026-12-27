package com.example.jiaolian

import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.charset.CodingErrorAction

/** Portable application-level format, independent of the device's SQLite file/version. */
internal object TripCardBackup {
    const val MAX_CARDS=100
    private const val MAX_BYTES=32*1024*1024
    private const val FORMAT="jiaolian-card-pack"
    private const val VERSION=1
    private val gson=Gson()

    data class Plan(val add:List<TripCardDatabase.LegacyRow>,val duplicates:Int,val fits:Boolean)

    fun encode(rows:List<TripCardDatabase.LegacyRow>):ByteArray {
        val document=JsonObject().apply {
            addProperty("format",FORMAT)
            addProperty("version",VERSION)
            add("cards",gson.toJsonTree(rows))
        }
        return gson.toJson(document).toByteArray(Charsets.UTF_8).also { require(it.size<=MAX_BYTES) }
    }

    fun read(input:InputStream):List<TripCardDatabase.LegacyRow> {
        val output=ByteArrayOutputStream()
        val block=ByteArray(16*1024)
        while(true) {
            val count=input.read(block)
            if(count<0)break
            require(output.size()+count<=MAX_BYTES) { "Backup exceeds size limit" }
            output.write(block,0,count)
        }
        val text=Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(java.nio.ByteBuffer.wrap(output.toByteArray())).toString()
        return decode(text.removePrefix("\uFEFF"))
    }

    private fun JsonObject.text(key:String):String? {
        val value=get(key)?.takeUnless { it.isJsonNull } ?: return null
        require(value.isJsonPrimitive && value.asJsonPrimitive.isString)
        return value.asString
    }

    fun decode(text:String):List<TripCardDatabase.LegacyRow> {
        val root=JsonParser.parseString(text).asJsonObject
        require(root.text("format")==FORMAT)
        require(root.get("version")?.let { it.isJsonPrimitive && it.asJsonPrimitive.isNumber && it.asString==VERSION.toString() }==true)
        val cards=root.getAsJsonArray("cards")
        require(cards.size()<=MAX_CARDS)
        val ids=mutableSetOf<String>()
        return cards.map {
            val row=it.asJsonObject
            val saved=row.getAsJsonObject("saved")
            fun field(key:String,max:Int)=requireNotNull(saved.text(key)).also { require(it.length<=max) }
            val id=field("id",160)
            require(id.isNotBlank() && ids.add(id))
            val card=TripCardPack.Saved(id,field("name",100),field("last4",4),
                field("issuer",100),field("area",100),field("validity",60))
            val alias=row.text("alias").also { require(it==null || it.length<=40) }
            val group=row.text("group")
            val snapshot=row.text("snapshot")
            if(group!=null) {
                val apps=JsonParser.parseString(group).asJsonObject.getAsJsonArray("apps")
                require(apps.size()>0)
                apps.forEach(::validateSnapshot)
            }
            if(snapshot!=null)validateSnapshot(JsonParser.parseString(snapshot))
            TripCardDatabase.LegacyRow(card,alias,group,snapshot)
        }
    }

    private fun validateSnapshot(element:JsonElement) {
        val snapshot=element.asJsonObject
        listOf("serial","issuerName","name","officialName").forEach { requireNotNull(snapshot.text(it)) }
        val history=snapshot.getAsJsonObject("history")
        listOf("journeys","wallet","offers","processRecords").forEach { key ->
            val items=history.getAsJsonArray(key)
            require(items.all { it.isJsonObject })
        }
        require(history.getAsJsonArray("notes").all { it.isJsonPrimitive && it.asJsonPrimitive.isString })
        val page=snapshot.get("page")?.takeUnless { it.isJsonNull }?.asJsonObject
        if(page!=null) {
            requireNotNull(page.text("id"));requireNotNull(page.text("label"))
        }
        require(snapshot.get("fields")?.isJsonArray==true)
        snapshot.getAsJsonArray("fields").forEach {
            val field=it.asJsonObject
            requireNotNull(field.text("name"))
            requireNotNull(field.text("value"))
        }
    }

    private fun group(row:TripCardDatabase.LegacyRow):TripCardPack.Group?=runCatching {
        row.group?.let { gson.fromJson(it,TripCardPack.Group::class.java) }
            ?.takeIf { !it.apps.isNullOrEmpty() } ?: row.snapshot?.let {
            TripCardPack.Group(listOf(gson.fromJson(it,TripCardPack.Snapshot::class.java)))
        }
    }.getOrNull()

    fun plan(existing:List<TripCardDatabase.LegacyRow>,incoming:List<TripCardDatabase.LegacyRow>):Plan {
        val ids=existing.map { it.saved.id }.toMutableSet()
        val groups=existing.mapNotNull(::group).toMutableList()
        val additions=mutableListOf<TripCardDatabase.LegacyRow>()
        incoming.forEach { row ->
            val current=group(row)
            val duplicate=row.saved.id in ids || (current!=null && groups.any {
                TripCardPack.matches(current.apps,it) || TripCardPack.matches(it.apps,current)
            })
            if(!duplicate) {
                ids.add(row.saved.id)
                if(current!=null)groups.add(current)
                additions.add(row)
            }
        }
        return Plan(additions,incoming.size-additions.size,existing.size+additions.size<=MAX_CARDS)
    }
}
