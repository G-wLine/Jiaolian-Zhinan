package com.example.jiaolian

import android.content.Context

/** Only a random feedback UUID is durable. Never persist the draft, contact or attachment data here. */
internal class PendingFeedbackReceipt(ctx:Context) {
    private val prefs=ctx.applicationContext.getSharedPreferences("pending_feedback_receipt_v1",Context.MODE_PRIVATE)

    fun read():String? = synchronized(lock) { prefs.getString("request_id",null) }

    fun begin(id:String):Boolean = synchronized(lock) {
        val previous=read()
        if(active!=null || (previous!=null && previous!=id)) return@synchronized false
        if(!prefs.edit().putString("request_id",id).commit()) return@synchronized false
        active=id
        true
    }

    fun finish(id:String,verified:Boolean) = synchronized(lock) {
        if(active==id)active=null
        if(verified && read()==id)prefs.edit().remove("request_id").commit()
    }

    fun discard(id:String):Boolean = synchronized(lock) {
        active!=id && read()==id && prefs.edit().remove("request_id").commit()
    }

    companion object {
        private val lock=Any()
        private var active:String?=null
    }
}
