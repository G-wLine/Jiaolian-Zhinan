package com.example.jiaolian

import android.app.Activity
import android.app.AlertDialog
import android.os.Build
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import java.net.URI

internal object CnbTestUpdate {
    private const val REPO = "/G-wLine/Jiaolian-Test-Downloads"
    private val versionPattern = Regex("[0-9]+\\.[0-9]+\\.[0-9]+-beta\\.[0-9]+")
    private val sha256 = Regex("[a-fA-F0-9]{64}")
    fun canRedirectTo(host: String): Boolean =
        host in setOf("api.cnb.cool", "cnb.cool") ||
            host.endsWith(".cnb.cool") ||
            Regex("[a-z0-9-]+\\.cos\\.[a-z0-9-]+\\.myqcloud\\.com").matches(host)

    data class Download(val url: URI, val versionCode: Long, val sha256: String)

    /** The feed cannot direct the credential anywhere outside this fixed private CNB repository. */
    fun prepare(page: URI, version: String, code: Long, name: String?, digest: String?): Download? {
        if (!versionPattern.matches(version) || code !in 1..Int.MAX_VALUE.toLong() ||
            digest == null || !sha256.matches(digest)) return null
        val tagPrefix = "v$version-$code"
        val tag = page.rawPath?.substringAfterLast('/') ?: return null
        if (tag != tagPrefix && !Regex(Regex.escape(tagPrefix) + "-r[2-9][0-9]*").matches(tag)) return null
        if (page.host != "cnb.cool" || page.rawQuery != null ||
            page.rawPath != "$REPO/-/releases/tag/$tag" || AppUpdate.https(page.toString()) == null) return null
        val file = name ?: return null
        val expected = "Jiaolian-$version-$code"
        if (!Regex(Regex.escape(expected) + "(?:-(?:r[2-9][0-9]*|arm64-v8a|armeabi-v7a|x86_64|x86)){0,2}\\.apk").matches(file)) {
            return null
        }
        val url = URI("https://api.cnb.cool$REPO/-/releases/download/$tag/$file")
        return Download(url, code, digest)
    }

    fun askForToken(activity: Activity, onWeb: () -> Unit, download: (String, Boolean) -> Unit) {
        val token = EditText(activity).apply {
            InnerUi.field(this)
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            if (Build.VERSION.SDK_INT >= 26) {
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
                imeOptions = imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            }
            isSaveEnabled = false
            hint = "CNB 只读访问令牌"
        }
        val inset = (24 * activity.resources.displayMetrics.density).toInt()
        val remember = CheckBox(activity).apply {
            text = "加密保存到本机，下次直接下载"
            isChecked = CnbUpdateTokenStore.supported()
            visibility = if (CnbUpdateTokenStore.supported()) View.VISIBLE else View.GONE
        }
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(inset, 0, inset, 0)
            addView(token, LinearLayout.LayoutParams(-1, -2))
            addView(remember)
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle("授权下载测试包")
            .setMessage("请输入仅有测试仓库 Release 读取权限的令牌。校验成功后才会保存授权，可随时在「关于」中清除。")
            .setView(content)
            .setNegativeButton("取消", null)
            .setNeutralButton("网页下载") { _, _ -> onWeb() }
            .setPositiveButton("在 App 内下载", null)
            .create()
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.setOnDismissListener { token.text?.clear() }
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val value = token.text?.toString()?.trim().orEmpty()
            if (!CnbUpdateTokenStore.valid(value)) {
                token.error = "请输入有效的只读访问令牌"
                return@setOnClickListener
            }
            token.text?.clear()
            dialog.dismiss()
            download(value, remember.isChecked)
        }
    }
}
