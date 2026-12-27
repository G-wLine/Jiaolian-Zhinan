package com.example.jiaolian

import com.google.gson.Gson
import org.junit.Assert.*
import org.junit.Test

class TripCardBackupTest {
    private val gson=Gson()
    private fun row(id:String,serial:String,alias:String?=null):TripCardDatabase.LegacyRow {
        val card=TripCardPack.Saved(id,"交通卡",serial.takeLast(4),"发卡方","地区","长期")
        val app=TripCardPack.Snapshot(TripHistory(),serial,"发卡方","卡片","交通卡",
            listOf(TripCardPack.Field("备注","字,符 \"保留\"",null)),page=CardPage.TRANSIT)
        return TripCardDatabase.LegacyRow(card,alias,gson.toJson(TripCardPack.Group(listOf(app))),null)
    }

    @Test fun portableFileKeepsOrderAliasAndSnapshot() {
        val rows=listOf(row("id1","310000001234","常用"),row("id2","310000004321"))
        assertEquals(rows,TripCardBackup.read(TripCardBackup.encode(rows).inputStream()))
    }

    @Test fun restoreSkipsSameCardEvenIfItsIndexDiffers() {
        val existing=listOf(row("current","310000001234","现有昵称"))
        val incoming=listOf(row("older","310000001234","旧昵称"),row("new","310000004321"))
        val plan=TripCardBackup.plan(existing,incoming)
        assertEquals(incoming.drop(1),plan.add)
        assertEquals(1,plan.duplicates)
        assertTrue(plan.fits)
        assertEquals("现有昵称",existing.single().alias)
    }

    @Test fun malformedFilesDoNotYieldAValidPartialBackup() {
        val entry=row("id","310000001234")
        val duplicate=TripCardBackup.encode(listOf(entry,entry))
        assertThrows(IllegalArgumentException::class.java) { TripCardBackup.read(duplicate.inputStream()) }
        assertThrows(RuntimeException::class.java) {
            TripCardBackup.decode("""{"format":"jiaolian-card-pack","version":2,"cards":[]}""")
        }
        assertThrows(RuntimeException::class.java) {
            val broken=entry.copy(group="""{"apps":[{"name":"有名字但无快照字段"}]}""")
            TripCardBackup.read(TripCardBackup.encode(listOf(entry,broken.copy(saved=broken.saved.copy(id="id2")))).inputStream())
        }
    }

    @Test fun capacityCheckRejectsOverflowBeforeWriting() {
        val existing=(0 until TripCardBackup.MAX_CARDS).map { row("id$it","31000000"+it.toString().padStart(4,'0')) }
        val plan=TripCardBackup.plan(existing,listOf(row("new","310000009999")))
        assertFalse(plan.fits)
    }
}
