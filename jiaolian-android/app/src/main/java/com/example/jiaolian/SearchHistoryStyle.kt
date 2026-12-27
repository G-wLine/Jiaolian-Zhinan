package com.example.jiaolian

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView

/** Shared chip and popup appearance for home search history and editable option fields. */
internal object SearchHistoryStyle {
    val hintColor = Color.parseColor("#9aa0a6")

    fun panel(ctx:Context)=Ui.linear(ctx,true).apply {
        background=Ui.rounded(Ui.WHITE,16f)
        elevation=10f
        setPadding(Ui.rpx(24),Ui.rpx(20),Ui.rpx(24),Ui.rpx(12))
    }

    fun popup(panel:View,focusable:Boolean)=PopupWindow(panel,-2,-2,focusable).apply {
        isOutsideTouchable=true
        inputMethodMode=PopupWindow.INPUT_METHOD_NEEDED
        if(focusable)softInputMode=WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
            WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        elevation=Ui.dp(6f).toFloat()
    }

    fun header(ctx:Context,title:String,actionText:String?=null,action:(()->Unit)?=null)=Ui.linear(ctx,false).apply {
        gravity=Gravity.CENTER_VERTICAL
        addView(Ui.text(ctx,title,22f,hintColor))
        if(actionText!=null && action!=null)addView(Ui.text(ctx,actionText,22f,Ui.BLUE).apply {
            layoutParams=LinearLayout.LayoutParams(0,-2,1f)
            gravity=Gravity.END
            setOnClickListener { action() }
        })
    }

    fun chip(ctx:Context,text:String,select:()->Unit,remove:(()->Unit)?=null)=Ui.linear(ctx,false).apply {
        background=Ui.rounded(Color.parseColor("#f1f3f5"),100f)
        setPadding(Ui.rpx(20),Ui.rpx(8),Ui.rpx(if(remove==null)20 else 12),Ui.rpx(8))
        layoutParams=ViewGroup.MarginLayoutParams(-2,-2).apply { setMargins(0,0,Ui.rpx(12),Ui.rpx(12)) }
        gravity=Gravity.CENTER_VERTICAL
        addView(Ui.text(ctx,text,23f,Color.parseColor("#5f6368")).apply {
            maxWidth=Ui.rpx(520)
            maxLines=2
            ellipsize=TextUtils.TruncateAt.END
            if(remove!=null)setOnClickListener { select() }
        })
        if(remove==null)setOnClickListener { select() }
        else addView(Ui.text(ctx," ×",23f,hintColor).apply {
            Ui.margins(this,Ui.rpx(6),0,0,0)
            contentDescription="删除"+text
            setOnClickListener { remove() }
        })
    }

    fun scroller(ctx:Context,content:View)=object:ScrollView(ctx) {
        override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int) {
            val cap=Ui.rpx(300)
            val height=if(View.MeasureSpec.getMode(heightMeasureSpec)==View.MeasureSpec.UNSPECIFIED)cap
                else minOf(cap,View.MeasureSpec.getSize(heightMeasureSpec))
            super.onMeasure(widthMeasureSpec,View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.AT_MOST))
        }
    }.apply {
        addView(content,ViewGroup.LayoutParams(-1,-2))
        setOnTouchListener { v,_->v.parent.requestDisallowInterceptTouchEvent(true);false }
    }
}
