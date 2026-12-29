package com.example.jiaolian

import java.text.Normalizer
import java.util.Locale

/** Shanghai bus 31010001 only. TSV is sourced from the supplied route coverage and model observations. */
internal object ShanghaiBusTerminals {
    private const val fallback="久誉JY-0712"
    internal data class Observation(val model:String,val count:Int,val latest:Int)
    internal data class Table(
        val lines:List<String>,
        val global:List<String>,
        val observations:Map<String,List<Observation>>
    )
    private val aliases=mapOf(
        "久誉JY-0712" to listOf("712","一体机"),
        "美格泰MGT-GJA-D10" to listOf("美格泰","D10"),
        "强生QSG-A4" to listOf("A4"),
        "美格泰MGT-GJA-D10-1" to listOf("美格泰-1","D10-1"),
        "强生QSG-S4" to listOf("S4","强生手持"),
        "强生QSG-A3" to listOf("A3"),
        "华铭ZCPOS2016-1" to listOf("华铭"),
        "华虹计通POS-1100-VIII(Ⅱ)" to listOf("华虹"),
        "久誉JY-0708" to listOf("708","久誉手持")
    )
    private fun key(text:String)=Normalizer.normalize(text,Normalizer.Form.NFKC)
        .replace(Regex("\\s+"),"").lowercase(Locale.ROOT)
    internal fun aliasesFor(model:String):List<String> = aliases[model].orEmpty()
    private val aliasKeys=aliases.mapValues { (model,names)->(names+model).map(::key) }
    private val table by lazy { parse(DataStore.assetText("shanghai-bus-terminals.tsv")) }
    private val sortedLines by lazy { TripExportPicker.ordered(emptyList(),table.lines) }

    fun matches(city:String,system:String):Boolean =
        system.trim()=="31010001" || (system.trim()=="上海公交" &&
            city.trim() in setOf("2900","3101","上海","上海市"))

    internal fun parse(raw:String):Table {
        val lines=mutableListOf<String>()
        val frequency=mutableListOf<Pair<String,Int>>()
        val observed=linkedMapOf<String,MutableList<Observation>>()
        raw.lineSequence().forEach { line->
            val cells=line.split('\t')
            when(cells.firstOrNull()) {
                "L" -> if(cells.size==2 && cells[1].isNotBlank())lines.add(cells[1])
                "G" -> if(cells.size==3)cells[2].toIntOrNull()?.let { frequency.add(cells[1] to it) }
                "M" -> if(cells.size==5)cells[3].toIntOrNull()?.let { count->
                    observed.getOrPut(key(cells[1])) { mutableListOf() }
                        .add(Observation(cells[2],count,cells[4].toIntOrNull() ?: 0))
                }
            }
        }
        val global=frequency.sortedWith(compareByDescending<Pair<String,Int>> { it.second }.thenBy { it.first })
            .map { it.first }.distinct().ifEmpty { listOf(fallback)+aliases.keys.filterNot { it==fallback } }
        val order=global.withIndex().associate { it.value to it.index }
        val ranked=observed.mapValues { (_,models)->models.sortedWith(
            compareByDescending<Observation> { it.latest }.thenByDescending { it.count }
                .thenBy { order[it.model] ?: Int.MAX_VALUE }.thenBy { it.model })
        }
        return Table(lines.distinct(),global,ranked)
    }

    fun lines():List<String> = sortedLines
    internal fun cityModelOrder():List<String> = table.global
    internal fun lineObservations(line:String):List<Observation> = lineModels(table,line)

    private fun lineModels(data:Table,line:String):List<Observation> {
        val clean=key(line)
        return data.observations[clean]
            ?: clean.takeIf { it.matches(Regex("[0-9]+")) }?.let { data.observations[it+"路"] }
            ?: emptyList()
    }

    fun defaultModel(line:String):String=defaultModel(table,line)
    internal fun defaultModel(data:Table,line:String):String =
        lineModels(data,line).firstOrNull()?.model.orEmpty()

    fun suggestions(line:String,query:String):List<String> = suggestions(table,line,query)
    internal fun suggestions(data:Table,line:String,query:String):List<String> {
        val models=(lineModels(data,line).map { it.model }+data.global).distinct()
        val needle=key(query)
        if(needle.isEmpty())return models
        val exact=models.filter { needle in aliasKeys[it].orEmpty() }
        // D10's shorter alias can surface both product versions, while D10-1 remains specific.
        val partial=models.filter { model-> aliasKeys[model].orEmpty().any { needle in it } }
        return (exact+partial).distinct()
    }
}
