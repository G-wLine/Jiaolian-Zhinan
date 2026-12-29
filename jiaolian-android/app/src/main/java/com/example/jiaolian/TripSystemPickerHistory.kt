package com.example.jiaolian

import android.content.Context
import android.content.SharedPreferences

/** One local flag; never stores any card, transaction, or station identifier. */
internal object TripSystemPickerHistory {
    private const val KEY="trip_has_seen_jinhua_vending_v1"
    fun sawVending(prefs:SharedPreferences)=prefs.getBoolean(KEY,false)
    fun remember(prefs:SharedPreferences,system:String) {
        if(system.trim()==TripExport.JINHUA_VENDING_SYSTEM && !sawVending(prefs))
            prefs.edit().putBoolean(KEY,true).apply()
    }
    fun rememberRead(ctx:Context,histories:Iterable<TripHistory>) {
        if(histories.any { history->history.journeys.any { journey->journey.points.any(TripPoint::jinhuaBrt) } })
            remember(ctx.getSharedPreferences("trip_export_local_v1",Context.MODE_PRIVATE),TripExport.JINHUA_VENDING_SYSTEM)
    }
}
