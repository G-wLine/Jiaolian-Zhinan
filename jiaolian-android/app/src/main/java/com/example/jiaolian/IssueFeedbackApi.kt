package com.example.jiaolian

import com.google.gson.Gson
import com.google.gson.JsonParser
import java.net.URI
import javax.net.ssl.HttpsURLConnection

internal enum class FeedbackSource(val wireValue:String,val section:String) {
    HOME("home","首页"),
    CARD_PACK("card_pack","我的卡包"),
    TRANSACTION_HISTORY("transaction_history","卡内记录"),
    CARD_INFO("card_info","卡片信息"),
    FARE_INFO("fare_info","优惠信息"),
    RECHARGE_CHANNEL("recharge_channel","充值渠道"),
    SEARCH_RESULTS("search_results","搜索结果");

    companion object {
        fun forCardTab(tab:Int) = when(tab) {
            0 -> CARD_PACK
            1 -> TRANSACTION_HISTORY
            2 -> CARD_INFO
            3 -> FARE_INFO
            else -> error("Invalid card feedback tab")
        }
    }
}

internal fun searchFeedbackDetails(keyword:String, area:String, isCardLookup:Boolean):String {
    val visibleKeyword=if(isCardLookup || keyword.count { it.isDigit() }>=8) "卡号查询" else keyword
    return "搜索条件：\n关键词：$visibleKeyword\n行政区划：$area\n请补充新渠道信息："
}

internal data class IssueContact(val platform:String,val account:String)

internal data class IssueReport(val title:String,val body:String,val publicId:String,val contact:String,val source:FeedbackSource?=null,val attachments:List<String> = emptyList(),val contactPlatform:String="",val extraContacts:List<IssueContact> = emptyList()) {
    fun validationError():String? {
        if(title.isBlank() || title.length>120 || title.any { it == '\n' || it == '\r' }) return "请输入 1～120 字的问题标题"
        if(body.isBlank() || body.length>24000) return "请填写反馈；内容较长时可减少附带的日志段落"
        if(!PUBLIC_ID.matches(publicId)) return "ID 须为 1～40 位字母、数字或 _.-"
        for ((label,account) in listOf(IssueContact(contactPlatform,contact))+extraContacts) {
            validateContact(label,account)?.let { return it }
        }
        return null
    }
    private fun validateContact(contactPlatform:String,contact:String):String? {
        if(contactPlatform.length>40 || contactPlatform.any { it.isISOControl() }) return "联系方式平台须为单行且不超过 40 字"
        if(contactPlatform.isNotBlank() && contact.isBlank()) return "已填平台，请填写账号或清空平台"
        val name=java.text.Normalizer.normalize(contactPlatform,java.text.Normalizer.Form.NFKC).lowercase(java.util.Locale.ROOT)
        if(name in setOf("qq","qq号") && !Regex("[1-9][0-9]{4,11}").matches(contact)) return "请输入有效的 QQ 号"
        if(name in setOf("手机号","手机","电话","mobile","phone") &&
            !Regex("""(?:1[3-9][0-9]{9}|\+[1-9][0-9]{6,14})""").matches(contact.replace(Regex("[ -]"),"")))
            return "请输入有效的手机号（国际号码请带 + 区号）"
        if(name in setOf("邮箱","电子邮箱","email","e-mail") &&
            !Regex("""[^\s@<>]+@[A-Za-z0-9](?:[A-Za-z0-9.-]*[A-Za-z0-9])?\.[A-Za-z]{2,63}""").matches(contact))
            return "请输入有效的邮箱地址"
        if(contact.length>200 || contact.any { it == '\n' || it == '\r' }) return "联系方式须为单行且不超过 200 字"
        if(contact.isNotEmpty() && listOf(title,body,publicId).any { it.contains(contact,ignoreCase=true) })
            return "联系方式出现在公开内容中，请从公开内容移除"
        return null
    }

    fun publicPreview()="$title\n\n$body\n\n提交者 ID（用户自填，未验证）：$publicId\n反馈编号将在提交后生成"

    companion object {
        private val PUBLIC_ID=Regex("""[\p{L}\p{Nd}_.-]{1,40}""")
    }
}

internal object IssueFeedbackApi {
    sealed class Result {
        data class Success(val number:Int,val feedbackId:String):Result()
        data class Failure(val message:String,val stage:Stage=Stage.FINAL):Result()
        enum class Stage { ATTACHMENTS, BEFORE_FINAL, FINAL }
    }

    private data class Submission(val requestId:String,val title:String,val body:String,val publicId:String,val contact:String,val source:String?,val platform:String,val attachments:List<String>?,val contactPlatform:String?,val contacts:String?)
    private val gson=Gson()

    internal fun submissionJson(requestId:String,report:IssueReport):String =
        gson.toJson(Submission(requestId,report.title,report.body,report.publicId,report.contact,report.source?.wireValue,"android",report.attachments.takeIf { it.isNotEmpty() },report.contactPlatform.takeIf { it.isNotBlank() },report.extraContacts.takeIf { it.isNotEmpty() }?.let { gson.toJson(it.map { entry -> listOf(entry.platform,entry.account) }) }))

    private fun endpointUri(endpoint:String):URI? {
        val uri=runCatching { URI(endpoint) }.getOrNull() ?: return null
        return uri.takeIf { it.scheme=="https" && it.host!=null && it.userInfo==null &&
            it.path=="/v1/feedback" && it.query==null && it.fragment==null }
    }

    fun upload(endpoint:String,requestId:String,slot:Int,media:FeedbackMedia):String? {
        val origin=endpointUri(endpoint) ?: return null
        if(slot !in 0..3 || !Regex("[a-z0-9-]{36}").matches(requestId) ||
            media.file.length() !in 1L..FeedbackMedia.maxSize(media.mime).toLong())return null
        val target=URI(origin.scheme,null,origin.host,origin.port,"/v1/feedback/attachments/$requestId/$slot",null,null)
        val boundary="Jiaolian"+java.util.UUID.randomUUID().toString().replace("-","")
        val name=when(media.mime) {
            "image/jpeg" -> "attachment.jpg"
            "image/png" -> "attachment.png"
            "image/webp" -> "attachment.webp"
            "image/gif" -> "attachment.gif"
            else -> "attachment.mp4"
        }
        val head=("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"$name\"\r\n"+
            "Content-Type: ${media.mime}\r\n\r\n").toByteArray(Charsets.UTF_8)
        val tail="\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8)
        return try {
            val conn=target.toURL().openConnection() as HttpsURLConnection
            try {
                conn.instanceFollowRedirects=false
                conn.connectTimeout=8000
                conn.readTimeout=45000
                conn.requestMethod="POST"
                conn.doOutput=true
                conn.setRequestProperty("Content-Type","multipart/form-data; boundary=$boundary")
                conn.setRequestProperty("Accept","application/json")
                conn.setFixedLengthStreamingMode(head.size+media.file.length()+tail.size)
                conn.outputStream.use { out ->
                    out.write(head)
                    media.file.inputStream().use { it.copyTo(out) }
                    out.write(tail)
                }
                if(conn.responseCode !in 200..201)return null
                val buffer=CharArray(1025)
                val raw=conn.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                    var length=0
                    while(length<buffer.size) {
                        val n=reader.read(buffer,length,buffer.size-length)
                        if(n<0)break
                        length+=n
                    }
                    if(length==buffer.size)return null
                    String(buffer,0,length)
                }
                JsonParser.parseString(raw).asJsonObject.get("attachmentId")?.asString?.takeIf { Regex("[0-9a-f]{32}").matches(it) }
            } finally { conn.disconnect() }
        } catch (_:Exception) { null }
    }

    internal fun validateSuccessReceipt(requestId:String,raw:String):Result {
        return runCatching {
            val response=JsonParser.parseString(raw).asJsonObject
            val number=response.get("number")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
                ?.asString?.toIntOrNull() ?: 0
            val feedbackId=response.get("feedbackId")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                ?.asString
            if(number>0 && feedbackId==requestId) Result.Success(number,requestId)
            else Result.Failure("提交回执与本次反馈不匹配，请按原反馈编号核查。")
        }.getOrElse { Result.Failure("无法读取提交回执，请按原反馈编号核查。") }
    }

    internal data class StatusReceipt(val state:String,val number:Int?=null)

    internal fun validateStatusReceipt(requestId:String,raw:String):StatusReceipt? = runCatching {
        val response=JsonParser.parseString(raw).asJsonObject
        val feedbackId=response.get("feedbackId")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
        if(feedbackId!=requestId)return null
        when(val state=response.get("state")?.asString) {
            "pending","unknown","rejected" -> StatusReceipt(state)
            "created" -> (validateSuccessReceipt(requestId,raw) as? Result.Success)?.let { StatusReceipt(state,it.number) }
            else -> null
        }
    }.getOrNull()

    fun status(endpoint:String,requestId:String):StatusReceipt? {
        val origin=endpointUri(endpoint) ?: return null
        if(!Regex("[0-9a-f-]{36}").matches(requestId))return null
        val target=URI(origin.scheme,null,origin.host,origin.port,"/v1/feedback/status/$requestId",null,null)
        return try {
            val conn=target.toURL().openConnection() as HttpsURLConnection
            try {
                conn.instanceFollowRedirects=false
                conn.requestMethod="GET"
                conn.connectTimeout=8000
                conn.readTimeout=12000
                conn.setRequestProperty("Accept","application/json")
                if(conn.responseCode!=200)return null
                val raw=conn.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                    val buffer=CharArray(1025)
                    var length=0
                    while(length<buffer.size) {
                        val n=reader.read(buffer,length,buffer.size-length)
                        if(n<0)break
                        length+=n
                    }
                    if(length==buffer.size)return null
                    String(buffer,0,length)
                }
                validateStatusReceipt(requestId,raw)
            } finally { conn.disconnect() }
        } catch (_:Exception) { null }
    }

    fun preflight(endpoint:String,report:IssueReport):String? =
        report.validationError() ?: if(endpointUri(endpoint)==null) "反馈服务尚未配置，未发送任何内容。" else null

    fun submit(endpoint:String,requestId:String,report:IssueReport):Result {
        report.validationError()?.let { return Result.Failure(it) }
        val uri=endpointUri(endpoint) ?: return Result.Failure("反馈服务尚未配置，未发送任何内容。")
        return try {
            val conn=uri.toURL().openConnection() as HttpsURLConnection
            try {
                conn.instanceFollowRedirects=false
                conn.connectTimeout=8000
                conn.readTimeout=20000
                conn.requestMethod="POST"
                conn.doOutput=true
                conn.setRequestProperty("Content-Type","application/json; charset=utf-8")
                conn.setRequestProperty("Accept","application/json")
                conn.setRequestProperty("User-Agent","Jiaolian-Android-Feedback/1.0 (+https://cnb.cool/G-wLine/Jiaolian-Zhinan)")
                val bytes=submissionJson(requestId,report).toByteArray(Charsets.UTF_8)
                conn.setFixedLengthStreamingMode(bytes.size)
                conn.outputStream.use { it.write(bytes) }
                when(conn.responseCode) {
                    201,200 -> {
                        val raw=conn.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                            val buffer=CharArray(1025)
                            var length=0
                            while(length<buffer.size) {
                                val n=reader.read(buffer,length,buffer.size-length)
                                if(n<0) break
                                length+=n
                            }
                            if(length==buffer.size) error("Oversized response")
                            String(buffer,0,length)
                        }
                        validateSuccessReceipt(requestId,raw)
                    }
                    400,413,422 -> Result.Failure("服务未接受这份反馈，请检查字段或减少附带的日志。")
                    409 -> Result.Failure("提交状态待核实，请勿修改后重新提交。反馈编号：$requestId")
                    429 -> Result.Failure("提交过于频繁，请稍后再试。")
                    else -> Result.Failure("服务没有确认结果。请保留草稿，稍后用原内容重试。")
                }
            } finally { conn.disconnect() }
        } catch (_:Exception) {
            Result.Failure("无法确认提交结果。请检查网络，稍后用原内容重试。")
        }
    }
}
