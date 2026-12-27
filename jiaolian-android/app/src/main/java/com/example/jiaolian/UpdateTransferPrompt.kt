package com.example.jiaolian

import android.app.Activity
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.os.Build
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.pm.PackageInfoCompat
import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/** The auth adapter supplies an independently authorized source; no browser session is read. */
internal object UpdateTransferPrompt {
    fun show(
        activity: Activity,
        installed: AppUpdate.Installed,
        targetVersion: Long,
        source: URI,
        allowRedirectHost: (String) -> Boolean,
        authorization: String?,
        expectedSha256: String,
        onAuthRejected: () -> Unit,
        onRetryAuth: () -> Unit,
        onVerified: (File) -> Unit
    ) {
        val stopped = AtomicBoolean(false)
        val dp = activity.resources.displayMetrics.density
        val label = TextView(activity).apply { text = "正在连接下载服务器…" }
        val bar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            isIndeterminate = true
        }
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val inset = (24 * dp).toInt()
            setPadding(inset, (8 * dp).toInt(), inset, (12 * dp).toInt())
            addView(label)
            addView(bar, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle("下载更新")
            .setView(content)
            .setNegativeButton("取消") { _, _ -> stopped.set(true) }
            .create()
        dialog.setOnDismissListener { stopped.set(true) }
        dialog.show()

        Thread({
            val result = runCatching {
                VerifiedUpdateTransfer.download(
                    source, allowRedirectHost, authorization, expectedSha256,
                    File(activity.cacheDir, "update-staging"), stopped::get,
                    progress = { received, total ->
                        activity.runOnUiThread {
                            if (!stopped.get() && dialog.isShowing) {
                                bar.isIndeterminate = total == null
                                if (total != null) {
                                    val percent = (100 * received / total).toInt().coerceIn(0, 100)
                                    bar.progress = percent
                                    label.text = if (percent < 100) "已下载 ${percent}%" else "正在校验安装包…"
                                } else {
                                    label.text = "已下载 ${received / 1024} KB"
                                }
                            }
                        }
                    },
                    accept = { matchesApk(activity.packageManager, it, installed, targetVersion) }
                )
            }
            activity.runOnUiThread {
                val file = result.getOrNull()
                if (stopped.get() || activity.isFinishing || activity.isDestroyed) {
                    file?.parentFile?.deleteRecursively()
                    return@runOnUiThread
                }
                dialog.dismiss()
                if (file != null) {
                    onVerified(file)
                } else {
                    val reason = (result.exceptionOrNull() as? VerifiedUpdateTransfer.Failure)?.reason
                    if (authorization != null && reason == VerifiedUpdateTransfer.Reason.AUTH) onAuthRejected()
                    val detail = when (reason) {
                        VerifiedUpdateTransfer.Reason.AUTH -> if (authorization == null) "正式版安装包暂不可访问，请稍后重试。" else "下载授权已失效，或此账号没有测试包下载权限。"
                        VerifiedUpdateTransfer.Reason.CHECKSUM -> "安装包校验未通过，没有打开安装器。"
                        VerifiedUpdateTransfer.Reason.PACKAGE -> "安装包的包名、版本或签名不符。"
                        VerifiedUpdateTransfer.Reason.INVALID_SOURCE -> "下载地址未通过检查。"
                        VerifiedUpdateTransfer.Reason.SIZE -> "安装包大小不符，下载已停止。"
                        VerifiedUpdateTransfer.Reason.CANCELLED -> return@runOnUiThread
                        else -> "无法下载更新，请检查网络后重试。"
                    }
                    val error = AlertDialog.Builder(activity).setTitle("未能下载更新").setMessage(detail)
                    if (authorization != null && reason == VerifiedUpdateTransfer.Reason.AUTH) {
                        error.setNegativeButton("取消", null)
                            .setPositiveButton("重新输入") { _, _ -> onRetryAuth() }
                    } else error.setPositiveButton("知道了", null)
                    error.show()
                }
            }
        }, "JiaolianUpdateDownload").start()
    }

    @Suppress("DEPRECATION")
    private fun matchesApk(
        manager: PackageManager, file: File, installed: AppUpdate.Installed, targetVersion: Long
    ): Boolean {
        val modern = Build.VERSION.SDK_INT >= 28
        val flags = if (modern) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val info = manager.getPackageArchiveInfo(file.absolutePath, flags) ?: return false
        if (info.packageName != installed.packageName ||
            targetVersion <= installed.versionCode ||
            PackageInfoCompat.getLongVersionCode(info) != targetVersion) return false
        val signers = if (modern) info.signingInfo?.apkContentsSigners else info.signatures
        val signer = signers?.singleOrNull() ?: return false
        val digest = MessageDigest.getInstance("SHA-256").digest(signer.toByteArray())
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return digest.equals(installed.signer, ignoreCase = true)
    }
}
