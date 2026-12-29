package com.example.jiaolian

import android.content.Context
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/** Local archive and portable backup use the same fixed, versioned SQLite schema. */
internal object TripManualBackupDb {
    private const val version=1
    private const val appId=1246514501
    private const val maxFile=64L*1024*1024
    private const val maxRows=100_000
    private const val create="CREATE TABLE edits (record_id TEXT NOT NULL, fingerprint TEXT NOT NULL, data BLOB NOT NULL, active INTEGER NOT NULL, PRIMARY KEY(record_id,fingerprint))"
    private const val fileName="trip-manual-combinations.db"
    enum class Scope(val title:String,val filename:String) {
        ALL("备份全部","面条站"), ANOMALY("备份卡片异常组合","卡片异常组合"),
        OTHER("备份其他字段组合","其他字段组合"), COMPLETE("备份「不可」全字段组合","不可全字段组合");
        fun includes(value:TripManualCombination):Boolean = this==ALL || this==kind(value)
        companion object {
            fun kind(value:TripManualCombination):Scope = when {
                value.complete -> COMPLETE
                value.anomaly!=null -> ANOMALY
                else -> OTHER
            }
        }
    }
    data class Row(val id:String,val value:TripManualCombination,val active:Boolean)
    data class Plan(val incoming:List<Row>,val activate:Map<String,Map<Int,String>>,val duplicates:Int,val inactive:Int)

    private fun create(db:SQLiteDatabase) {
        db.execSQL(create)
        db.execSQL("PRAGMA application_id=$appId")
        db.version=version
    }
    private fun <T> transaction(db:SQLiteDatabase,block:()->T):T {
        db.beginTransaction()
        try { return block().also { db.setTransactionSuccessful() } } finally { db.endTransaction() }
    }
    private fun open(ctx:Context):SQLiteDatabase {
        val db=ctx.openOrCreateDatabase(fileName,Context.MODE_PRIVATE,null)
        try {
            if(db.version==0)transaction(db) { create(db) }
            check(db.version==version)
            return db
        } catch(e:Exception) { db.close();throw e }
    }

    private fun rows(db:SQLiteDatabase,validate:Boolean=false,status:BackupStatus={ _,_,_-> }):List<Row> =
        db.rawQuery("SELECT record_id,fingerprint,data,active FROM edits ORDER BY rowid",null).use { c->
            require(c.count<=maxRows)
            val ids=hashSetOf<String>()
            buildList {
                while(c.moveToNext()) {
                    val id=c.getString(0)
                    val data=c.getBlob(2)
                    val active=c.getInt(3)
                    if(validate) {
                        require(TripExportEditsBackup.validKey(id) && (active==0 || active==1))
                        require(c.getString(1)==TripManualCodec.fingerprint(data))
                        require(active==0 || ids.add(id))
                    }
                    add(Row(id,TripManualCodec.decode(data),active==1))
                    if(validate)status("校验组合",(c.position+1).toLong(),c.count.toLong())
                }
            }
        }

    private fun insert(db:SQLiteDatabase,rows:List<Row>,empty:Boolean=false,status:BackupStatus={ _,_,_-> }) {
        db.compileStatement("INSERT OR IGNORE INTO edits(record_id,fingerprint,data,active) VALUES(?,?,?,?)").use { statement->
            for((i,row) in rows.withIndex()) {
                val data=TripManualCodec.encode(row.value.rememberable() ?: continue)
                val fingerprint=TripManualCodec.fingerprint(data)
                if(row.active && !empty)db.execSQL("UPDATE edits SET active=0 WHERE record_id=? AND active=1",arrayOf(row.id))
                statement.bindString(1,row.id);statement.bindString(2,fingerprint)
                statement.bindBlob(3,data);statement.bindLong(4,if(row.active)1L else 0L)
                if(statement.executeInsert()==-1L && row.active)
                    db.execSQL("UPDATE edits SET active=1 WHERE record_id=? AND fingerprint=?",arrayOf(row.id,fingerprint))
                status(if(empty)"整理记录" else "写入数据库",(i+1).toLong(),rows.size.toLong())
            }
        }
    }

    @Synchronized
    fun current(ctx:Context,id:String):TripManualCombination? =
        open(ctx).use { db->current(db,id) }

    private fun current(db:SQLiteDatabase,id:String):TripManualCombination? =
        db.rawQuery("SELECT data FROM edits WHERE record_id=? AND active=1",arrayOf(id)).use {
            if(it.moveToFirst())TripManualCodec.decode(it.getBlob(0)).rememberable() else null
        }

    @Synchronized
    fun save(ctx:Context,prefs:SharedPreferences,id:String,values:List<String>,
             changes:Map<Int,String>,evidence:TripCardAnomaly?) {
        if(changes.isEmpty())return
        require(TripExportEditsBackup.validKey(id))
        open(ctx).use { db->transaction(db) {
            val legacy=TripExportEdits.load(prefs,id)
            val previous=current(db,id)
            val next=TripManualCombination.capture(values,changes,previous,legacy,evidence)
            insert(db,listOf(Row(id,next,true)))
        } }
    }

    private fun snapshot(db:SQLiteDatabase,prefs:SharedPreferences):List<Row> {
        val grouped=rememberable(rows(db))
        val active=grouped.filter { it.active }.mapTo(hashSetOf()) { it.id }
        return (grouped+TripExportEdits.snapshot(prefs).map { (id,values)->
            Row(id,TripManualCombination.legacy(values),id !in active)
        }).distinctBy { it.id to it.value }
    }

    @Synchronized
    fun hasData(ctx:Context,prefs:SharedPreferences,scope:Scope=Scope.ALL)=open(ctx).use { db->
        snapshot(db,prefs).any { scope.includes(it.value) }
    }

    fun export(ctx:Context,prefs:SharedPreferences,target:OutputStream,scope:Scope=Scope.ALL,
               status:BackupStatus={ _,_,_-> }):Int {
        val data=synchronized(this) { open(ctx).use { snapshot(it,prefs) } }.filter { scope.includes(it.value) }
        if(data.isEmpty())return 0
        require(data.size<=maxRows)
        withTemp(ctx) { file->
            SQLiteDatabase.openOrCreateDatabase(file,null).use { db->
                db.disableWriteAheadLogging()
                db.rawQuery("PRAGMA journal_mode=DELETE",null).use {
                    check(it.moveToFirst() && it.getString(0).equals("delete",ignoreCase=true))
                }
                transaction(db) { create(db);insert(db,data,empty=true,status=status) }
            }
            require(file.length()<=maxFile)
            file.inputStream().use { BackupProgress.copy(it,target,maxFile,file.length(),"写入文件",status) }
        }
        return data.size
    }

    private fun <T> withTemp(ctx:Context,fn:(File)->T):T {
        val file=File.createTempFile("trip-manual-",".sqlite",ctx.cacheDir)
        try { return fn(file) } finally {
            file.delete()
            File(file.path+"-journal").delete()
        }
    }

    fun read(ctx:Context,source:InputStream,total:Long?=null,status:BackupStatus={ _,_,_-> }):List<Row> = withTemp(ctx) { file->
        file.outputStream().use { BackupProgress.copy(source,it,maxFile,total,"读取文件",status) }
        status("校验文件",0,null)
        val sqlite=BackupProgress.isSqlite(file)
        if(!sqlite)file.inputStream().use { legacy->
            TripExportEditsBackup.read(legacy).map { (id,values)->Row(id,TripManualCombination.legacy(values),true) }
        } else SQLiteDatabase.openDatabase(file.path,null,SQLiteDatabase.OPEN_READONLY).use { db->
            // Do not execute any statement from, or attach, a user-selected file.
            check(db.version==version)
            db.rawQuery("PRAGMA application_id",null).use { check(it.moveToFirst() && it.getInt(0)==appId) }
            db.rawQuery("SELECT type,name,sql FROM sqlite_master WHERE name NOT LIKE 'sqlite_%'",null).use { c->
                check(c.count==1 && c.moveToFirst() && c.getString(0)=="table" && c.getString(1)=="edits" && c.getString(2)==create)
            }
            db.rawQuery("PRAGMA quick_check(1)",null).use { check(it.count==1 && it.moveToFirst() && it.getString(0)=="ok") }
            db.rawQuery("SELECT 1 FROM edits WHERE typeof(record_id)!='text' OR length(record_id)>64 OR " +
                "typeof(fingerprint)!='text' OR length(fingerprint)!=64 OR typeof(active)!='integer' OR " +
                "typeof(data)!='blob' OR length(data)>? LIMIT 1",arrayOf(TripManualCodec.maxPayload.toString())).use {
                check(!it.moveToFirst())
            }
            rows(db,true,status)
        }
    }

    private fun rememberable(rows:List<Row>):List<Row> =
        rows.mapNotNull { row->row.value.rememberable()?.let { row.copy(value=it) } }

    internal fun plan(local:List<Row>,incoming:List<Row>):Plan {
        val cleanLocal=rememberable(local)
        val known=cleanLocal.mapTo(hashSetOf()) { it.id to it.value }
        val occupied=cleanLocal.filter { it.active }.mapTo(hashSetOf()) { it.id }
        var duplicates=0
        val activate=linkedMapOf<String,Map<Int,String>>()
        val additions=rememberable(incoming).mapNotNull { row->
            if(!known.add(row.id to row.value)) { duplicates++;null }
            else {
                val active=row.active && occupied.add(row.id)
                if(active)activate[row.id]=row.value.applied()
                row.copy(active=active)
            }
        }
        return Plan(additions,activate,duplicates,additions.count { !it.active })
    }

    @Synchronized
    fun preview(ctx:Context,prefs:SharedPreferences,incoming:List<Row>):Plan =
        open(ctx).use { plan(snapshot(it,prefs),incoming) }

    @Synchronized
    fun alternatives(ctx:Context,prefs:SharedPreferences,id:String):List<TripManualCombination> =
        open(ctx).use { db->
            val results=db.rawQuery("SELECT data FROM edits WHERE record_id=? AND active=0 ORDER BY rowid DESC",arrayOf(id)).use { c->
                buildList { while(c.moveToNext())TripManualCodec.decode(c.getBlob(0)).rememberable()?.let { add(it) } }
            }
            val legacy=TripExportEdits.load(prefs,id)
            val active=current(db,id)
            (results+listOfNotNull(legacy.takeIf { it.isNotEmpty() && active!=null }
                ?.let(TripManualCombination::legacy))).distinct().filterNot { it==active }
        }

    @Synchronized
    fun activate(ctx:Context,prefs:SharedPreferences,id:String,value:TripManualCombination) =
        synchronized(TripExportBatch) {
            check(TripExportBatch.load(prefs).none { it.id==id })
            open(ctx).use { db->transaction(db) { insert(db,listOf(Row(id,value,true))) } }
        }

    @Synchronized
    fun restore(ctx:Context,prefs:SharedPreferences,incoming:List<Row>,status:BackupStatus={ _,_,_-> }):Plan =
        synchronized(TripExportBatch) {
            val result=open(ctx).use { db->
                transaction(db) {
                    val p=plan(snapshot(db,prefs),incoming)
                    insert(db,p.incoming,status=status)
                    p
                }
            }
            if(result.activate.isNotEmpty()) {
                val editor=prefs.edit()
                TripExportBatch.updateRestoredFields(prefs,editor,result.activate)
                check(editor.commit())
            }
            result
        }
}
