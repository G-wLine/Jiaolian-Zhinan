package com.example.jiaolian

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest

data class TripCardAnomaly(val items:List<String>,val ppseResponse:String?,val ppseParsed:String?)

internal data class TripManualCombination(
    val values:Map<Int,String>,
    val manual:Set<Int>,
    val complete:Boolean=false,
    val anomaly:TripCardAnomaly?=null
) {
    // Preserve the previous binary schema of full/anomaly combinations. A nonmanual
    // empty chip slot is a placeholder and may not overwrite a chip just read.
    fun rememberable():TripManualCombination? {
        if(!CardManufacturers.isChip86(values[8].orEmpty()))return this
        val cleanManual=manual-8
        if(cleanManual.isEmpty())return null
        val cleanValues=if(complete || anomaly!=null)values+(8 to "") else values-8
        return copy(values=cleanValues,manual=cleanManual)
    }

    fun applied():Map<Int,String> {
        val source=if(complete || anomaly!=null)values else values.filterKeys(manual::contains)
        return source.filter { (index,value) -> CardManufacturers.rememberExportField(index,value) &&
            (index!=8 || value.isNotEmpty() || index in manual) }
    }

    companion object {
        private val cardFields=setOf(0,7,8,10)
        fun capture(values:List<String>,changes:Map<Int,String>,previous:TripManualCombination?,
                    legacy:Map<Int,String>,evidence:TripCardAnomaly?):TripManualCombination {
            require(changes.isNotEmpty() && values.size==TripExport.fields.size)
            val complete=if(3 in changes)values[3].trim().startsWith("不可") else previous?.complete==true
            val manual=(previous?.manual ?: legacy.keys)+changes.keys
            val anomaly=evidence ?: previous?.anomaly
            val included=if(complete)values.indices.toSet() else manual+(if(anomaly!=null)cardFields else emptySet())
            return TripManualCombination(included.associateWith(values::get),manual,complete,anomaly)
        }

        fun legacy(values:Map<Int,String>)=TripManualCombination(values,values.keys)
    }
}

internal object TripManualCodec {
    const val maxPayload=768*1024
    private const val maxString=256*1024

    private fun DataOutputStream.put(value:String) {
        val bytes=value.toByteArray(Charsets.UTF_8)
        require(bytes.size<=maxString)
        writeInt(bytes.size)
        write(bytes)
    }
    private fun DataInputStream.take():String {
        val len=readInt()
        require(len in 0..maxString && len<=available())
        val bytes=ByteArray(len)
        readFully(bytes)
        return Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
    }

    fun encode(value:TripManualCombination):ByteArray {
        val buffer=ByteArrayOutputStream()
        DataOutputStream(buffer).use { out ->
            out.writeBoolean(value.complete)
            out.writeInt(value.values.size)
            value.values.toSortedMap().forEach { (i,s)->
                out.writeInt(i); out.writeBoolean(i in value.manual); out.put(s)
            }
            out.writeBoolean(value.anomaly!=null)
            value.anomaly?.let {
                val items=it.items.distinct().sorted()
                require(items.size<=256)
                out.writeInt(items.size)
                items.forEach { item->out.put(item) }
                out.writeBoolean(it.ppseParsed!=null)
                if(it.ppseParsed!=null) {
                    out.put(it.ppseParsed)
                    out.writeBoolean(it.ppseResponse!=null)
                    it.ppseResponse?.let { raw->out.put(raw) }
                }
            }
        }
        return buffer.toByteArray().also { require(it.size<=maxPayload) }
    }

    fun decode(bytes:ByteArray):TripManualCombination {
        require(bytes.size in 1..maxPayload)
        DataInputStream(ByteArrayInputStream(bytes)).use { input ->
            val complete=input.readBoolean()
            val count=input.readInt()
            require(count in 1..TripExport.fields.size && (!complete || count==TripExport.fields.size))
            val values=linkedMapOf<Int,String>()
            val manual=linkedSetOf<Int>()
            repeat(count) {
                val i=input.readInt()
                require(i in TripExport.fields.indices && i !in values)
                if(input.readBoolean())manual.add(i)
                values[i]=input.take()
            }
            require(manual.isNotEmpty() && (!complete || values[3]?.trim()?.startsWith("不可")==true))
            val anomaly=if(input.readBoolean()) {
                val size=input.readInt()
                require(size in 1..256 && listOf(0,7,8,10).all(values::containsKey))
                val items=List(size) { input.take() }
                val parsed=if(input.readBoolean())input.take() else null
                val raw=if(parsed!=null && input.readBoolean())input.take() else null
                require(raw==null || (raw.length%2==0 && raw.matches(Regex("[0-9A-Fa-f]+"))))
                TripCardAnomaly(items,raw,parsed)
            } else null
            require(input.available()==0)
            return TripManualCombination(values,manual,complete,anomaly)
        }
    }

    fun fingerprint(bytes:ByteArray):String=buildString(64) {
        val hex="0123456789abcdef"
        for(byte in MessageDigest.getInstance("SHA-256").digest(bytes)) {
            append(hex[(byte.toInt() shr 4) and 15])
            append(hex[byte.toInt() and 15])
        }
    }
}
