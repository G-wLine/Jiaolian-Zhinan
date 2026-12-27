package com.example.jiaolian

import android.content.ContentValues
import android.content.Context
import android.database.DatabaseUtils
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.google.gson.JsonParser

/** Local card metadata is indexed in SQLite; version-compatible application snapshots stay JSON. */
internal class TripCardDatabase private constructor(context:Context):
    SQLiteOpenHelper(context,"trip-card-pack.db",null,1) {
    override fun onCreate(db:SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE cards (
                id TEXT NOT NULL PRIMARY KEY,
                sort_order INTEGER NOT NULL,
                name TEXT NOT NULL,
                last4 TEXT NOT NULL,
                issuer TEXT NOT NULL,
                area TEXT NOT NULL,
                validity TEXT NOT NULL,
                alias TEXT,
                group_json TEXT,
                snapshot_json TEXT
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX card_order ON cards(sort_order DESC)")
        db.execSQL("CREATE TABLE metadata (name TEXT NOT NULL PRIMARY KEY, value TEXT NOT NULL)")
    }

    override fun onUpgrade(db:SQLiteDatabase,oldVersion:Int,newVersion:Int) {
        error("No card database migration from $oldVersion to $newVersion")
    }

    data class LegacyRow(
        val saved:TripCardPack.Saved,val alias:String?,val group:String?,val snapshot:String?
    )
    data class LegacyPlan(val rows:List<LegacyRow>,val allRecognized:Boolean)

    companion object {
        @Volatile private var instance:TripCardDatabase?=null
        fun get(context:Context):TripCardDatabase = instance ?: synchronized(this) {
            instance ?: TripCardDatabase(context.applicationContext).also { instance=it }
        }
        internal fun planLegacy(values:Map<String,*>):LegacyPlan {
            if(values.isEmpty())return LegacyPlan(emptyList(),true)
            val source=(values["cards"] as? String) ?: return LegacyPlan(emptyList(),false)
            val list=runCatching { JsonParser.parseString(source).asJsonArray }.getOrNull()
                ?:return LegacyPlan(emptyList(),false)
            val ids=mutableSetOf<String>()
            val keys=mutableSetOf("cards")
            val rows=list.mapNotNull { json ->
                runCatching {
                    val card=json.asJsonObject
                    fun field(name:String)=card.get(name)?.takeUnless { it.isJsonNull }?.asString.orEmpty()
                    val id=field("id")
                    require(id.isNotBlank() && id !in ids)
                    val saved=TripCardPack.Saved(id,field("name"),field("last4"),field("issuer"),field("area"),field("validity"))
                    fun text(prefix:String):String? {
                        val key=prefix+id
                        val value=values[key] ?: return null
                        require(value is String)
                        keys.add(key)
                        return value
                    }
                    LegacyRow(saved,text("alias:"),text("group:"),text("snapshot:")).also { ids.add(id) }
                }.getOrNull()
            }
            return LegacyPlan(rows,rows.size==list.size() && keys.containsAll(values.keys))
        }
    }

    fun open(context:Context):SQLiteDatabase {
        val old=context.getSharedPreferences("trip_card_pack_v1",Context.MODE_PRIVATE)
        val db=writableDatabase
        // Mark the import in the same transaction as rows. Never reimport stale XML after a user deletes a card.
        val preserveLegacy=transaction(db) {
            val flag=db.rawQuery("SELECT value FROM metadata WHERE name='prefs_import_v1'",null).use {
                if(it.moveToFirst())it.getString(0) else null
            }
            if(flag!=null)flag!="complete" else {
                val plan=planLegacy(old.all)
                plan.rows.forEachIndexed { i,row ->
                    insert(db,row.saved,(plan.rows.size-i).toLong(),row.alias,row.group,row.snapshot)
                }
                db.execSQL("INSERT INTO metadata(name,value) VALUES('prefs_import_v1',?)",
                    arrayOf(if(plan.allRecognized)"complete" else "partial"))
                !plan.allRecognized
            }
        }
        if(!preserveLegacy && old.all.isNotEmpty())old.edit().clear().commit()
        return db
    }

    inline fun <T> transaction(db:SQLiteDatabase,action:()->T):T {
        db.beginTransaction()
        return try { action().also { db.setTransactionSuccessful() } }
        finally { db.endTransaction() }
    }

    fun rows(db:SQLiteDatabase):List<TripCardPack.Saved> = db.rawQuery(
        "SELECT id,name,last4,issuer,area,validity FROM cards ORDER BY sort_order DESC",null).use { cursor ->
        buildList {
            while(cursor.moveToNext())add(TripCardPack.Saved(cursor.getString(0),cursor.getString(1),
                cursor.getString(2),cursor.getString(3),cursor.getString(4),cursor.getString(5)))
        }
    }

    fun parts(db:SQLiteDatabase,id:String):Triple<String?,String?,String?>?=db.rawQuery(
        "SELECT alias,group_json,snapshot_json FROM cards WHERE id=?",arrayOf(id)).use {
        if(it.moveToFirst()) Triple(it.getString(0),it.getString(1),it.getString(2)) else null
    }

    fun rename(db:SQLiteDatabase,id:String,alias:String?):Boolean =
        db.update("cards",ContentValues().apply { put("alias",alias) },"id=?",arrayOf(id)) == 1

    fun insert(db:SQLiteDatabase,saved:TripCardPack.Saved,sortOrder:Long,alias:String?,group:String?,snapshot:String?) {
        db.insertOrThrow("cards",null,ContentValues().apply {
            put("id",saved.id)
            put("sort_order",sortOrder)
            put("name",saved.name)
            put("last4",saved.last4)
            put("issuer",saved.issuer)
            put("area",saved.area)
            put("validity",saved.validity)
            put("alias",alias)
            put("group_json",group)
            put("snapshot_json",snapshot)
        })
    }

    fun nextOrder(db:SQLiteDatabase):Long=DatabaseUtils.longForQuery(
        db,"SELECT COALESCE(MAX(sort_order),0)+1 FROM cards",null)
    fun remove(db:SQLiteDatabase,id:String):Boolean=db.delete("cards","id=?",arrayOf(id))==1
}
