package com.example.jiaolian

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import kotlin.math.ceil
import kotlin.math.sqrt

class TripScreenshotProvider : FileProvider()

internal object TripScreenshot {
    data class Row(val view:View,val description:String,val date:String,val stamp:String)

    private fun toast(ctx:Context,text:String)=Toast.makeText(ctx,text,Toast.LENGTH_SHORT).show()
    fun show(ctx:Context,title:String,width:Int,rows:List<Row>) {
        if(width<=0 || rows.isEmpty()) { toast(ctx,"没有可截图的记录");return }
        val bitmap=runCatching { draw(title,width,rows) }.getOrElse {
            toast(ctx,"无法生成长图，请减少截图条数");return
        }
        val main=Handler(Looper.getMainLooper())
        Thread {
            val file=runCatching { cache(ctx,bitmap) }.getOrNull()
            main.post {
                if(ctx is Activity && (ctx.isFinishing || ctx.isDestroyed))return@post
                if(file==null)toast(ctx,"长图生成失败")
                else preview(ctx,bitmap,file)
            }
        }.start()
    }

    private fun draw(title:String,width:Int,rows:List<Row>):Bitmap {
        val density=rows.first().view.resources.displayMetrics.density
        val sides=(12*density).toInt().coerceAtLeast(1)
        val headingSize=17*density
        val top=(56*density).toInt()
        val gap=(12*density).toInt()
        val dateHeight=(26*density).toInt()
        val widthSpec=View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY)
        val unbounded=View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED)
        val prepared=rows.map { row->
            row.view.measure(widthSpec,unbounded)
            row to row.view.measuredHeight.coerceAtLeast(1)
        }
        var last=""
        fun newDate(row:Row):Boolean=(last!=row.date && row.date.isNotBlank()).also { last=row.date }
        val logicalWidth=width+2*sides
        val logicalHeight=top+gap+prepared.sumOf { (row,h)->h+gap+if(newDate(row))dateHeight else 0 }
        val scale=minOf(1.0,1440.0/logicalWidth,8192.0/logicalHeight,sqrt(10_000_000.0/(logicalWidth.toDouble()*logicalHeight))).toFloat()
        val image=Bitmap.createBitmap(ceil(logicalWidth*scale).toInt(),ceil(logicalHeight*scale).toInt(),Bitmap.Config.ARGB_8888)
        val canvas=Canvas(image)
        canvas.drawColor(Color.parseColor("#F2F6FC"))
        canvas.scale(scale,scale)
        val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color=Color.parseColor("#142C47")
            typeface=Typeface.DEFAULT_BOLD
            textSize=headingSize
        }
        val heading=android.text.TextUtils.ellipsize(title+" · 卡内记录",android.text.TextPaint(paint),
            (logicalWidth-2*sides).toFloat(),android.text.TextUtils.TruncateAt.END).toString()
        canvas.drawText(heading,sides.toFloat(),top*0.64f,paint)
        paint.textSize=13*density
        paint.color=Color.parseColor("#53677D")
        last=""
        var y=top
        for((row,h) in prepared) {
            if(newDate(row)) {
                canvas.drawText(row.date,sides.toFloat(),y+dateHeight*0.70f,paint)
                y+=dateHeight
            }
            val view=row.view
            val old=android.graphics.Rect(view.left,view.top,view.right,view.bottom)
            val manualLayout=view.width!=width || view.height!=h
            if(manualLayout) view.layout(old.left,old.top,old.left+width,old.top+h)
            canvas.save()
            try {
                canvas.translate(sides.toFloat(),y.toFloat())
                canvas.clipRect(0f,0f,width.toFloat(),h.toFloat())
                view.draw(canvas)
            } finally {
                canvas.restore()
                if(manualLayout) { view.layout(old.left,old.top,old.right,old.bottom);view.requestLayout() }
            }
            y+=h+gap
        }
        return image
    }

    private fun cache(ctx:Context,bitmap:Bitmap):File {
        val dir=File(ctx.cacheDir,"trip-screenshots").apply { mkdirs() }
        dir.listFiles()?.filter { it.isFile && System.currentTimeMillis()-it.lastModified()>24*60*60*1000L }?.forEach { it.delete() }
        val file=File.createTempFile("交联指南-卡内记录-",".png",dir)
        try {
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG,100,it)) }
            return file
        } catch(e:Exception) { file.delete();throw e }
    }

    private fun preview(ctx:Context,bitmap:Bitmap,file:File) {
        val image=ImageView(ctx).apply {
            setImageBitmap(bitmap);adjustViewBounds=true
            contentDescription="卡内记录长图预览"
        }
        val scroll=ScrollView(ctx).apply {
            addView(image,ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val dialog=AlertDialog.Builder(ctx).setTitle("卡内记录长图").setView(scroll)
            .setNeutralButton("关闭",null)
            .setPositiveButton("保存",null)
            .setNegativeButton("分享",null)
            .show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { save(ctx,file) }
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener { share(ctx,file) }
    }

    private fun share(ctx:Context,file:File) {
        runCatching {
            val uri=FileProvider.getUriForFile(ctx,"${ctx.packageName}.tripshots",file)
            val send=Intent(Intent.ACTION_SEND).apply {
                type="image/png"
                putExtra(Intent.EXTRA_STREAM,uri)
                clipData=ClipData.newRawUri("卡内记录",uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ctx.startActivity(Intent.createChooser(send,"分享卡内记录长图"))
        }.onFailure { toast(ctx,"无法打开分享面板") }
    }

    private fun save(ctx:Context,file:File) {
        if(Build.VERSION.SDK_INT<29) {
            if(ctx is MainActivity)ctx.saveTripScreenshotDocument(file) else toast(ctx,"此设备无法直接保存，请使用分享")
            return
        }
        val resolver=ctx.contentResolver
        val main=Handler(Looper.getMainLooper())
        Thread {
            var uri:android.net.Uri?=null
            val ok=runCatching {
                val values=ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME,file.name)
                    put(MediaStore.Images.Media.MIME_TYPE,"image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH,Environment.DIRECTORY_PICTURES+"/交联指南")
                    put(MediaStore.Images.Media.IS_PENDING,1)
                }
                val target=resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values) ?: error("missing slot")
                uri=target
                checkNotNull(resolver.openOutputStream(target)).use { out->file.inputStream().use { it.copyTo(out) } }
                resolver.update(target,ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING,0) },null,null)
            }.isSuccess
            if(!ok)uri?.let { runCatching { resolver.delete(it,null,null) } }
            main.post { toast(ctx,if(ok)"长图已保存到相册" else "保存长图失败") }
        }.start()
    }
}
