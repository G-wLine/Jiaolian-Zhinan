package com.example.jiaolian

import android.app.Activity
import android.os.Bundle

/** 崩溃错误页：显示异常类型+堆栈，便于截图定位 */
class CrashActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val msg = intent.getStringExtra("msg") ?: "未知错误"
        setContentView(InnerUi.errorPage(this,msg))
    }
}
