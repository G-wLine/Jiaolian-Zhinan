package com.example.jiaolian

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/** Fixed, versioned transport database. Never attach a picked file to the local database. */
internal object TripCardBackupSqlite {
    private const val APP_ID=1246514502
    private const val VERSION=1
    private const val CHUNK=128*1024
    private const val PAYLOAD_LIMIT=32*1024*1024
    private const val FILE_LIMIT=36L*1024*1024
    private const val CREATE="CREATE TABLE backup_payload (seq INTEGER PRIMARY KEY, data BLOB NOT NULL)"

    private fun <T> temporary(ctx:Context,fn:(File)->T):T {
        val file=File.createTempFile("card-backup-",".sqlite",ctx.cacheDir)
        try { return fn(file) } finally {
            listOf("","-journal","-wal","-shm").forEach { File(file.path+it).delete() }
        }
    }

    fun export(ctx:Context,rows:List<TripCardDatabase.LegacyRow>,output:OutputStream,status:BackupStatus) {
        require(rows.isNotEmpty() && rows.size<=TripCardBackup.MAX_CARDS)
        status("整理记录",0,null)
        val bytes=TripCardBackup.encode(rows)
        temporary(ctx) { file->
            SQLiteDatabase.openOrCreateDatabase(file,null).use { db->
                db.disableWriteAheadLogging()
                db.rawQuery("PRAGMA journal_mode=DELETE",null).use {
                    check(it.moveToFirst() && it.getString(0).equals("delete",ignoreCase=true))
                }
                db.beginTransaction()
                try {
                    db.execSQL(CREATE)
                    db.execSQL("PRAGMA application_id=$APP_ID")
                    db.version=VERSION
                    db.compileStatement("INSERT INTO backup_payload(seq,data) VALUES(?,?)").use { statement ->
                        var offset=0
                        var seq=0L
                        while(offset<bytes.size) {
                            val end=(offset+CHUNK).coerceAtMost(bytes.size)
                            statement.bindLong(1,seq++)
                            statement.bindBlob(2,bytes.copyOfRange(offset,end))
                            check(statement.executeInsert()!=-1L)
                            offset=end
                            status("整理记录",offset.toLong(),bytes.size.toLong())
                        }
                    }
                    db.setTransactionSuccessful()
                } finally { db.endTransaction() }
            }
            file.inputStream().use { BackupProgress.copy(it,output,FILE_LIMIT,file.length(),"写入文件",status) }
        }
    }

    fun read(ctx:Context,input:InputStream,total:Long?,status:BackupStatus):List<TripCardDatabase.LegacyRow> = temporary(ctx) { file->
        file.outputStream().use { BackupProgress.copy(input,it,FILE_LIMIT,total,"读取文件",status) }
        status("校验文件",0,null)
        if(!BackupProgress.isSqlite(file))file.inputStream().use(TripCardBackup::read)
        else SQLiteDatabase.openDatabase(file.path,null,SQLiteDatabase.OPEN_READONLY).use { db->
            require(db.version==VERSION)
            db.rawQuery("PRAGMA application_id",null).use { require(it.moveToFirst() && it.getInt(0)==APP_ID) }
            db.rawQuery("SELECT type,name,sql FROM sqlite_master WHERE name NOT LIKE 'sqlite_%'",null).use {
                require(it.count==1 && it.moveToFirst() && it.getString(0)=="table" &&
                    it.getString(1)=="backup_payload" && it.getString(2)==CREATE)
            }
            db.rawQuery("PRAGMA quick_check(1)",null).use { require(it.count==1 && it.moveToFirst() && it.getString(0)=="ok") }
            db.rawQuery("SELECT 1 FROM backup_payload WHERE typeof(data)!='blob' OR length(data) NOT BETWEEN 1 AND ? LIMIT 1",
                arrayOf(CHUNK.toString())).use { require(!it.moveToFirst()) }
            val output=ByteArrayOutputStream()
            db.rawQuery("SELECT seq,data FROM backup_payload ORDER BY seq",null).use {
                require(it.count in 1..(PAYLOAD_LIMIT/CHUNK))
                var seq=0
                while(it.moveToNext()) {
                    require(it.getLong(0)==seq++.toLong())
                    val bytes=it.getBlob(1)
                    require(output.size()+bytes.size<=PAYLOAD_LIMIT)
                    output.write(bytes)
                    status("校验文件",seq.toLong(),it.count.toLong())
                }
            }
            status("核对卡片内容",0,null)
            output.toByteArray().inputStream().use(TripCardBackup::read)
        }
    }
}
