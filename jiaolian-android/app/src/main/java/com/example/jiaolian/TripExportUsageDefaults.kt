package com.example.jiaolian

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

internal object TripExportUsageDefaults {
    private val defaults:Map<String,List<String>> by lazy {
        Gson().fromJson<Map<String,List<String>>>(DataStore.assetText("trip-export-usage-defaults.json"),
            object:TypeToken<Map<String,List<String>>>(){}.type).orEmpty()
    }
    private val cities by lazy {
        com.google.gson.JsonParser.parseString(DataStore.assetText("trip-tunionfans-choices.json"))
            .asJsonArray[0].asJsonObject.entrySet().associate { it.key to it.value.asString }
    }

    fun options(system:String):List<String> = defaults[system.trim()].orEmpty()

    // The workbook contains observations for foreign cards, not a local tariff.
    // Keep any transaction-specific result and avoid guessing among multiple observed outcomes.
    fun prefill(city:String,issuerCity:String,system:String,current:String,amount:String):String {
        if(current !in setOf("基准价","有条件0元"))return current
        val origin=cities[issuerCity] ?: return current
        val destination=cities[city] ?: return current
        if(origin==destination)return current
        val only=options(system).singleOrNull() ?: return current
        val paid=amount.trim().removePrefix("¥").trim().toDoubleOrNull()?.takeIf { it.isFinite() } ?: return current
        return when {
            current=="基准价" && paid>0 && Regex("基准价|[0-9]+(?:[.][0-9]+)?折|(?:同本地)?优惠[0-9]+|同本地优惠").matches(only) -> only
            current=="有条件0元" && paid==0.0 && only in setOf("有条件0元","0元") -> only
            else -> current
        }
    }
}
