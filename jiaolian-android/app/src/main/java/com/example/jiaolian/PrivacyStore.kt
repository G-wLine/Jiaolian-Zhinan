package com.example.jiaolian

import android.content.Context

/** 隐私政策同意状态（同小程序 utils/privacy.js）：按内容版本绑定，版本不变不重复弹 */
object PrivacyStore {
    private const val KEY = "privacyAgreedVersion"
    private const val CONTENT_VERSION = "20261214-1"

    fun isAgreed(ctx: Context): Boolean = try {
        ctx.getSharedPreferences("jiaolian", Context.MODE_PRIVATE)
            .getString(KEY, "") == CONTENT_VERSION
    } catch (e: Exception) { false }

    fun agree(ctx: Context) {
        ctx.getSharedPreferences("jiaolian", Context.MODE_PRIVATE)
            .edit().putString(KEY, CONTENT_VERSION).apply()
    }

    fun revoke(ctx: Context) {
        ctx.getSharedPreferences("jiaolian", Context.MODE_PRIVATE)
            .edit().remove(KEY).apply()
    }
}
