package com.example.jiaolian

import android.content.Context
import com.google.gson.Gson
import java.security.MessageDigest
import java.util.Locale

/** Long-lived, local snapshots are written only when the user adds/refreshes a card. */
internal class TripCardPack(ctx:Context) {
    data class Saved(val id:String,val name:String,val last4:String,val issuer:String,val area:String,val validity:String)
    data class Mark(val start:Int,val end:Int,val color:Int?=null,val help:String?=null)
    data class Field(val name:String,val value:String,val tint:Int?,val marks:List<Mark>?=null,val key:String?=null) {
        fun text(ctx:Context):CharSequence {
            val spans=marks.orEmpty().filter { it.start>=0 && it.end<=value.length && it.end>it.start }
            if(spans.isEmpty())return value
            return android.text.SpannableString(value).apply {
                for(mark in spans) {
                    val span=mark.help?.let { message ->
                        object:android.text.style.ClickableSpan() {
                            override fun updateDrawState(ds:android.text.TextPaint) {
                                ds.color=Ui.BLUE
                                ds.isUnderlineText=false
                            }
                            override fun onClick(widget:android.view.View) {
                                android.app.AlertDialog.Builder(ctx).setTitle("日期来源不一致").setMessage(message)
                                    .setPositiveButton("知道了",null).show()
                            }
                        }
                    } ?: mark.color?.let { android.text.style.ForegroundColorSpan(it) }
                    if(span!=null)setSpan(span,mark.start,mark.end,android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
        }
    }
    data class Names(val card:String,val face:String,val alternate:Boolean=false) {
        fun value():String=if(alternate)face.ifBlank { card } else card.ifBlank { face }
        fun label():String=if(alternate)"卡面名称" else "卡片名称"
        fun sameValue()=card.isBlank() || face.isBlank() || card==face
    }
    data class NumberView(val label:String,val serial:String,val face:String,val faceSelected:Boolean,val reason:String)
    data class TitleStatus(val expired:Boolean,val network:String,val networkReason:String)
    data class Snapshot(val history:TripHistory,val serial:String,val issuerName:String,val name:String,
                        val officialName:String,val fields:List<Field>,val names:Names?=null,
                        val page:CardPage?=null,val number: NumberView?=null,val titleStatus:TitleStatus?=null,
                        val detectedOnly:String?=null,@Transient val exportAnomaly:TripCardAnomaly?=null,
                        val fareCityTitle:String?=null)
    data class Group(val apps:List<Snapshot>,val preferredPage:String?=null) {
        fun active()=apps.firstOrNull { it.page?.id==preferredPage } ?: apps.firstOrNull()
    }
    private val gson=Gson()
    private val store=TripCardDatabase.get(ctx)
    private val db by lazy { store.open(ctx.applicationContext) }
    fun read():List<Saved> = runCatching { store.rows(db) }.getOrDefault(emptyList())
    fun id(serial:String):String=numberKey(serial)
    fun alias(key:String):String=if(key.isEmpty())"" else runCatching { store.parts(db,key)?.first.orEmpty() }.getOrDefault("")
    fun rename(key:String,name:String):Boolean {
        if(key.isEmpty())return false
        val cleaned=name.trim().take(40).ifBlank { null }
        return runCatching { store.rename(db,key,cleaned) }.getOrDefault(false)
    }
    fun group(key:String):Group? = runCatching {
        val parts=store.parts(db,key) ?: return null
        val current=parts.second?.let { runCatching { gson.fromJson(it,Group::class.java) }.getOrNull() }
            ?.takeIf { !it.apps.isNullOrEmpty() }
        current ?: parts.third?.let { gson.fromJson(it,Snapshot::class.java) }
            ?.let { Group(listOf(it),it.page?.id) }
    }.getOrNull()

    private fun matchingRows(observed:List<Snapshot>,rows:List<Saved>)=
        rows.filter { row->group(row.id)?.let { matches(observed,it) }==true }

    fun keyFor(observed:List<Snapshot>):String {
        if(observed.none { scopedKey(it)!=null })return ""
        return matchingRows(observed,read()).firstOrNull()?.id
            ?: observed.firstNotNullOfOrNull(::scopedKey).orEmpty()
    }

    fun save(observed:Group):Boolean=runCatching { store.transaction(db) {
        val rows=store.rows(db)
        val seen=observed.apps.filter { it.page!=null }
        val firstValid=seen.firstOrNull { scopedKey(it)!=null } ?: return@transaction false
        val matched=matchingRows(seen,rows)
        val key=matched.firstOrNull()?.id ?: scopedKey(firstValid) ?: return@transaction false
        if(matched.isEmpty() && rows.size>=TripCardBackup.MAX_CARDS)return@transaction false
        val combined=mergeApplications(seen,matched.flatMap { group(it.id)?.apps.orEmpty() })
        val selected=observed.active() ?: firstValid
        val merged=Group(combined,selected.page?.id)
        val source=merged.active() ?: firstValid
        val old=matched.firstOrNull()
        val saved=Saved(key,old?.name ?: source.name.take(100),firstValid.serial.trim().takeLast(4),
            source.issuerName.ifBlank { source.fields.firstOrNull { it.key=="发卡机构" }?.value.orEmpty() }.take(100),
            source.fields.firstOrNull { it.key=="发卡地区" }?.value.orEmpty().take(100),
            source.fields.firstOrNull { it.key=="有效期" }?.value.orEmpty().take(60))
        val replaced=matched.map { it.id }.toSet()+key
        val nickname=matched.asSequence().map { alias(it.id) }.firstOrNull { it.isNotBlank() }
        val order=store.nextOrder(db)
        for(prior in replaced)store.remove(db,prior)
        store.insert(db,saved,order,nickname,gson.toJson(merged),null)
        true
    } }.getOrDefault(false)

    fun remove(id:String):Boolean=runCatching { store.remove(db,id) }.getOrDefault(false)

    private fun backupRows(id:String?=null):List<TripCardDatabase.LegacyRow> = store.rows(db).filter { id==null || it.id==id }.map { card ->
        val (alias,group,snapshot)=checkNotNull(store.parts(db,card.id))
        TripCardDatabase.LegacyRow(card,alias,group,snapshot)
    }

    fun backup(id:String?=null):List<TripCardDatabase.LegacyRow> = store.transaction(db) { backupRows(id) }

    fun previewRestore(rows:List<TripCardDatabase.LegacyRow>):TripCardBackup.Plan =
        store.transaction(db) { TripCardBackup.plan(backupRows(),rows) }

    fun restore(rows:List<TripCardDatabase.LegacyRow>,status:BackupStatus={ _,_,_-> }):TripCardBackup.Plan = store.transaction(db) {
        val plan=TripCardBackup.plan(backupRows(),rows)
        if(plan.fits && plan.add.isNotEmpty()) {
            val base=store.nextOrder(db)
            plan.add.forEachIndexed { i,row ->
                store.insert(db,row.saved,base+plan.add.lastIndex-i,row.alias,row.group,row.snapshot)
                status("写入数据库",(i+1).toLong(),plan.add.size.toLong())
            }
        }
        plan
    }

    companion object {
        internal fun numberKey(serial:String):String{
        val text=serial.trim().uppercase(Locale.ROOT)
        if(!Regex("[0-9A-F]{8,32}").matches(text)||text.all { it=='0' }||text.all { it=='F' })return ""
        return MessageDigest.getInstance("SHA-256").digest(("trip-card-pack:"+text).toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
    }
        internal fun scopedKey(app:Snapshot):String? {
        val appId=app.page?.id?.takeIf(String::isNotBlank) ?: return null
        val serial=numberKey(app.serial).takeIf(String::isNotBlank) ?: return null
        return appId+":"+serial
    }
        internal fun matches(observed:List<Snapshot>,old:Group):Boolean {
        val ids=observed.mapNotNull(::scopedKey).toSet()
        if(old.apps.any { scopedKey(it) in ids })return true
        // V1 entries had no application ID; require the same serial AND a matching name.
        return old.apps.singleOrNull()?.takeIf { it.page==null }
            ?.let { legacy ->
                val serial=numberKey(legacy.serial)
                val names=listOf(legacy.officialName,legacy.name,legacy.names?.card,legacy.names?.face)
                    .filterNotNull().filter { it.isNotBlank() }.toSet()
                serial.isNotBlank() && observed.count { app ->
                    numberKey(app.serial)==serial && sequenceOf(app.officialName,app.name,app.names?.card,app.names?.face)
                        .filterNotNull().any { it in names }
                }==1
            } ?: false
    }
        // Only co-observed applications or applications from previously matched cards enter this merge.
        // New snapshots replace the same application; an application not readable this time is kept.
        internal fun mergeApplications(new:List<Snapshot>,old:List<Snapshot>):List<Snapshot> =
            (new+old.filter { it.page!=null }).distinctBy { it.page?.id }
    }
}
