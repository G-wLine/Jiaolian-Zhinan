package com.example.jiaolian

import org.junit.Assert.*
import org.junit.Test

class TripManualCombinationTest {
    private val id="a".repeat(64)
    private val second="b".repeat(64)
    private fun values()=listOf("卡名","公交","线路站点","原价","提供者","备注","型号","1234","4321","终端","版本A","2026-12-27")

    @Test fun cardGroupKeepsExactPpseAndMatchingFields() {
        val evidence=TripCardAnomaly(listOf("PPSE异常","城市代码不一致"),"6F0000009000","第一行\n详细解析")
        val after=values().toMutableList().apply { this[0]="新卡名";this[8]="";this[5]="含,备注" }
        val combination=TripManualCombination.capture(after,mapOf(0 to "新卡名",8 to "",5 to "含,备注"),null,emptyMap(),evidence)
        val restored=TripManualCodec.decode(TripManualCodec.encode(combination))
        assertEquals(combination.copy(anomaly=evidence.copy(items=evidence.items.sorted())),restored)
        assertEquals(setOf(0,5,7,8,10),restored.values.keys)
        assertEquals(setOf(0,5,8),restored.manual)
        assertEquals("",restored.applied()[8])
        assertFalse(restored.applied().containsKey(4))
    }

    @Test fun onlyManualUnavailableCapturesAllFields() {
        val after=values().toMutableList().apply { this[3]="不可入闸";this[9]="" }
        val combination=TripManualCombination.capture(after,mapOf(3 to after[3]),null,emptyMap(),null)
        assertTrue(combination.complete)
        assertEquals(after,combination.applied().toSortedMap().values.toList())
        assertEquals(setOf(3),combination.manual)
        val notUserEdited=TripManualCombination.capture(after,mapOf(1 to after[1]),null,emptyMap(),null)
        assertFalse(notUserEdited.complete)
        assertEquals(setOf(1),notUserEdited.values.keys)
        val revised=TripManualCombination.capture(values(),mapOf(3 to "原价"),combination,emptyMap(),null)
        assertFalse(revised.complete)
        assertEquals(mapOf(3 to "原价"),revised.applied())
    }

    @Test fun fullSnapshotCanBeEditedWithoutLosingOtherFields() {
        val after=values().toMutableList().apply { this[3]="不可";this[7]="" }
        val before=TripManualCombination.capture(after,mapOf(3 to "不可"),null,emptyMap(),null)
        after[5]="更新"
        val revised=TripManualCombination.capture(after,mapOf(5 to "更新"),before,emptyMap(),null)
        assertTrue(revised.complete)
        assertEquals(setOf(3,5),revised.manual)
        assertEquals("",revised.values[7])
        assertEquals("更新",revised.values[5])
    }

    @Test fun restoreDoesNotMixGroupsAndOnlyActivatesWhenNoLocalGroup() {
        val local=TripManualBackupDb.Row(id,TripManualCombination.legacy(mapOf(0 to "本机",5 to "")),true)
        val conflict=TripManualBackupDb.Row(id,TripManualCombination.legacy(mapOf(0 to "外部",7 to "1111")),true)
        val fresh=conflict.copy(id=second)
        val older=fresh.copy(value=TripManualCombination.legacy(mapOf(0 to "过往组合")),active=false)
        val result=TripManualBackupDb.plan(listOf(local),listOf(local,conflict,fresh,older))
        assertEquals(1,result.duplicates)
        assertEquals(listOf(conflict.copy(active=false),fresh,older),result.incoming)
        assertEquals(mapOf(second to fresh.value.values),result.activate)
        assertEquals(2,result.inactive)
        val again=TripManualBackupDb.plan(listOf(local)+result.incoming,listOf(local,conflict,fresh,older))
        assertEquals(4,again.duplicates)
        assertTrue(again.incoming.isEmpty())
    }

    @Test fun chip86DoesNotEnterCandidatesOrOverrideAReadValue() {
        assertEquals(listOf("0022 甲", "ff26 乙"),CardManufacturers.chipCandidates(
            listOf("0022 甲","8626 华虹","86AF 厂商","86","ff26 乙")))
        assertEquals("8626 华虹",CardManufacturers.display("8626 华虹"))
        assertTrue(CardManufacturers.rememberExportField(7,"8626"))
        val full=values().toMutableList().apply { this[3]="不可"; this[8]="8626" }
        val snapshot=TripManualCombination.capture(full,mapOf(3 to "不可"),null,emptyMap(),null)
        val saved=requireNotNull(snapshot.rememberable())
        assertEquals("",saved.values[8])
        assertFalse(8 in saved.applied())
        assertTrue(saved.complete)
        assertEquals(saved,TripManualCodec.decode(TripManualCodec.encode(saved)))
        val old=TripManualBackupDb.Row(id,TripManualCombination.legacy(mapOf(1 to "公交",8 to "86ab")),true)
        val masked=TripManualBackupDb.plan(emptyList(),listOf(old))
        assertEquals(mapOf(1 to "公交"),masked.activate[id])
        assertFalse(8 in masked.incoming.single().value.values)
        assertNull(TripManualCombination.legacy(mapOf(8 to "86ab")).rememberable())
    }

    @Test fun rejectsTruncatedInvalidAndTrailingData() {
        val data=TripManualCodec.encode(TripManualCombination.legacy(mapOf(0 to "Unicode 🚅\n\",",7 to "")))
        assertEquals(mapOf(0 to "Unicode 🚅\n\",",7 to ""),TripManualCodec.decode(data).values)
        for(bad in listOf(data.copyOf(3),data+byteArrayOf(1),ByteArray(TripManualCodec.maxPayload+1))) {
            assertTrue(runCatching { TripManualCodec.decode(bad) }.isFailure)
        }
    }
}
