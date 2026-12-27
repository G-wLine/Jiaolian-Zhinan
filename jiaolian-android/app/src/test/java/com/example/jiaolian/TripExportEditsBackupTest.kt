package com.example.jiaolian

import org.junit.Assert.*
import org.junit.Test

class TripExportEditsBackupTest {
    private val a="a".repeat(64)
    private val b="b".repeat(64)
    private val saved=List(TripExport.fields.size) { "初始$it" }

    @Test fun onlyManualChangesIncludingClearedFieldsAreExported() {
        val edited=saved.toMutableList().apply {
            this[2]="李渔路八一南街口,路北"
            this[3]="自动推荐"
            this[5]=""
        }
        val overrides=TripExportEdits.manualChanges(saved,edited,setOf(0,2,5))
        assertEquals(mapOf(2 to "李渔路八一南街口,路北",5 to ""),overrides)
        val bytes=TripExportEditsBackup.encode(mapOf(a to overrides))
        assertFalse(bytes.decodeToString().contains("自动推荐"))
        assertFalse(bytes.decodeToString().contains("初始0"))
        assertEquals(mapOf(a to overrides),TripExportEditsBackup.read(bytes.inputStream()))
    }

    @Test fun restorePreservesLocalValuesAndExplicitLocalClears() {
        val plan=TripExportEditsBackup.plan(mapOf(a to mapOf(2 to "本机站点",5 to "")),
            mapOf(a to mapOf(2 to "旧站点",3 to "8折",5 to "旧备注"), b to mapOf(3 to "9折")))
        assertEquals(2,plan.ignored)
        assertEquals(2,plan.fields)
        assertEquals(mapOf(a to mapOf(3 to "8折"),b to mapOf(3 to "9折")),plan.additions)
    }

    @Test fun restoredFieldsDoNotCreateDraftsAndOnlyChangedDraftNeedsConfirmation() {
        val unchanged=TripExportBatch.Draft(b,saved,confirmed=true)
        val changed=TripExportBatch.Draft(a,saved,confirmed=true)
        val after=TripExportBatch.withRestoredFields(listOf(changed,unchanged),
            mapOf(a to mapOf(5 to ""),b to mapOf(3 to saved[3]),"c".repeat(64) to mapOf(2 to "另一站")))
        assertEquals(listOf(a,b),after.map { it.id })
        assertEquals("",after.first().fields[5])
        assertFalse(after.first().confirmed)
        assertEquals(unchanged,after.last())
    }

    @Test fun invalidBackupsDoNotReturnPartialEdits() {
        assertThrows(IllegalArgumentException::class.java) {
            TripExportEditsBackup.decode("""{"format":"jiaolian-trip-export-edits","version":1,"edits":{"$a":{"5":"可读"},"$b":{"99":"不支持"}}}""")
        }
        assertThrows(IllegalArgumentException::class.java) {
            TripExportEditsBackup.decode("""{"format":"jiaolian-card-pack","version":1,"edits":{}}""")
        }
    }
}
