package com.example.jiaolian

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/** Only manual field overrides; no original card, draft, history or computed defaults. */
internal object TripExportEditsBackup {
    private const val MAX_BYTES=8*1024*1024
    private const val FORMAT="jiaolian-trip-export-edits"
    private val recordKey=Regex("(?:[0-9a-f]{64}|[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12})")

    data class Plan(val additions:Map<String,Map<Int,String>>,val ignored:Int) {
        val fields:Int get()=additions.values.sumOf { it.size }
    }

    fun validKey(id:String)=recordKey.matches(id)

    private fun fieldsJson(values:Map<Int,String>)=JsonObject().apply {
        values.forEach { (i,value)-> addProperty(i.toString(),value) }
    }

    fun recordsJson(entries:Map<String,Map<Int,String>>)=JsonObject().apply {
        entries.forEach { (id,values)-> if(values.isNotEmpty())add(id,fieldsJson(values)) }
    }

    fun encode(entries:Map<String,Map<Int,String>>):ByteArray=JsonObject().apply {
        addProperty("format",FORMAT)
        addProperty("version",1)
        add("edits",recordsJson(entries))
    }.toString().toByteArray(Charsets.UTF_8).also { require(it.size<=MAX_BYTES) }

    fun read(input:InputStream):Map<String,Map<Int,String>> {
        val output=ByteArrayOutputStream()
        val block=ByteArray(16*1024)
        while(true) {
            val n=input.read(block)
            if(n<0)break
            require(output.size()+n<=MAX_BYTES)
            output.write(block,0,n)
        }
        val text=Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(output.toByteArray())).toString()
        return decode(text.removePrefix("\uFEFF"))
    }

    fun decode(text:String):Map<String,Map<Int,String>> {
        val root=JsonParser.parseString(text).asJsonObject
        fun isFormat(value:JsonElement?)=value?.let {
            it.isJsonPrimitive && it.asJsonPrimitive.isString && it.asString==FORMAT
        }==true
        require(isFormat(root.get("format")))
        require(root.get("version")?.let {
            it.isJsonPrimitive && it.asJsonPrimitive.isNumber && it.asString=="1"
        }==true)
        require(root.keySet()==setOf("format","version","edits"))
        return root.getAsJsonObject("edits").entrySet().associate { (id,raw)->
            require(validKey(id))
            val values=raw.asJsonObject.entrySet().associate { (key,value)->
                val index=key.toIntOrNull()
                require(index!=null && key==index.toString() && index in TripExport.fields.indices)
                require(value.isJsonPrimitive && value.asJsonPrimitive.isString)
                index to value.asString
            }
            require(values.isNotEmpty())
            id to values
        }
    }

    fun plan(existing:Map<String,Map<Int,String>>,incoming:Map<String,Map<Int,String>>):Plan {
        var ignored=0
        val additions=linkedMapOf<String,Map<Int,String>>()
        incoming.forEach { (id,values)->
            val local=existing[id].orEmpty()
            val missing=values.filterKeys { !local.containsKey(it) }
            ignored+=values.size-missing.size
            if(missing.isNotEmpty())additions[id]=missing
        }
        return Plan(additions,ignored)
    }
}
