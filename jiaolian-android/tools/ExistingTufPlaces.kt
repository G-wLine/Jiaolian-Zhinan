package com.example.jiaolian

import com.google.gson.JsonParser

/** Print exact overlaps between the full candidate JSON and the existing dictionaries. */
internal object ExistingTufPlaces {
    @JvmStatic fun main(args:Array<String>) {
        val assets=java.io.File("src/main/assets")
        DataStore.testAssets={java.io.File(assets,it).readText()}
        val existingCities=JsonParser.parseString(DataStore.assetText("trip-tunionfans-choices.json"))
            .asJsonArray[0].asJsonObject.entrySet().map { (app,site)->app to site.asString }
            .groupBy({it.second},{it.first})
        val full=JsonParser.parseString(java.io.File(args.single()).readText()).asJsonObject
        for ((id,raw) in full.entrySet()) {
            val group=raw.asJsonObject
            val siteCity=group.get("city").asString
            val label=group.get("system").asString
            val cities=(existingCities[siteCity].orEmpty()+siteCity+listOfNotNull(
                "3042".takeIf { siteCity=="3204" }
            )).filter { (TripExport.siteCityCode(it) ?: it)==siteCity }.distinct()
            val labels=if(id=="82000001")listOf(label,"澳门巴士") else listOf(label)
            val shared=cities.flatMap { city ->
                labels.map { TripPlaceChoices.existingDictionary(city,it).toSet() }
            }.reduceOrNull { common,choices->common.intersect(choices) }.orEmpty()
            for (value in group.getAsJsonArray("places")) {
                if (value.asString in shared) println(id+"\t"+value.asString)
            }
        }
    }
}
