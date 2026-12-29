package com.example.jiaolian

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.view.View
import android.widget.*

/** Shared controls for secondary screens. Dimensions follow the homepage at 750 rpx. */
internal object InnerUi {
    private fun row(top: Int = 0) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.rpx(top) }

    fun action(ctx: Context, primary: Boolean = false, danger: Boolean = false) = Button(ctx).apply {
        isAllCaps = false
        textSize = 15f
        setTextColor(when { danger -> Ui.RED; primary -> Ui.WHITE; else -> Ui.BLUE })
        val fill = when { danger -> 0xFFFFF2F1.toInt(); primary -> Ui.BLUE; else -> Ui.LIGHTBLUE }
        backgroundTintList = null
        stateListAnimator = null
        background = RippleDrawable(ColorStateList.valueOf(0x20000000), Ui.rounded(fill, 12f), null)
        minimumHeight = Ui.dp(44f)
        setPadding(Ui.rpx(20), Ui.rpx(14), Ui.rpx(20), Ui.rpx(14))
        layoutParams = row(16)
    }

    fun fieldBackground() = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), Ui.rounded(Ui.WHITE,12f,3,Ui.BLUE))
        addState(intArrayOf(), Ui.rounded(Ui.WHITE,12f,2,Ui.BORDER))
    }

    fun field(input: EditText) = with(input) {
        backgroundTintList = null
        background = fieldBackground()
        setTextColor(Ui.TEXT)
        setHintTextColor(0xFF656F7C.toInt())
        textSize = 15f
        minHeight = Ui.dp(46f)
        setPadding(Ui.dp(12f),Ui.dp(10f),Ui.dp(12f),Ui.dp(10f))
        layoutParams = row(12)
    }

    fun section(ctx: Context, title: String, description: String = "") = Ui.linear(ctx).apply {
        background = Ui.rounded(Ui.WHITE, 20f)
        setPadding(Ui.rpx(26),Ui.rpx(24),Ui.rpx(26),Ui.rpx(26))
        layoutParams = row(20)
        addView(Ui.text(ctx,title,30f,Ui.TEXT,true))
        if (description.isNotEmpty()) addView(note(ctx,description))
    }

    fun note(ctx: Context, content: String) = Ui.text(ctx,content,25f,Ui.TEXT2).apply {
        setLineSpacing(Ui.dp(3f).toFloat(),1f)
        layoutParams = row(10)
    }

    fun body(ctx: Context) = Ui.linear(ctx).apply {
        setBackgroundColor(Ui.BG)
        setPadding(Ui.rpx(20),0,Ui.rpx(20),Ui.rpx(22))
    }

    fun scroll(ctx: Context, content: View) = ScrollView(ctx).apply {
        isFillViewport = true
        isVerticalScrollBarEnabled = false
        addView(content, FrameLayout.LayoutParams(-1,-2))
    }

    fun errorPage(ctx: Context, message: String): View {
        Ui.init(ctx)
        return scroll(ctx, body(ctx).apply {
            setPadding(Ui.dp(16f),Ui.dp(36f),Ui.dp(16f),Ui.dp(24f))
            addView(section(ctx,"应用运行异常").apply {
                addView(note(ctx,message).apply { setTextColor(Ui.RED); setTextIsSelectable(true) })
            })
        })
    }
}
