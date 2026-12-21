package com.example.jiaolian

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.util.TypedValue
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsIntent
import java.net.URI

/** The browser handles CNB authentication and download; the app never reads its cookies. */
internal object UpdatePrompt {
    fun create(
        activity: Activity,
        offer: AppUpdate.Offer,
        currentVersion: String,
        isTest: Boolean,
        onDownload: () -> Unit,
        onDismiss: (AlertDialog) -> Unit
    ): AlertDialog {
        fun dp(value: Int): Int = (value * activity.resources.displayMetrics.density + 0.5f).toInt()
        fun text(value: String, sp: Float, bold: Boolean = false) = TextView(activity).apply {
            text = value
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(12))
        }
        fun add(view: TextView, top: Int = 0) {
            body.addView(view, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(top) })
        }
        val track = if (isTest) "测试版" else "正式版"
        add(text("$track · ${offer.versionName}", 21f, bold = true))
        add(text("当前版本：$currentVersion", 14f), 4)
        add(text("更新内容", 15f, bold = true), 16)
        offer.changes.forEach { change ->
            if (offer.changes.size > 1) {
                add(text("${change.versionName}（${change.versionCode}）", 14f, bold = true), 12)
            }
            add(text(change.notes, 15f).apply {
                setTextIsSelectable(true)
                setLineSpacing(dp(3).toFloat(), 1f)
            }, 6)
        }
        if (isTest) add(text(
            if (offer.nativeDownload != null) "首次下载需要 CNB 只读令牌。保存授权后可直接在 App 内下载。"
            else "测试包仅限获授权的 CNB 账号下载。", 13f
        ), 12)

        // The whole content area can scroll on short screens or with large system text.
        // Android keeps the dialog buttons outside it so they remain available.
        val contents = ScrollView(activity).apply {
            clipToPadding = false
            addView(body, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        return AlertDialog.Builder(activity)
            .setTitle("发现新版本")
            .setView(contents)
            .setNegativeButton("稍后", null)
            .setPositiveButton(if (isTest && offer.nativeDownload == null) "前往授权下载" else "下载更新") { _, _ -> onDownload() }
            .create().also { dialog -> dialog.setOnDismissListener { onDismiss(dialog) } }
    }

    fun openDownload(activity: Activity, download: URI): Boolean {
        val safe = AppUpdate.https(download.toASCIIString()) ?: return false
        val uri = Uri.parse(safe.toASCIIString())
        return try {
            val colors = CustomTabColorSchemeParams.Builder()
                .setToolbarColor(0xff1a73e8.toInt())
                .build()
            CustomTabsIntent.Builder()
                .setDefaultColorSchemeParams(colors)
                .setShowTitle(true)
                .build()
                .launchUrl(activity, uri)
            true
        } catch (_: ActivityNotFoundException) {
            runCatching {
                activity.startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
            }.isSuccess
        } catch (_: SecurityException) {
            false
        }
    }
}
