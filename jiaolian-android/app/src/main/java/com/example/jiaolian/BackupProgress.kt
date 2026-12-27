package com.example.jiaolian

import android.app.Activity
import android.app.AlertDialog
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal typealias BackupStatus=(String,Long,Long?)->Unit

internal object BackupProgress {
    fun filename(label:String):String {
        val safe=label.map { if(it.isISOControl() || it in "\\/:*?\"<>|") '_' else it }.joinToString("")
            .trim().trim('.').take(80).ifBlank { "单卡" }
        return "${safe}_${SimpleDateFormat("yyyyMMdd-HHmmss",Locale.ROOT).format(Date())}.sqlite"
    }

    fun <T> run(activity:Activity,title:String,initial:String,work:(BackupStatus)->T,
                finish:(Result<T>)->Unit) {
        val density=activity.resources.displayMetrics.density
        fun dp(n:Int)=(n*density).toInt()
        val label=TextView(activity).apply { text=initial }
        val progress=ProgressBar(activity,null,android.R.attr.progressBarStyleHorizontal).apply {
            max=100
            isIndeterminate=true
        }
        val view=LinearLayout(activity).apply {
            orientation=LinearLayout.VERTICAL
            setPadding(dp(24),dp(12),dp(24),dp(16))
            addView(label)
            addView(progress,LinearLayout.LayoutParams(-1,dp(20)))
        }
        val alert=AlertDialog.Builder(activity).setTitle(title).setView(view).setCancelable(false).create()
        alert.show()
        Thread {
            var previousStage=""
            var previousPercent=-2
            val result=runCatching {
                work { stage,amount,total ->
                    val pct=if(total!=null && total>0) ((amount.toDouble()/total)*100).toInt().coerceIn(0,100) else -1
                    if(stage!=previousStage || pct!=previousPercent) {
                        previousStage=stage
                        previousPercent=pct
                        activity.runOnUiThread {
                            if(alert.isShowing && !activity.isDestroyed) {
                                progress.isIndeterminate=pct<0
                                if(pct>=0)progress.progress=pct
                                label.text=if(pct<0)stage else "$stage $pct%"
                            }
                        }
                    }
                }
            }
            activity.runOnUiThread {
                if(alert.isShowing)alert.dismiss()
                finish(result)
            }
        }.start()
    }

    fun copy(input:InputStream,output:OutputStream,limit:Long,total:Long?,phase:String,status:BackupStatus) {
        val buffer=ByteArray(128*1024)
        var count=0L
        status(phase,count,total)
        while(true) {
            val length=input.read(buffer)
            if(length<0)break
            count+=length
            require(count<=limit)
            output.write(buffer,0,length)
            status(phase,count,total)
        }
    }

    fun isSqlite(file:File):Boolean=file.inputStream().use { input ->
        val magic="SQLite format 3\u0000".toByteArray()
        magic.all { input.read()==it.toInt() }
    }
}
