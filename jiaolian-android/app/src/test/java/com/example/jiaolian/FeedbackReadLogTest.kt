package com.example.jiaolian

import org.junit.Assert.*
import org.junit.Test

class FeedbackReadLogTest {
    private fun file()=ByteArray(57).apply {
        this[0]=1
        this[1]=2
        this[54]=3
        this[55]=0x90.toByte()
    }

    @Test fun identitySlotsAreReplacedWithoutLosingTheSegment() {
        val raw=file()
        val marker="IDENTITY-MUST-NOT-LEAK".toByteArray()
        marker.copyInto(raw,2,endIndex=20)
        for(i in 22 until 54)raw[i]=0x67
        val safe=HolderFieldCheck.standardLog("交通部持卡人基本信息",raw)
        assertTrue(safe.contains("0102"+"00".repeat(52)+"039000"))
        assertTrue(safe.contains("不是卡片原值"))
        assertFalse(safe.contains("67".repeat(16)))
        val capture=FeedbackReadLog.of(listOf(FeedbackReadLog.MARKER+safe))!!
        assertEquals(1,capture.sections.size)
        assertEquals(safe,capture.sections.first().content)
    }

    @Test fun knownPaddingAndMetadataAreNotReportedAsIdentity() {
        val raw=file()
        for(i in 2 until 54)raw[i]=listOf(0x20,0x00,0xff)[i%3].toByte()
        assertEquals(HolderFieldCheck.Result.PLACEHOLDER,HolderFieldCheck.standard(raw))
        assertEquals(HolderFieldCheck.Result.PRESENT,HolderFieldCheck.standard(raw.apply { this[53]=0x41 }))
    }

    @Test fun unreadableAndMissingFilesKeepStatusButNotPayload() {
        val unknown=byteArrayOf(0x45,0x67,0x69,0x82.toByte())
        val redacted=HolderFieldCheck.standardLog("住建部持卡人基本信息",unknown)
        assertTrue(redacted.contains("状态 6982"))
        assertTrue(redacted.contains("占位"))
        assertFalse(redacted.contains("4567"))
        assertEquals(HolderFieldCheck.Result.ABSENT,HolderFieldCheck.standard(byteArrayOf(0x6a,0x82.toByte())))
    }

    @Test fun normalTransitNumbersRemainAndBankPayloadDoesNot() {
        val transit="APDU|TUnion|SFI15|9000|00B095001E|31000012345678909000"
        val bank="APDU|金融|银联借记|9000|00A40400|PERSONAL"
        val log=FeedbackReadLog.of(listOf(transit,bank))!!
        assertEquals(transit,log.sections[0].content)
        assertFalse(log.sections[1].content.contains("PERSONAL"))
        assertNull(FeedbackReadLog.of(emptyList()))
    }

    @Test fun nonstandardTaggedNamesAndPhonesAreMaskedWithoutDroppingOtherBytes() {
        val raw="v=4;cardholder name: Example Person; phone number: 13900000000;balance=2".toByteArray()
            .joinToString("") { "%02X".format(it) }+"9000"
        val line="APDU|地方钱包|私有公开文件|9000|00B0980000|$raw"
        val safe=PlainIdentityMask.line(line)
        assertTrue(safe.contains("疑似明文身份信息"))
        assertFalse(safe.contains("4578616D706C6520506572736F6E"))
        assertFalse(safe.contains("3133393030303030303030"))
        assertTrue(safe.contains("62616C616E63653D329000"))
        assertEquals(1,FeedbackReadLog.of(listOf(safe))!!.sections.size)
    }

    @Test fun nonstandardGb18030LabelIsMarkedWithoutStoringTheValue() {
        val chars=java.nio.charset.Charset.forName("GB18030")
        val example="测试样例"
        fun hex(s:String)=s.toByteArray(chars).joinToString("") { "%02X".format(it) }
        val payload=hex("姓名：$example;")+ "9000"
        val sink=SafeReadLog()
        sink.add("APDU|地方钱包|私有公开文件|9000|00B0980000|$payload")
        assertTrue(sink.single().contains("已用 00 占位"))
        assertFalse(sink.single().contains(hex(example)))
        assertTrue(sink.single().contains(hex("姓名：")))
    }

    @Test fun anUnlabelledIdNeedsBirthDateAndChecksumAndDoesNotMaskSerialFields() {
        fun row(cmd:String, id:String):String {
            val hex=id.toByteArray().joinToString("") { "%02X".format(it) }
            return "APDU|TUnion|文件|9000|$cmd|${hex}9000"
        }
        val stem="11010120000229333"
        val weights=listOf(7,9,10,5,8,4,2,1,6,3,7,9,10,5,8,4,2)
        val sample=stem+"10X98765432"[stem.mapIndexed { i,c->c.digitToInt()*weights[i] }.sum()%11]
        val valid=row("00B0980000",sample)
        assertTrue(PlainIdentityMask.line(valid).contains("疑似明文身份信息"))
        val wrong=row("00B0980000",sample.dropLast(1)+(if(sample.last()=='0') '1' else '0'))
        assertEquals(wrong,PlainIdentityMask.line(wrong))
        val serial=row("00B095001E",sample)
        assertEquals(serial,PlainIdentityMask.line(serial))
    }

    @Test fun multipleTextLabelsKeepAllValuesOutIncludingMultiwordName() {
        val text="cardholder name: Example Person phone number: 13900000000; balance=2"
        val safe=PlainIdentityMask.line(text)
        assertTrue(safe.contains("cardholder name: [占位] phone number: [占位]"))
        assertTrue(safe.contains("balance=2"))
        assertFalse(safe.contains("Person"))
        assertFalse(safe.contains("13900000000"))
    }
}
