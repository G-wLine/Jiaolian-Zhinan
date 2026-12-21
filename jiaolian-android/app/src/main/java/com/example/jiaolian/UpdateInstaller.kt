package com.example.jiaolian

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import java.io.File

internal class UpdateInstaller(private val activity: AppCompatActivity) {
    private var awaitingPermission: File? = null
    private val permissionScreen = activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val waiting = awaitingPermission ?: return@registerForActivityResult
        awaitingPermission = null
        if (canInstall()) review(waiting)
        else waiting.parentFile?.deleteRecursively()
    }

    private fun canInstall(): Boolean = Build.VERSION.SDK_INT < 26 || activity.packageManager.canRequestPackageInstalls()

    fun review(file: File) {
        AlertDialog.Builder(activity)
            .setTitle("安装包验证通过")
            .setMessage(if (canInstall()) "由系统确认是否覆盖安装。" else "需要先允许此测试 App 安装应用，再由系统确认是否覆盖安装。")
            .setNegativeButton("取消") { _, _ -> file.parentFile?.deleteRecursively() }
            .setPositiveButton(if (canInstall()) "继续安装" else "去授权") { _, _ ->
                if (!canInstall()) {
                    awaitingPermission?.parentFile?.deleteRecursively()
                    awaitingPermission = file
                    try {
                        permissionScreen.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:${activity.packageName}")))
                    } catch (_: Exception) {
                        awaitingPermission = null
                        installUnavailable(file)
                    }
                } else {
                    try {
                        val content = FileProvider.getUriForFile(activity, "${activity.packageName}.updates", file)
                        activity.startActivity(Intent(Intent.ACTION_VIEW)
                            .setDataAndType(content, "application/vnd.android.package-archive")
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                    } catch (_: Exception) {
                        installUnavailable(file)
                    }
                }
            }
            .setOnCancelListener { file.parentFile?.deleteRecursively() }
            .show()
    }

    private fun installUnavailable(file: File) {
        file.parentFile?.deleteRecursively()
        Toast.makeText(activity, "无法打开系统安装器，请改用 CNB 网页下载", Toast.LENGTH_LONG).show()
    }
}
