package com.example.jiaolian

import com.google.gson.JsonObject
import com.google.gson.JsonParser

/** Search only within the receiving system's ranked candidates. Never infer a default from an alias. */
internal object TerminalModelSearch {
    private val separators = Regex("[-_()‐‑‒–—−]")
    private fun normalize(text: String) = TripTerminalDefaults.key(text).replace(separators, "")

    private data class Terms(
        val name: String,
        val brands: Set<String>,
        val codes: Set<String>,
        val aliases: Set<String>,
        val scoped: Map<String, Set<String>>
    ) {
        fun score(id: String, query: String): Int? {
            if (query == name) return 0
            val local = scoped[id].orEmpty()
            if (query in aliases || query in local) return 1
            // A complete, shortened code outranks longer variants sharing its prefix.
            val suffixes = brands.filter { query.startsWith(it) && query.length > it.length }
                .map { query.substring(it.length) }
            if (suffixes.any { it in codes }) return 2
            if (suffixes.any { part -> part.length >= 2 && codes.any { it.startsWith(part) } }) return 3
            if (query in codes) return 4
            if (codes.any { query in it }) return 5
            if (brands.any { query in it }) return 7
            if (query in name || local.any { query in it } || aliases.any { query in it }) return 6
            return null
        }
    }

    private fun words(row: JsonObject, field: String) =
        row.getAsJsonArray(field).map { normalize(it.asString) }.filter(String::isNotEmpty).toSet()

    private val index by lazy {
        val former = JsonParser.parseString(DataStore.assetText("trip-terminal-model-aliases.json")).asJsonObject
        JsonParser.parseString(DataStore.assetText("trip-terminal-search.json")).asJsonObject
            .entrySet().associate { (model, value) ->
                val row = value.asJsonObject
                val scopes = row.getAsJsonObject("scoped")
                val aliases = words(row, "aliases") + listOfNotNull(former[model]?.asString?.let(::normalize))
                model to Terms(normalize(model), words(row, "brands"), words(row, "codes"), aliases,
                    scopes.keySet().associateWith { words(scopes, it) })
            }
    }

    fun scopedModels(id: String) = index.filterValues { id in it.scoped }.keys
    fun known(model: String) = model in index

    fun search(id: String, candidates: List<String>, query: String): List<String> {
        val needle = normalize(query)
        if (needle.isEmpty()) return candidates
        return candidates.distinct().mapNotNull { model ->
            val terms = index[model]
            val rank = if (terms != null) terms.score(id, needle) else {
                val name = normalize(model)
                when {
                    name == needle -> 0
                    needle in name -> 6
                    else -> null
                }
            }
            rank?.let { model to it }
        }.sortedBy { it.second }.map { it.first }
    }
}
