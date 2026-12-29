package com.example.jiaolian

import org.junit.Assert.*
import org.junit.Test

class IssueFeedbackApiTest {
    private val report=IssueReport("读卡问题","刷卡后的读卡界面显示异常。","测试_ID-1","private@example.invalid")

    @Test fun publicPreviewContainsIdButNotPrivateContact() {
        assertNull(report.validationError())
        assertTrue(report.publicPreview().contains("提交者 ID（用户自填，未验证）：测试_ID-1"))
        assertFalse(report.publicPreview().contains(report.contact))
    }

    @Test fun duplicateContactInPublicFieldsIsRejected() {
        assertNotNull(report.copy(body="请联系 PRIVATE@example.invalid").validationError())
        assertNotNull(report.copy(publicId="123456",contact="123456").validationError())
        assertNotNull(report.copy(publicId="@not-an-id").validationError())
        assertNull(report.copy(contact="").validationError())
    }

    @Test fun unsafeOrMissingEndpointDoesNotSendAnything() {
        for(endpoint in listOf("","http://example.invalid/v1/feedback","https://user@example.invalid/v1/feedback",
            "https://example.invalid/v1/feedback?token=value","https://example.invalid/")) {
            val result=IssueFeedbackApi.submit(endpoint,"00000000-0000-4000-8000-000000000000",report)
            assertTrue(result is IssueFeedbackApi.Result.Failure)
            assertTrue((result as IssueFeedbackApi.Result.Failure).message.contains("未发送"))
        }
    }
    @Test fun sourceIsStableByEntryAndSeparateFromPublicText() {
        val expected=listOf("home","card_pack","transaction_history","card_info","fare_info","recharge_channel","search_results")
        assertEquals(expected,FeedbackSource.values().map { it.wireValue })
        assertEquals(expected.subList(1,5),(0..3).map { FeedbackSource.forCardTab(it).wireValue })
        for(source in FeedbackSource.values()) {
            val tagged=report.copy(source=source)
            val payload=com.google.gson.JsonParser.parseString(IssueFeedbackApi.submissionJson("test",tagged)).asJsonObject
            assertEquals(source.wireValue,payload.get("source").asString)
            assertEquals("android",payload.get("platform").asString)
            assertEquals(report.publicPreview(),tagged.publicPreview())
        }
        val oldPayload=com.google.gson.JsonParser.parseString(IssueFeedbackApi.submissionJson("test",report)).asJsonObject
        assertFalse(oldPayload.has("source"))
        assertEquals("android",oldPayload.get("platform").asString)
    }

    @Test fun searchFeedbackNeverPrefillsFullLookupNumber() {
        for(number in listOf("1234567890123456","1234-5678 9012 3456","卡号 １２３４５６７８")) {
            val context=searchFeedbackDetails(number,"厦门市",false)
            assertFalse(context.contains(number))
            assertTrue(context.contains("卡号查询"))
            assertTrue(context.contains("厦门市"))
        }
        assertFalse(searchFeedbackDetails("1234","厦门市",true).contains("1234"))
        assertTrue(searchFeedbackDetails("厦门公交","厦门市",false).contains("厦门公交"))
    }
    @Test fun mediaRetriesOnlyUnconfirmedSlotAndFreezesFinalPayload() {
        val a=FeedbackMedia(java.io.File("unused.jpg"),"image/jpeg","sample")
        val b=a.copy(mime="video/mp4")
        val attempt=FeedbackAttempt("request",report,listOf(a,b))
        val slots=mutableListOf<Int>()
        val payloads=mutableListOf<String>()
        val upload:(String,String,Int,FeedbackMedia)->String?={ _,id,slot,media ->
            assertEquals("request",id)
            assertEquals(listOf(a,b)[slot],media)
            slots.add(slot)
            if(slots.size==2)null else if(slot==0)"a".repeat(32) else "b".repeat(32)
        }
        val submit:(String,String,IssueReport)->IssueFeedbackApi.Result={ _,id,draft ->
            assertEquals("request",id)
            payloads.add(IssueFeedbackApi.submissionJson(id,draft))
            IssueFeedbackApi.Result.Failure("mock ambiguous")
        }
        attempt.send("mock",upload,submit)
        assertTrue(payloads.isEmpty())
        attempt.send("mock",upload,submit)
        attempt.send("mock",upload,submit)
        assertEquals(listOf(0,1,1),slots)
        assertEquals(2,payloads.size)
        assertEquals(payloads[0],payloads[1])
        val array=com.google.gson.JsonParser.parseString(payloads[0]).asJsonObject.getAsJsonArray("attachments")
        assertEquals(listOf("a".repeat(32),"b".repeat(32)),array.map { it.asString })
        val empty=com.google.gson.JsonParser.parseString(IssueFeedbackApi.submissionJson("request",report)).asJsonObject
        assertFalse(empty.has("attachments"))
    }
    @Test fun successfulReceiptMustMatchExactRequest() {
        val id="8c22631d-cdfc-4254-bbef-b90bb85333b8"
        val different="8c22631d-cdfc-4254-bbef-b90bb85333b9"
        assertEquals(IssueFeedbackApi.Result.Success(42,id),
            IssueFeedbackApi.validateSuccessReceipt(id,"""{"number":42,"feedbackId":"$id"}"""))
        for(raw in listOf("""{"number":42,"feedbackId":"$different"}""",
            """{"number":42,"feedbackId":"${id.uppercase()}"}""",
            """{"number":"42","feedbackId":"$id"}""","""{"number":12.5,"feedbackId":"$id"}""")) {
            assertTrue(IssueFeedbackApi.validateSuccessReceipt(id,raw) is IssueFeedbackApi.Result.Failure)
        }
        assertEquals(IssueFeedbackApi.StatusReceipt("created",42),
            IssueFeedbackApi.validateStatusReceipt(id,"""{"state":"created","number":42,"feedbackId":"$id"}"""))
        assertEquals(IssueFeedbackApi.StatusReceipt("unknown"),
            IssueFeedbackApi.validateStatusReceipt(id,"""{"state":"unknown","feedbackId":"$id"}"""))
        assertNull(IssueFeedbackApi.validateStatusReceipt(id,"""{"state":"created","number":42,"feedbackId":"$different"}"""))
    }
}
