package com.example.jiaolian

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.util.TypedValue
import android.widget.TextView

/** 崩溃错误页：显示异常类型+堆栈，便于截图定位 */
class CrashActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val msg = intent.getStringExtra("msg") ?: "未知错误"
        val tv = TextView(this).apply {
            text = "崩溃：\n$msg"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(Color.RED)
            setPadding(30, 60, 30, 30)
        }
        setContentView(tv)
    }
}
