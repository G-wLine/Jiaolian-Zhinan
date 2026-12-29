package com.example.jiaolian

import android.app.AlertDialog
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.ImageView
import android.widget.MediaController
import android.widget.VideoView
import java.io.File

internal data class FeedbackMedia(val file:File,val mime:String,val name:String) {
    val video get()=mime=="video/mp4"
    val displayName get()=name.take(100)
    val sizeLabel get()="${(file.length()+1023)/1024} KiB"
    fun preview(ctx:Context) {
        if(video) {
            val view=VideoView(ctx)
            val controller=MediaController(ctx).apply { setAnchorView(view) }
            view.setMediaController(controller)
            view.setVideoURI(Uri.fromFile(file))
            AlertDialog.Builder(ctx).setTitle(displayName).setView(view)
                .setPositiveButton("返回",null).show().setOnDismissListener { view.stopPlayback() }
            view.setOnPreparedListener { view.start() }
        } else {
            val bounds=BitmapFactory.Options().apply { inJustDecodeBounds=true }
            BitmapFactory.decodeFile(file.path,bounds)
            var sample=1
            while(maxOf(bounds.outWidth,bounds.outHeight)/sample>1600) sample*=2
            val bitmap=BitmapFactory.decodeFile(file.path,BitmapFactory.Options().apply { inSampleSize=sample })
            val dialog=AlertDialog.Builder(ctx).setTitle(displayName).setPositiveButton("返回",null)
            if(bitmap==null) dialog.setMessage("无法在本机预览此图片。")
            else dialog.setView(ImageView(ctx).apply {
                adjustViewBounds=true
                maxHeight=Ui.dp(420f)
                setImageBitmap(bitmap)
            })
            dialog.show()
        }
    }

    companion object {
        const val MAX_COUNT=4
        val mimeTypes=arrayOf("image/jpeg","image/png","image/webp","image/gif","video/mp4")
        fun maxSize(mime:String)=when(mime) {
            "video/mp4" -> 20*1024*1024
            "image/jpeg","image/png","image/webp","image/gif" -> 8*1024*1024
            else -> 0
        }
        fun read(ctx:Context,uri:Uri):FeedbackMedia? {
            val resolver=ctx.contentResolver
            val mime=runCatching { resolver.getType(uri) }.getOrNull() ?: return null
            val limit=maxSize(mime)
            if(limit==0)return null
            val name=runCatching {
                resolver.query(uri,arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),null,null,null)
                    ?.use { if(it.moveToFirst()) it.getString(0) else null }
            }.getOrNull().orEmpty().replace(Regex("[\\r\\n]")," ").ifBlank { if(mime=="video/mp4") "录屏" else "图片" }
            val file=runCatching { File.createTempFile("feedback-",if(mime=="video/mp4") ".mp4" else ".img",ctx.cacheDir) }.getOrNull() ?: return null
            return try {
                checkNotNull(resolver.openInputStream(uri)).use { input ->
                    file.outputStream().use { output ->
                        val bytes=ByteArray(16384)
                        var total=0
                        while(true) {
                            val count=input.read(bytes)
                            if(count<0)break
                            total+=count
                            require(total<=limit)
                            output.write(bytes,0,count)
                        }
                        require(total>0)
                    }
                }
                FeedbackMedia(file,mime,name)
            } catch (_:Exception) {
                file.delete()
                null
            }
        }
    }
}

internal class FeedbackAttempt(val requestId:String,val report:IssueReport,val media:List<FeedbackMedia>) {
    private val ids=mutableListOf<String>()
    private var submittedReport:IssueReport?=null
    fun send(endpoint:String,
             upload:(String,String,Int,FeedbackMedia)->String?=IssueFeedbackApi::upload,
             submit:(String,String,IssueReport)->IssueFeedbackApi.Result=IssueFeedbackApi::submit):IssueFeedbackApi.Result {
        while(ids.size<media.size) {
            val slot=ids.size
            val id=upload(endpoint,requestId,slot,media[slot])
                ?: return IssueFeedbackApi.Result.Failure("附件 ${slot+1} 未获上传确认；尚未提交 Issue，可重试附件或返回修改。", IssueFeedbackApi.Result.Stage.ATTACHMENTS)
            ids.add(id)
        }
        val withAttachments=submittedReport ?: report.copy(attachments=ids.toList()).also { submittedReport=it }
        return submit(endpoint,requestId,withAttachments)
    }
}
