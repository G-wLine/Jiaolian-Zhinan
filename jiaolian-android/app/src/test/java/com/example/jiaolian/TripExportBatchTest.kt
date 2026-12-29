package com.example.jiaolian

import android.content.SharedPreferences
import java.lang.reflect.Proxy
import org.junit.Assert.*
import org.junit.Test

class TripExportBatchTest {
    private val valid = listOf("卡甲", "上海地铁", "航头(18)", "基准价", "用户", "备注", "", "000a", "000b",
        "000000032407", "", "2000-01-01")

    private fun prefs(): SharedPreferences {
        val stored = mutableMapOf<String, String>()
        fun editor(): SharedPreferences.Editor {
            val pending = mutableMapOf<String, String>()
            return Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences.Editor::class.java)) {
                proxy, method, args ->
                when (method.name) {
                    "putString" -> { pending[args!![0] as String] = args[1] as String; proxy }
                    "commit" -> { stored.putAll(pending); true }
                    else -> error("Unexpected Editor call: ${method.name}")
                }
            } as SharedPreferences.Editor
        }
        return Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences::class.java)) {
            _, method, args ->
            when (method.name) {
                "getString" -> stored[args!![0] as String] ?: args[1]
                "edit" -> editor()
                else -> error("Unexpected SharedPreferences call: ${method.name}")
            }
        } as SharedPreferences
    }

    @Test fun mixedCardsPersistAndEditingRequiresConfirmationAgain() {
        val prefs = prefs()
        val a = TripExportBatch.stableId("卡甲", "交易")
        val b = TripExportBatch.stableId("卡乙", "交易")
        assertNotEquals(a, b)
        assertNotEquals(TripExportBatch.stableId("a", "bc"), TripExportBatch.stableId("ab", "c"))
        assertTrue(TripExportBatch.save(prefs, a, valid, confirmed = true))
        assertTrue(TripExportBatch.save(prefs, b, listOf("卡乙") + valid.drop(1), confirmed = true))
        assertTrue(TripExportBatch.canExport(TripExportBatch.load(prefs)))
        val changed = valid.toMutableList().apply { this[5] = "更正" }
        assertTrue(TripExportBatch.save(prefs, a, changed))
        val queue = TripExportBatch.load(prefs)
        assertEquals(listOf(a, b), queue.map { it.id })
        assertEquals("更正", queue.first().fields[5])
        assertFalse(queue.first().confirmed)
        assertTrue(queue.last().confirmed)
        assertEquals("", TripExportBatch.clipboard(queue))
        assertEquals("", TripExportBatch.csv(queue))
        assertFalse(TripExportBatch.save(prefs, a, changed.take(4), confirmed = true))
        assertEquals(queue, TripExportBatch.load(prefs))
        assertTrue(TripExportBatch.remove(prefs, a))
        assertEquals(listOf(b), TripExportBatch.load(prefs).map { it.id })
        assertFalse(TripExportBatch.remove(prefs, a))
    }

    @Test fun unverifiedTerminalCannotBeConfirmedOrExportedButManualChoiceOrClearingWorks() {
        val storage=prefs()
        val unresolved=valid.toMutableList().apply { this[6]="久誉JY-0712（待核实）" }
        assertEquals(6,TripExport.missing(unresolved))
        assertTrue(TripExportBatch.save(storage,"terminal",unresolved))
        assertFalse(TripExportBatch.save(storage,"terminal",unresolved,confirmed=true))
        val pretendConfirmed=listOf(TripExportBatch.Draft("terminal",unresolved,true))
        assertFalse(TripExportBatch.canExport(pretendConfirmed))
        assertEquals("",TripExportBatch.clipboard(pretendConfirmed))
        assertEquals("",TripExportBatch.csv(pretendConfirmed))
        val selected=unresolved.toMutableList().apply { this[6]="久誉JY-0712" }
        assertTrue(TripExportBatch.save(storage,"terminal",selected,confirmed=true))
        assertFalse(TripExportBatch.csv(TripExportBatch.load(storage)).contains("待核实"))
        val cleared=unresolved.toMutableList().apply { this[6]="" }
        val clearedEdits=TripExportEdits.manualChanges(unresolved,cleared,setOf(6))
        assertEquals(mapOf(6 to ""),clearedEdits)
        assertEquals("",TripExportEdits.merge(unresolved,clearedEdits)[6])
        assertTrue(TripExportBatch.save(storage,"terminal",cleared,confirmed=true))
        assertEquals("",TripExportBatch.load(storage).single().fields[6])
        assertTrue(TripExportBatch.canExport(TripExportBatch.load(storage)))
    }

    @Test fun pendingFareUsesSameSingleDeletionAndBatchGuard() {
        assertTrue(TripExportReview.clearOnSingleDeletion(3,"9折 或 基准价（待核实）",1,0))
        assertTrue(TripExportReview.clearOnSingleDeletion(3,"9折 或 基准价",1,0))
        assertTrue(TripExportReview.clearOnSingleDeletion(6,"久誉JY-0712（未核实）",1,0))
        assertEquals("久誉JY-0712（待核实）",TripExportReview.display(6,"久誉JY-0712（未核实）"))
        assertEquals("9折 或 基准价（待核实）",TripExportReview.display(3,"9折 或 基准价"))
        assertFalse(TripExportReview.clearOnSingleDeletion(3,"9折",1,0))
        assertFalse(TripExportReview.clearOnSingleDeletion(5,"备注（待核实）",1,0))
        val pending=valid.toMutableList().apply { this[3]="9折 或 基准价（待核实）" }
        val storage=prefs()
        assertEquals(3,TripExport.missing(pending))
        assertFalse(TripExportBatch.save(storage,"fare",pending,confirmed=true))
        pending[3]=""
        assertEquals(3,TripExport.missing(pending)) // Usage remains required after clearing.
    }

    @Test fun successfulOutputRemovesOnlyTheExportedSnapshots() {
        val prefs=prefs()
        assertTrue(TripExportBatch.save(prefs,"same",valid,confirmed=true))
        assertTrue(TripExportBatch.save(prefs,"edited",valid,confirmed=true))
        val outgoing=TripExportBatch.load(prefs)
        // The stored preview survives recreation before the file picker returns.
        assertEquals(outgoing,TripExportBatch.decode(TripExportBatch.encode(outgoing)))
        val changed=valid.toMutableList().apply { this[5]="之后修改" }
        assertTrue(TripExportBatch.save(prefs,"edited",changed))
        assertTrue(TripExportBatch.save(prefs,"new",valid))
        // On cancel or failure no snapshot is consumed.
        assertTrue(TripExportBatch.removeExported(prefs,emptyList()))
        assertEquals(listOf("same","edited","new"),TripExportBatch.load(prefs).map { it.id })
        assertTrue(TripExportBatch.removeExported(prefs,outgoing))
        assertEquals(listOf("edited","new"),TripExportBatch.load(prefs).map { it.id })
        assertEquals("之后修改",TripExportBatch.load(prefs).first().fields[5])
    }

    @Test fun restoringOverridesUpdatesMatchingDraftAndKeepsLocalChanges() {
        val prefs=prefs()
        val id=TripExportBatch.stableId("卡甲","交易")
        val other=TripExportBatch.stableId("卡乙","交易")
        assertTrue(TripExportBatch.save(prefs,id,valid,confirmed=true))
        assertTrue(TripExportBatch.save(prefs,other,valid,confirmed=true))
        TripExportEdits.restore(prefs,mapOf(id to mapOf(3 to "本机优惠",5 to "")))
        val imported=TripExportEdits.restore(prefs,mapOf(id to mapOf(2 to "备份站点",3 to "旧优惠",5 to "旧备注")))
        assertEquals(1,imported.fields)
        assertEquals(2,imported.ignored)
        assertEquals(mapOf(2 to "备份站点",3 to "本机优惠",5 to ""),TripExportEdits.load(prefs,id))
        val drafts=TripExportBatch.load(prefs)
        assertFalse(drafts.first().confirmed)
        assertEquals("备份站点",drafts.first().fields[2])
        assertTrue(drafts.last().confirmed)
    }

    @Test fun serializationPreservesAllFieldsAndQuotesCsv() {
        val special = valid.toMutableList().apply { this[5] = "甲,\"乙\"\r\n丙" }
        val queued = listOf(TripExportBatch.Draft("1", special, true))
        assertEquals(queued, TripExportBatch.decode(TripExportBatch.encode(queued)))
        assertEquals("", TripExportBatch.csv(emptyList()))
        val expected = TripExport.fields.joinToString(",") +
            "\r\n卡甲,上海地铁,航头(18),基准价,用户,\"甲,\"\"乙\"\"\r\n丙\",,000a,000b,000000032407,,2000-01-01\r\n"
        assertEquals(expected, TripExportBatch.csv(queued))
        assertTrue(TripExportBatch.clipboard(queued).contains("/000000032407//2000-01-01"))
        assertFalse(TripExportBatch.canExport(listOf(TripExportBatch.Draft("2", emptyList(), true))))
    }
    @Test fun verifiedVirtualCardCannotKeepOrRestoreManufacturerFields() {
        val prefs=prefs()
        assertTrue(TripExportBatch.save(prefs,"wuhan",valid,confirmed=true,manufacturersLocked=true))
        val draft=TripExportBatch.load(prefs).single()
        assertTrue(draft.manufacturersLocked)
        assertEquals(listOf("",""),draft.fields.subList(7,9))
        assertEquals(draft,TripExportBatch.decode(TripExportBatch.encode(listOf(draft))).single())
        val restored=TripExportBatch.withRestoredFields(listOf(draft),mapOf("wuhan" to mapOf(7 to "000a",8 to "000b")))
        assertEquals(draft,restored.single())
        assertTrue(TripExportBatch.save(prefs,"wuhan",valid,confirmed=true))
        assertEquals(draft,TripExportBatch.load(prefs).single())
        assertFalse(TripExportBatch.csv(listOf(draft)).contains("000a"))
        assertFalse(TripExportBatch.clipboard(listOf(draft)).contains("000b"))
        assertEquals(listOf("000a","000b"),TripExport.exportMakerPolicy(valid,false).subList(7,9))
    }

}
