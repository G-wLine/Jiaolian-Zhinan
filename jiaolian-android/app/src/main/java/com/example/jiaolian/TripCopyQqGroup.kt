package com.example.jiaolian

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast

internal object TripCopyQqGroup {
    const val GROUP="943124017"
    // No invitation parameters, account identifiers, private text or send actions.
    fun openAfterCopy(ctx:Context) {
        val intent=Intent(Intent.ACTION_VIEW,Uri.parse("mqqwpa://im/chat?chat_type=group&uin=$GROUP&version=1"))
            .setPackage("com.tencent.mobileqq").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val opened=runCatching { ctx.startActivity(intent) }.isSuccess
        Toast.makeText(ctx,if(opened)"已复制，请核对QQ群$GROUP" else "已复制，请手动进入QQ群$GROUP",Toast.LENGTH_LONG).show()
    }
}
