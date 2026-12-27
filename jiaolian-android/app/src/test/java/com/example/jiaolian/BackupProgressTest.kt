package com.example.jiaolian

import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class BackupProgressTest {
    @Test fun chineseNameKeepsChineseAndRemovesPathCharacters() {
        assertTrue(BackupProgress.filename("美格泰/测试卡").matches(Regex("美格泰_测试卡_\\d{8}-\\d{6}\\.sqlite")))
        assertTrue(BackupProgress.filename("卡包").startsWith("卡包_"))
    }

    @Test fun boundedCopyReportsRealByteCount() {
        val bytes=ByteArray(270_000) { (it%255).toByte() }
        val output=ByteArrayOutputStream()
        val reported=mutableListOf<Long>()
        BackupProgress.copy(bytes.inputStream(),output,bytes.size.toLong(),bytes.size.toLong(),"写入文件") { phase,done,total->
            assertEquals("写入文件",phase)
            assertEquals(bytes.size.toLong(),total)
            reported.add(done)
        }
        assertArrayEquals(bytes,output.toByteArray())
        assertEquals(0L,reported.first())
        assertEquals(bytes.size.toLong(),reported.last())
        assertTrue(reported.zipWithNext().all { (first,second)-> first<second })
        assertTrue(runCatching {
            BackupProgress.copy(bytes.inputStream(),ByteArrayOutputStream(),1L,null,"读取文件") { _,_,_-> }
        }.isFailure)
    }

    @Test fun backupCategoriesDoNotDuplicateCompleteCombinationsWithAnomalies() {
        val ordinary=TripManualCombination.legacy(mapOf(0 to "测试"))
        val anomaly=ordinary.copy(anomaly=TripCardAnomaly(listOf("PPSE异常"),"6A82","未提供目录"))
        val complete=anomaly.copy(complete=true)
        val cases=listOf(ordinary,anomaly,complete)
        val scopes=TripManualBackupDb.Scope.values()
        assertEquals(3,cases.count(TripManualBackupDb.Scope.ALL::includes))
        for(scope in scopes.filterNot { it==TripManualBackupDb.Scope.ALL })assertEquals(1,cases.count(scope::includes))
        assertEquals(TripManualBackupDb.Scope.COMPLETE,TripManualBackupDb.Scope.kind(complete))
        assertEquals("6A82",complete.anomaly!!.ppseResponse)
    }
}
