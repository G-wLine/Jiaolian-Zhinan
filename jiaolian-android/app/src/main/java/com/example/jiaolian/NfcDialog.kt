package com.example.jiaolian

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.*
import android.widget.*
import androidx.appcompat.app.AlertDialog

data class CardPage(val id:String,val label:String) {
    companion object {
        val TRANSIT=CardPage("transit","交通部")
        val CITY_UNION=CardPage("cityUnion","住建部")
        val LINGNAN=CardPage("lingnan","岭南通")
        val OCTOPUS=CardPage("octopus","八达通")
    }
}

/**
 * NFC 读卡弹层 —— 三态视图在 init 时全部构建好，切换只改 visibility + 文字。
 * 绝不 removeAllViews 重建，从根上避免动态 addView 首帧空白问题。
 */
class NfcDialog(
    private val ctx: Context,
    private val parent: ViewGroup,
    private val onRead: () -> Unit,
    private val onViewMatches: () -> Unit,
    private val onMatchCardNo: (String) -> Boolean,
    private val onDismiss: () -> Unit = {},
    private val onSwitch: (CardPage) -> Unit
) {
    private var onShowCallback: (() -> Unit)? = null
    private var panelRef: LinearLayout? = null
    private lateinit var nonResultScroll: ScrollView
    private lateinit var resultFrame: FrameLayout
    private var resultTop:Int?=null
    private var resultLayoutPending=false
    private var resultEpoch=0
    private lateinit var faceToggle: TextView
    private lateinit var numberToggle: TextView
    private lateinit var moreButton: TextView
    private val moreRows=listOf("卡片厂商","芯片厂商","应用目录","密钥版本","算法启用","卡种类型","互通卡种","发卡机构","发卡地区")
    val needsResultMeasure get()=resultTop==null && !resultLayoutPending
    private var layoutVariants: List<FoundInfo> = emptyList()
    private var readVariants: List<FoundInfo> = emptyList()
    private var captureInformation:(()->TripCardPack.Snapshot)?=null
    private var shownInfo: FoundInfo? = null
    private var networkBadge: android.widget.TextView? = null
    private var expiredBadge: android.widget.TextView? = null
    private lateinit var viewMatchesBtn: android.widget.TextView
    private lateinit var fInput: android.widget.EditText
    private lateinit var fMatchBtn: android.widget.TextView
    private fun detailAction(description: String): TextView =
        Ui.text(ctx, "⇄", 22f, Ui.BLUE, true).apply {
            gravity = Gravity.CENTER
            includeFontPadding = false
            setPadding(0, 0, 0, 0)
            // Leave room for the row's 6rpx top and bottom padding within its 52rpx minimum.
            layoutParams = LinearLayout.LayoutParams(Ui.rpx(52f), Ui.rpx(36f))
            contentDescription = description
        }

    fun setOnShow(cb: () -> Unit) { onShowCallback = cb }

    private val pulses = mutableListOf<android.animation.ValueAnimator>()
    private val mask: FrameLayout
    val isShowing: Boolean get() = mask.parent != null

    private val scanningView: LinearLayout
    private val foundView: LinearLayout
    private val errorView: LinearLayout
    private val scanHintText: TextView
    private val progressText: TextView
    private var circleProgress: CircleProgressView? = null
    private val fRows = linkedMapOf<String, Pair<LinearLayout, TextView>>()
    private val fDesc: TextView
    private val eMsg: TextView
    private lateinit var eMsgTitle: TextView
    private var progress = 0
    var foundCallCount = 0
    private var intentLogText = ""
    internal var feedbackReadLog:FeedbackReadLog?=null

    init {
        mask = FrameLayout(ctx).apply {
            setBackgroundColor(Color.parseColor("#99000000"))
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setOnClickListener { dismiss() }
        }
        val panel = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.rounded(Color.WHITE, 28f)
            layoutParams = FrameLayout.LayoutParams(Ui.rpx(600f), ViewGroup.LayoutParams.WRAP_CONTENT).apply { gravity = Gravity.CENTER }
            setPadding(Ui.rpx(32f), Ui.rpx(40f), Ui.rpx(32f), Ui.rpx(36f))
            setOnClickListener { }
        }

        // ===== 扫描态 =====
        scanningView = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val radar = FrameLayout(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.rpx(220f), Ui.rpx(220f)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = Ui.rpx(20f) }
        }
        // 3层波纹：空心圆 stroke #1a73e8，2s循环扩散 80→220rpx、透明度0.8→0（对齐小程序 nfc-pulse）
        val waves = mutableListOf<View>()
        repeat(3) { i ->
            val wave = View(ctx).apply {
                val gd = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setStroke(Ui.rpx(3f).toInt(), Color.parseColor("#1a73e8"))
                }
                background = gd
                layoutParams = FrameLayout.LayoutParams(Ui.rpx(80f), Ui.rpx(80f)).apply { gravity = Gravity.CENTER }
            }
            waves.add(wave); radar.addView(wave)
            val anim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 2000; repeatCount = android.animation.ValueAnimator.INFINITE
                startDelay = i * 660L
                addUpdateListener { a ->
                    val t = a.animatedValue as Float
                    val size = Ui.rpx(80f + t * 140f).toInt()
                    wave.layoutParams = FrameLayout.LayoutParams(size, size).apply { gravity = Gravity.CENTER }
                    (wave.background as? android.graphics.drawable.GradientDrawable)?.setStroke(Ui.rpx(3f).toInt(), Color.argb(((0.8f * (1 - t)) * 255).toInt(), 0x1a, 0x73, 0xe8))
                    wave.alpha = 1f
                }
            }
            pulses.add(anim)
        }
        val ringWrap = FrameLayout(ctx).apply {
            layoutParams = FrameLayout.LayoutParams(Ui.rpx(176f), Ui.rpx(176f)).apply { gravity = Gravity.CENTER }
        }
        circleProgress = CircleProgressView(ctx).apply { layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT) }
        ringWrap.addView(circleProgress)
        val ring = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.rounded(Color.WHITE, 100f)
            layoutParams = FrameLayout.LayoutParams(Ui.rpx(152f), Ui.rpx(152f)).apply { gravity = Gravity.CENTER }
            gravity = Gravity.CENTER
        }
        val logoId = ctx.resources.getIdentifier("logo_about", "drawable", ctx.packageName)
        if (logoId != 0) ring.addView(ImageView(ctx).apply { setImageResource(logoId); layoutParams = LinearLayout.LayoutParams(Ui.rpx(76f), Ui.rpx(76f)) })
        progressText = Ui.text(ctx, "0%", 26f, Ui.BLUE, true)
        ring.addView(progressText)
        ringWrap.addView(ring)
        radar.addView(ringWrap)
        scanningView.addView(radar)
        scanHintText = Ui.text(ctx, "请将交通卡贴近手机背部", 32f, Color.parseColor("#202124"), true).apply {
            gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.rpx(24f) }
        }
        scanningView.addView(scanHintText)
        scanningView.addView(Ui.text(ctx, "取消", 28f, Color.parseColor("#9aa0a6")).apply {
            gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.rpx(28f) }
            setOnClickListener { dismiss() }
        })

        // ===== 成功态（所有字段行预建好）=====
        foundView = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            visibility = View.GONE
        }
        foundView.addView(Ui.text(ctx, "✓", 40f, Color.WHITE, true).apply {
            background = Ui.rounded(Color.parseColor("#34a853"), 100f); gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(Ui.rpx(120f),Ui.rpx(120f)).apply {
                gravity=Gravity.CENTER_HORIZONTAL
                topMargin=Ui.rpx(8f)
            }
        })
        fun resultHeading(title:String)=LinearLayout(ctx).apply {
            orientation=LinearLayout.HORIZONTAL
            gravity=Gravity.CENTER_VERTICAL
            minimumHeight=Ui.rpx(48f)
            layoutParams=LinearLayout.LayoutParams(-1,-2).apply { topMargin=Ui.rpx(16f) }
            addView(View(ctx),LinearLayout.LayoutParams(0,1,1f))
            addView(Ui.text(ctx,title,32f,Color.parseColor("#202124"),true).apply {
                gravity=Gravity.CENTER
                setSingleLine(true)
            },LinearLayout.LayoutParams(-2,-2))
            addView(Ui.text(ctx,"重新读取",21f,Ui.BLUE,true).apply {
                gravity=Gravity.END or Gravity.CENTER_VERTICAL
                minimumHeight=Ui.rpx(48f)
                setSingleLine(true)
                setOnClickListener {
                    // The first tap switches to scanning synchronously, so queued taps cannot start another read.
                    if(scanningView.visibility!=View.VISIBLE)showScanning()
                }
            },LinearLayout.LayoutParams(0,-2,1f))
        }
        foundView.addView(resultHeading("读取成功"))
        val infoBox = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.rounded(Color.parseColor("#f8f9fa"), 12f)
            setPadding(Ui.rpx(20f), Ui.rpx(12f), Ui.rpx(20f), Ui.rpx(12f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.rpx(20f) }
        }
        val fieldLabels=listOf("卡片名称","其他应用","卡序列号","有效期","可用余额")+moreRows+"备注说明"
        fieldLabels.forEachIndexed { idx, label ->
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = Ui.rpx(52f)
                setPadding(0, Ui.rpx(6f), 0, Ui.rpx(6f))
            }
            row.addView(Ui.text(ctx, label, 23f, Color.parseColor("#9aa0a6")).apply { layoutParams = LinearLayout.LayoutParams(kotlin.math.ceil(paint.measureText("卡片名称")).toInt() + Ui.dp(8f), ViewGroup.LayoutParams.WRAP_CONTENT) })
            val valueText = Ui.text(ctx, "—", 25f, Color.parseColor("#202124"), true).apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }
            fRows[label] = row to valueText
            row.addView(valueText)
            if (label == "卡片名称") {
                faceToggle = detailAction("切换卡面名称")
                row.addView(faceToggle)
            }
            if (label == "卡序列号") {
                numberToggle = detailAction("切换卡号")
                row.addView(numberToggle)
            }
            if (label == "卡片名称") {
                expiredBadge = Ui.text(ctx, "已过期", 20f, Color.parseColor("#d93025"), true).apply {
                    background = Ui.rounded(Color.parseColor("#fdecea"), 100f)
                    setPadding(Ui.rpx(12f), Ui.rpx(3f), Ui.rpx(12f), Ui.rpx(3f))
                    visibility = View.GONE
                    Ui.margins(this, Ui.rpx(10f), 0, 0, 0)
                }
                row.addView(expiredBadge, row.indexOfChild(faceToggle))
                networkBadge=Ui.text(ctx,"",20f,Color.parseColor("#d93025"),true).apply {
                    visibility=View.GONE
                }
                row.addView(networkBadge,row.indexOfChild(faceToggle))
            }
            if (idx != 0) infoBox.addView(View(ctx).apply {
                setBackgroundColor(Color.parseColor("#eceff1"))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1)
                row.tag = this
            })
            infoBox.addView(row)
        }
        foundView.addView(infoBox)
        fDesc = Ui.text(ctx, "", 24f, Color.parseColor("#5f6368")).apply {
            gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.rpx(16f) }
        }
        foundView.addView(fDesc)
        // 手输仅属于读取失败页，成功页始终打开本次识别的结果。
        fInput = EditText(ctx).apply {
            hint = "输入卡面IIN(号段)或完整卡号"; inputType = android.text.InputType.TYPE_CLASS_NUMBER
            background = Ui.rounded(Color.WHITE, 8f, 2, Ui.BORDER); setPadding(Ui.rpx(20f), Ui.rpx(16f), Ui.rpx(20f), Ui.rpx(16f))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.rpx(80f)).apply { topMargin = Ui.rpx(16f) }
        }
        fMatchBtn = Ui.text(ctx, "匹配渠道", 26f, Color.WHITE, true).apply {
            background = Ui.rounded(Ui.BLUE, 12f); gravity = Gravity.CENTER
            setPadding(Ui.rpx(24f), Ui.rpx(20f), Ui.rpx(24f), Ui.rpx(20f))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.rpx(12f) }
            setOnClickListener {
                val v = fInput.text.toString().trim()
                if (!Regex("310[0-9]{5,}").matches(v)) Toast.makeText(ctx,"请输入 310 开头的卡面 IIN，至少 8 位",Toast.LENGTH_SHORT).show()
                else if (onMatchCardNo(v)) dismiss()
            }
        }
        val foundActions=LinearLayout(ctx).apply {
            orientation=LinearLayout.HORIZONTAL
            layoutParams=LinearLayout.LayoutParams(-1,-2).apply { topMargin=Ui.rpx(24f) }
        }
        moreButton=Ui.text(ctx,"显示更多信息",24f,Ui.BLUE,true).apply {
            gravity=Gravity.CENTER
            background=Ui.rounded(Color.parseColor("#EEF4FC"),12f)
            setSingleLine(true)
            setPadding(Ui.rpx(4f),Ui.rpx(20f),Ui.rpx(4f),Ui.rpx(20f))
        }
        foundActions.addView(moreButton,LinearLayout.LayoutParams(0,-2,1f).apply { marginEnd=Ui.rpx(12f) })
        viewMatchesBtn = Ui.text(ctx, "查看匹配渠道", 24f, Color.WHITE, true).apply {
            background = Ui.rounded(Ui.BLUE, 12f); gravity = Gravity.CENTER
            setSingleLine(true)
            setPadding(Ui.rpx(4f),Ui.rpx(20f),Ui.rpx(4f),Ui.rpx(20f))
            setOnClickListener { onViewMatches(); dismiss() }
        }
        foundActions.addView(viewMatchesBtn,LinearLayout.LayoutParams(0,-2,1f))
        foundView.addView(foundActions)
        foundView.addView(Ui.text(ctx, "关闭", 26f, Color.parseColor("#9aa0a6")).apply {
            gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.rpx(16f) }
            setOnClickListener { dismiss() }
        })
        val apduBtn = Ui.text(ctx, "查看原始APDU日志", 24f, Ui.BLUE).apply {
            gravity = Gravity.CENTER; visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.rpx(12f) }
            setOnClickListener {
                val log = ReadLog.view(intentLogText,full=true)
                val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.parseColor("#1a1a1a")); setPadding(Ui.rpx(24f), Ui.rpx(16f), Ui.rpx(24f), Ui.rpx(16f)) }
                val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
                head.addView(Ui.text(ctx, "APDU 记录(${log.count} 项)", 24f, Color.parseColor("#ffffff"), true).apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) })
                val copyBtn = Ui.text(ctx, "复制", 24f, Ui.BLUE).apply { setTextColor(Color.parseColor("#8ab4f8")); setPadding(Ui.rpx(16f),0,0,0); setOnClickListener {
                    val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("APDU", log.clipboard()))
                    Toast.makeText(ctx, "APDU 记录已复制", Toast.LENGTH_SHORT).show()
                } }
                val shareBtn = Ui.text(ctx, "分享", 24f, Color.parseColor("#8ab4f8")).apply {
                    setPadding(Ui.rpx(16f),0,0,0)
                    setOnClickListener {
                        AlertDialog.Builder(ctx)
                            .setTitle("分享读卡日志")
                            .setMessage("日志可能包含完整卡号、社保信息、交易时间、金额、终端和行程。请确认接收对象，或先取消并长按复制需要的片段。")
                            .setNegativeButton("取消", null)
                            .setPositiveButton("继续分享") { _, _ ->
                                val send=Intent(Intent.ACTION_SEND).apply {
                                    type="text/plain"
                                    putExtra(Intent.EXTRA_TEXT,log.clipboard())
                                }
                                runCatching { ctx.startActivity(Intent.createChooser(send,"分享读卡日志")) }
                                    .onFailure { Toast.makeText(ctx,"无法分享，请先复制日志",Toast.LENGTH_SHORT).show() }
                            }.show()
                    }
                }
                head.addView(copyBtn)
                head.addView(shareBtn)
                box.addView(head)
                box.addView(Ui.text(ctx, "含完整卡片信息和交易记录，请谨慎分享。长按可选字复制", 20f, Color.parseColor("#9aa0a6")).apply { setPadding(0, Ui.rpx(6f), 0, Ui.rpx(4f)) })
                val scroller = ScrollView(ctx).apply { setBackgroundColor(Color.parseColor("#1a1a1a")) }
                val body=SpannableStringBuilder()
                fun addText(value:String,color:String) {
                    if(value.isEmpty()) return
                    val start=body.length
                    body.append(value)
                    body.setSpan(ForegroundColorSpan(Color.parseColor(color)),start,body.length,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                addText(log.summary,"#9AA0A6")
                for(entry in log.rows) {
                    if(body.isNotEmpty()) body.append("\n\n")
                    addText(entry.title,if(entry.info) "#9AA0A6" else "#FFFFFF")
                    if(!entry.info) {
                        if(entry.status.isNotBlank()) { body.append('\n'); addText(entry.status,entry.color) }
                        for(text in listOf(entry.send,entry.recv).filter(String::isNotBlank)) {
                            body.append('\n'); addText(text,"#B0B5BC")
                        }
                    }
                }
                scroller.addView(Ui.text(ctx,"",21f,Color.WHITE).apply {
                    setPadding(0,Ui.rpx(8f),0,Ui.rpx(12f))
                    setText(body,TextView.BufferType.SPANNABLE)
                    setTextIsSelectable(true)
                }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                box.addView(scroller)
                AlertDialog.Builder(ctx).setView(box).setPositiveButton("关闭", null).show()
            }
        }
        apduBtn.tag = "apduBtn"

        // ===== 失败态 =====
        errorView = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            visibility = View.GONE
        }
        errorView.addView(Ui.text(ctx, "!", 40f, Color.WHITE, true).apply {
            background = Ui.rounded(Color.parseColor("#e65100"), 100f); gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(Ui.rpx(120f), Ui.rpx(120f)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = Ui.rpx(8f) }
        })
        errorView.addView(resultHeading("无法读取卡片"),0)
        // nfcError 动态描述（超时/非交联不同）
        eMsgTitle = Ui.text(ctx, "无法读取交联应用", 24f, Color.parseColor("#5f6368")).apply {
            gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.rpx(16f) }
        }
        errorView.addView(eMsgTitle)
        eMsg = Ui.text(ctx, "", 24f, Color.parseColor("#5f6368")).apply {
            gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.rpx(8f) }
        }
        errorView.addView(eMsg)
        errorView.addView(fInput)
        errorView.addView(fMatchBtn)
        errorView.addView(Ui.text(ctx, "关闭", 26f, Color.parseColor("#9aa0a6")).apply {
            gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.rpx(16f) }
            setOnClickListener { dismiss() }
        })

        panel.addView(scanningView)
        panel.addView(foundView)
        panel.addView(errorView)
        panel.addView(apduBtn) // 公共底部：所有页面都显示日志入口
        panelRef = panel
        nonResultScroll = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            addView(panel,FrameLayout.LayoutParams(-1,-2))
        }
        // Scan/error states can scroll (e.g. with the keyboard open). Successful reads use a
        // separate, non-scrolling frame, sized from the real inset-adjusted parent bounds.
        resultFrame = object : FrameLayout(ctx) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                if (panel.parent !== this) {
                    super.onMeasure(widthMeasureSpec,heightMeasureSpec)
                    return
                }
                val width = View.MeasureSpec.getSize(widthMeasureSpec)
                panel.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED))
                val naturalHeight = panel.measuredHeight
                val maximumHeight = if (View.MeasureSpec.getMode(heightMeasureSpec)==View.MeasureSpec.UNSPECIFIED)
                    naturalHeight else View.MeasureSpec.getSize(heightMeasureSpec)
                val height = minOf(naturalHeight, maximumHeight)
                val scale = if (naturalHeight > 0) height.toFloat() / naturalHeight else 1f
                panel.pivotX = width / 2f
                panel.pivotY = 0f
                panel.scaleX = scale
                panel.scaleY = scale
                setMeasuredDimension(width,height)
            }
            override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
                if (panel.parent === this) panel.layout(0,0,panel.measuredWidth,panel.measuredHeight)
            }
        }.apply { visibility=View.GONE }
        // The dim layer can draw edge-to-edge, but the card must stay within the safe area.
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(mask) { _, insets ->
            applySafePadding(insets)
            insets
        }
        mask.addView(nonResultScroll,FrameLayout.LayoutParams(Ui.rpx(600),-2,Gravity.CENTER))
        mask.addView(resultFrame,FrameLayout.LayoutParams(Ui.rpx(600),-2,Gravity.CENTER))
    }

    private fun fallbackBarHeight(name:String,defaultHeight:Int):Int {
        val resources=ctx.resources
        val id=resources.getIdentifier(name,"dimen","android")
        return if(id!=0) resources.getDimensionPixelSize(id) else defaultHeight
    }
    private fun applySafePadding(insets:androidx.core.view.WindowInsetsCompat?) {
        val bars=androidx.core.view.WindowInsetsCompat.Type.systemBars() or androidx.core.view.WindowInsetsCompat.Type.displayCutout()
        val root=androidx.core.view.ViewCompat.getRootWindowInsets(parent)
        val b=insets?.getInsetsIgnoringVisibility(bars)
        val rb=root?.getInsetsIgnoringVisibility(bars)
        val ime=androidx.core.view.WindowInsetsCompat.Type.ime()
        val keyboard=maxOf(insets?.getInsets(ime)?.bottom ?: 0,root?.getInsets(ime)?.bottom ?: 0)
        val knownTop=maxOf(b?.top?:0,rb?.top?:0)
        val knownBottom=maxOf(b?.bottom?:0,rb?.bottom?:0)
        val status=if(knownTop>0) knownTop else fallbackBarHeight("status_bar_height",Ui.dp(24f))
        val nav=if(knownBottom>0) knownBottom else fallbackBarHeight("navigation_bar_height",0)
        mask.setPadding(maxOf(b?.left?:0,rb?.left?:0),status+Ui.dp(20f),
            maxOf(b?.right?:0,rb?.right?:0),maxOf(nav,keyboard)+Ui.dp(18f))
    }
    private fun resetResultAnchor() {
        resultEpoch++
        resultTop=null
        resultLayoutPending=false
        layoutVariants=emptyList()
        readVariants=emptyList()
        captureInformation=null
        shownInfo=null
        resultFrame.alpha=1f
    }

    private fun hideFullCardFields() {
        for(key in moreRows) {
            val row=fRows.getValue(key).first
            row.visibility=View.GONE
            (row.tag as? View)?.visibility=View.GONE
        }
    }

    /** Measure the compact result across the applications available on this card. */
    private fun refreshLayout(resetScroll:Boolean=true) {
        val panel=panelRef ?: return
        val found=foundView.visibility==View.VISIBLE
        val holder=if (found) resultFrame else nonResultScroll
        if (panel.parent !== holder) {
            (panel.parent as? ViewGroup)?.removeView(panel)
            panel.scaleX=1f
            panel.scaleY=1f
            holder.addView(panel,FrameLayout.LayoutParams(-1,-2))
        }
        resultFrame.visibility=if(found) View.VISIBLE else View.GONE
        nonResultScroll.visibility=if(found) View.GONE else View.VISIBLE
        val lp=holder.layoutParams as? FrameLayout.LayoutParams ?: return
        val anchor=if(found) resultTop else null
        val gravity=if(anchor==null) Gravity.CENTER else Gravity.TOP or Gravity.CENTER_HORIZONTAL
        val maximum=(mask.height-mask.paddingBottom-Ui.dp(144f)).coerceAtLeast(mask.paddingTop)
        val margin=anchor?.coerceIn(mask.paddingTop,maximum)?.minus(mask.paddingTop) ?: 0
        if(lp.gravity!=gravity || lp.topMargin!=margin) {
            lp.gravity=gravity
            lp.topMargin=margin
            holder.layoutParams=lp
        }
        if(found && anchor==null && !resultLayoutPending) {
            resultLayoutPending=true
            resultFrame.alpha=0f
            val epoch=resultEpoch
            val observer=resultFrame.viewTreeObserver
            observer.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw():Boolean {
                    (if(observer.isAlive) observer else resultFrame.viewTreeObserver).removeOnPreDrawListener(this)
                    if(epoch!=resultEpoch) return true
                    resultLayoutPending=false
                    if(!isShowing || foundView.visibility!=View.VISIBLE) return true
                    val panel=panelRef
                    val original=shownInfo
                    val width=panel?.width ?: 0
                    val insetTop=mask.paddingTop
                    val available=(mask.height-insetTop-mask.paddingBottom).coerceAtLeast(0)
                    if(panel!=null && original!=null && width>0 && available>0) {
                        val spec=View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY)
                        val natural=View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED)
                        var tallest=0
                        for(candidate in layoutVariants+original) {
                            renderFound(candidate)
                            panel.measure(spec,natural)
                            tallest=maxOf(tallest,panel.measuredHeight)
                        }
                        resultTop=insetTop+((available-tallest).coerceAtLeast(0)/2)
                        renderFound(original)
                    } else resultTop=insetTop
                    layoutVariants=emptyList()
                    resultFrame.alpha=1f
                    refreshLayout(resetScroll=false)
                    // Skip this frame, which still uses the pre-anchor positions.
                    return false
                }
            })
        }
        mask.requestLayout()
        if(resetScroll && !found) nonResultScroll.scrollTo(0,0)
    }

    fun show() {
        if(mask.parent==null) {
            applySafePadding(androidx.core.view.ViewCompat.getRootWindowInsets(parent))
            parent.addView(mask)
            androidx.core.view.ViewCompat.requestApplyInsets(mask)
            onShowCallback?.invoke()
        }
        showScanning()
    }

    internal fun previewBack(progress: Float, edge: Float) {
        // Preview the underlying app without cancelling the NFC read or changing its state.
        mask.alpha = 1f - .72f * progress
        for (i in 0 until mask.childCount) mask.getChildAt(i).apply {
            translationX = mask.width * .15f * progress * edge
            scaleX = 1f - .06f * progress
            scaleY = scaleX
        }
    }

    fun dismiss() {
        previewBack(0f, 1f)
        resetResultAnchor()
        pulses.forEach { it.cancel() }
        setProgress(0)
        intentLogText = ""
        feedbackReadLog = null
        fInput.setText("")
        if (mask.parent != null) { parent.removeView(mask); onDismiss() }
    }

    private fun setProgress(v: Int) {
        progress = v.coerceIn(0, 100)
        progressText.text = "$progress%"
        circleProgress?.progress = progress.toFloat()
    }
    // 主线程只接收当前扫描会话的真实进度。
    fun readingProgress(value: Int) {
        if (scanningView.visibility == View.VISIBLE && (value == 0 || value > progress))
            setProgress(value.coerceIn(0, 99))
    }
    fun completeProgress() = setProgress(100)
    fun showScanHint(text: String) { scanHintText.text = text }

    private fun showScanning() {
        resetResultAnchor()
        pulses.forEach { it.start() }
        intentLogText = ""
        feedbackReadLog = null
        fInput.setText("")
        refreshLogBtn()
        scanningView.visibility = View.VISIBLE
        foundView.visibility = View.GONE
        errorView.visibility = View.GONE
        setProgress(0)
        refreshLayout()
        onRead()
    }

    /** 成功态：所有应用共用固定顺序，展开项排在备注上方。 */
    fun showFound(info: FoundInfo, candidates:List<FoundInfo> = emptyList()) {
        TripSystemPickerHistory.rememberRead(ctx,(listOf(info)+candidates).mapNotNull { it.trips })
        if(needsResultMeasure) layoutVariants=candidates
        if(candidates.isNotEmpty() || readVariants.isEmpty())readVariants=(listOf(info)+candidates).distinctBy { it.page.id }
        else readVariants=readVariants.map { if(it.page==info.page)info else it }
        shownInfo=info
        renderFound(info)
        refreshLayout()
    }

    private fun renderFound(info:FoundInfo) {
        pulses.forEach { it.cancel() }
        scanningView.visibility = View.GONE
        errorView.visibility = View.GONE
        foundView.visibility = View.VISIBLE
        fRows.values.forEach { (row, tv) -> row.visibility = View.GONE; tv.text = "—" }
        setRow("卡片名称",info.cardName)
        val title=fRows.getValue("卡片名称")
        val label=title.first.getChildAt(0) as TextView
        val prefs=ctx.getSharedPreferences("display",Context.MODE_PRIVATE)
        val isTransit=info.page==CardPage.TRANSIT
        val red=Color.parseColor("#d93025")
        fun issue(prefix:String)=info.problems.any { it.startsWith(prefix) }
        fun mark(label:String) { fRows.getValue(label).second.setTextColor(red) }
        val namePreference=if(isTransit) "cardFace" else "localCardName"
        val primaryName=displayText(if(isTransit)info.cardName else info.cityTitle.substringAfter(')',info.cityTitle).ifBlank { info.cardName })
        val faceName=displayText(if(isTransit)info.face else info.cardName)
        val displayNames=TripCardPack.Names(primaryName,faceName)
        var showAlternate=prefs.getBoolean(namePreference,false)
        fun renderTitle() {
            val chosen=displayNames.copy(alternate=showAlternate)
            label.text=chosen.label()
            title.second.text=chosen.value().ifBlank { "—" }
            faceToggle.contentDescription=if(isTransit) "切换卡片名称与卡面名称" else "切换城市名称与卡面名称"
        }
        faceToggle.visibility=View.VISIBLE
        renderTitle()
        faceToggle.setOnClickListener {
            showAlternate=!showAlternate
            prefs.edit().putBoolean(namePreference,showAlternate).apply()
            renderTitle()
        }
        setRow("卡片厂商",CardManufacturers.display(info.cardMaker))
        setRow("芯片厂商",CardManufacturers.display(info.chipMaker))
        setRow("应用目录",info.ppse)
        if(info.ppseSegments.isNotEmpty()) {
            val marked=android.text.SpannableStringBuilder()
            info.ppseSegments.distinctBy { it.first }.forEachIndexed { i, (message, tone) ->
                if(i>0) marked.append('\n')
                val start=marked.length
                marked.append(message)
                val color=when(tone) {
                    "warn" -> Color.parseColor("#DBA100")
                    "error" -> Color.parseColor("#d93025")
                    else -> null
                }
                if(color!=null && marked.length>start) marked.setSpan(
                    android.text.style.ForegroundColorSpan(color), start, marked.length,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
            fRows.getValue("应用目录").second.text=marked
        }
        showApps(info)
        val cardNumberRow=fRows.getValue("卡序列号")
        val canToggleNumber=info.faceNumber.isNotBlank() && info.faceNumberReason.isBlank()
        val numberPreference=if(info.page.id=="mac") "macFaceNumber" else "cuFaceNumber"
        var showFaceNumber=canToggleNumber && prefs.getBoolean(numberPreference,false)
        fun renderNumber() {
            (cardNumberRow.first.getChildAt(0) as TextView).text =
                if(showFaceNumber) "卡面卡号" else info.numberLabel
            setRow("卡序列号",if(showFaceNumber) info.faceNumber else info.cardNo)
            if(issue("卡号") || issue("15长度") || issue("9F0C长度")) mark("卡序列号")
            numberToggle.contentDescription=if(!canToggleNumber) "查看不能切换的原因"
                else if(showFaceNumber) "切换到卡序列号" else "切换到卡面卡号"
        }
        numberToggle.text=if(canToggleNumber) "⇄" else "？"
        numberToggle.visibility=if(canToggleNumber || info.faceNumberReason.isNotBlank()) View.VISIBLE else View.GONE
        numberToggle.setOnClickListener {
            if(canToggleNumber) {
                showFaceNumber=!showFaceNumber
                prefs.edit().putBoolean(numberPreference,showFaceNumber).apply()
                renderNumber()
            } else if(info.faceNumberReason.isNotBlank()) {
                AlertDialog.Builder(ctx).setTitle("不能切换卡号").setMessage(info.faceNumberReason)
                    .setPositiveButton("知道了",null).show()
            }
        }
        renderNumber()
        setRow("密钥版本", info.algorithm)
        if(isTransit && info.algorithm.endsWith("(未知)")) mark("密钥版本")
        setRow("有效期","")
        val validity=fRows.getValue("有效期").second
        val range=android.text.SpannableStringBuilder()
        fun appendDate(raw:String, reason:String, expired:Boolean=false) {
            val normalized=displayText(raw).takeUnless { it.isBlank() || it=="—" } ?: "未读到"
            val compact=if(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}").matches(normalized)) normalized.replace("-","") else normalized
            val initial=range.length
            range.append(compact)
            if(reason.isNotEmpty() || expired) range.setSpan(android.text.style.ForegroundColorSpan(Color.parseColor("#d93025")),
                initial,range.length,android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if(reason.isNotEmpty()) {
                val help=range.length
                range.append("？")
                range.setSpan(object:android.text.style.ClickableSpan() {
                    override fun updateDrawState(ds:android.text.TextPaint) { ds.color=Ui.BLUE; ds.isUnderlineText=false }
                    override fun onClick(widget:View) {
                        AlertDialog.Builder(ctx).setTitle("日期来源不一致").setMessage(reason)
                            .setPositiveButton("知道了",null).show()
                    }
                },help,range.length,android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        appendDate(info.issueDate,info.issueDateConflict,issue("启用日期"))
        range.append("-")
        appendDate(info.expiryDate,info.expiryDateConflict,info.expired || issue("到期日期"))
        val showHelp=info.issueDateConflict.isNotEmpty() || info.expiryDateConflict.isNotEmpty()
        validity.movementMethod=if(showHelp) android.text.method.LinkMovementMethod.getInstance() else null
        validity.text=range
        networkBadge?.apply {
            visibility=if(info.networkStatus in setOf("已退网","未入网")) View.VISIBLE else View.GONE
            text=info.networkStatus+"？"
            setOnClickListener {
                AlertDialog.Builder(ctx).setMessage("请注意"+info.networkName+info.networkStatus)
                    .setPositiveButton("知道了",null).show()
            }
        }
        expiredBadge?.visibility=if(info.expired) View.VISIBLE else View.GONE
        fun tint(value:String,ok:String,red:String?=null):Int? {
            val code=value.substringBefore("(")
            if(!isTransit || code.length!=ok.length || !Regex("[0-9A-F]+").matches(code) || code==ok) return null
            return Color.parseColor(if(red==null || red==code) "#d93025" else "#DBA100")
        }
        setPair("算法启用",info.df69,info.cardStatus,if(issue("8050") || info.df69.endsWith("(异常)")) red else tint(info.df69,"00"),
            if(issue("启用标识")) red else tint(info.cardStatus,"01"))
        setRow("卡种类型",info.cardType)
        setRow("互通卡种",info.interchange)
        tint(info.cardType,"01","00")?.let { fRows.getValue("卡种类型").second.setTextColor(it) }
        if(!info.managementError) tint(info.interchange,"0001","0000")?.let { fRows.getValue("互通卡种").second.setTextColor(it) }
        if(issue("17长度")) { mark("卡种类型"); mark("互通卡种") }
        setRow("发卡机构",info.transitCodes.getOrNull(0).orEmpty())
        if(issue("机构代码")) mark("发卡机构")
        if(isTransit) setPair("发卡地区",info.transitCodes.getOrNull(1).orEmpty(),info.transitCodes.getOrNull(2).orEmpty(),
            if(info.provinceError) red else null,if(info.cityError) red else null)
        else setRow("发卡地区",info.transitCodes.getOrNull(2).orEmpty())
        setRow("可用余额", info.balance)
        if(issue("余额")) mark("可用余额")
        setRow("备注说明",info.remark.ifBlank { "仅供参考" })
        hideFullCardFields()
        captureInformation={
            val fields=fRows.filterKeys { it!="其他应用" }.map { (key,pair)->
                val fieldName=(pair.first.getChildAt(0) as TextView).text.toString()
                val value=android.text.SpannedString(pair.second.text)
                val colored=value.getSpans(0,value.length,android.text.style.ForegroundColorSpan::class.java).map {
                    TripCardPack.Mark(value.getSpanStart(it),value.getSpanEnd(it),color=it.foregroundColor)
                }
                val dated=if(key=="有效期") {
                    val reasons=listOf(info.issueDateConflict,info.expiryDateConflict).filter(String::isNotEmpty)
                    value.getSpans(0,value.length,android.text.style.ClickableSpan::class.java)
                        .sortedBy { value.getSpanStart(it) }.zip(reasons).map { (span,reason) ->
                            TripCardPack.Mark(value.getSpanStart(span),value.getSpanEnd(span),help=reason)
                        }
                } else emptyList()
                TripCardPack.Field(fieldName,value.toString(),pair.second.currentTextColor,colored+dated,key)
            }
            TripCardPack.Snapshot(info.trips ?: TripHistory(),info.cardNo,info.tripIssuerName,
                title.second.text.toString(),info.cardName,fields,displayNames.copy(alternate=showAlternate),
                info.page,TripCardPack.NumberView(info.numberLabel,displayText(info.cardNo),displayText(info.faceNumber),
                    showFaceNumber,info.faceNumberReason),
                TripCardPack.TitleStatus(info.expired,info.networkStatus.takeIf { networkBadge?.visibility==View.VISIBLE }.orEmpty(),
                    info.networkName+info.networkStatus),displayText(info.otherApps).takeUnless { it=="—" },info.exportAnomaly,info.cityTitle)
        }
        moreButton.setOnClickListener {
            val currentSnapshot=captureInformation?.invoke() ?: return@setOnClickListener
            val current=shownInfo ?: info
            val all=(readVariants+current).distinctBy { it.page.id }.mapNotNull { candidate ->
                if(candidate.page==current.page) currentSnapshot else {
                    renderFound(candidate)
                    captureInformation?.invoke()
                }
            }
            renderFound(current)
            TripDialog.showApplications(ctx,TripCardPack.Group(all,current.page.id),openCardInfo=true,readLog=feedbackReadLog,
                onAppSwitch={ page -> onSwitch(page) },
                onAppNameToggle={ page,alternate ->
                    prefs.edit().putBoolean(if(page==CardPage.TRANSIT) "cardFace" else "localCardName",alternate).apply()
                    shownInfo?.takeIf { it.page==page }?.let(::renderFound)
                },
                onAppNumberToggle={ page,face ->
                    prefs.edit().putBoolean(if(page.id=="mac") "macFaceNumber" else "cuFaceNumber",face).apply()
                    shownInfo?.takeIf { it.page==page }?.let(::renderFound)
                })
        }
        fRows.values.forEach { (row, _) -> (row.tag as? View)?.visibility = row.visibility }
        fDesc.text = "按卡名和适用条件匹配到 "+info.matchCount+" 条充值渠道"
        viewMatchesBtn.visibility = View.VISIBLE
        intentLogText = info.apduLog
        devModeOn = info.devMode
        refreshLogBtn()
    }
    private fun displayText(s:String)=s.replace('（','(').replace('）',')')
    private fun setRow(label: String, value: String,fallback:String="未读到") {
        val (row, tv) = fRows[label] ?: return
        tv.text = displayText(value).takeUnless { it.isBlank() || it=="—" } ?: fallback
        tv.setTextColor(Color.parseColor("#202124"))
        row.setOnClickListener(null)
        row.visibility = View.VISIBLE
    }
    private fun setPair(key:String,first:String,second:String,firstColor:Int?=null,secondColor:Int?=null) {
        fun missing(s:String)=s.isBlank() || s=="—" || s=="未读到"
        if(missing(first) && missing(second)) { setRow(key,"未读到"); return }
        val pair=android.text.SpannableStringBuilder()
        fun append(raw:String,color:Int?) {
            val start=pair.length
            pair.append(if(missing(raw)) "未读到" else displayText(raw))
            if(color!=null) pair.setSpan(android.text.style.ForegroundColorSpan(color),
                start,pair.length,android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        append(first,firstColor)
        pair.append('\u200B') // visual join with a wrap opportunity only between the two groups
        append(second,secondColor)
        setRow(key,"")
        fRows.getValue(key).second.text=pair
    }
    private fun showApps(info:FoundInfo) {
        val (row,tv)=fRows.getValue("其他应用")
        val text=android.text.SpannableStringBuilder()
        fun appendLogo(res:Int) {
            if(res==0) return
            val icon=ctx.getDrawable(res) ?: return
            val height=Ui.dp(14f)
            val scale=minOf(height.toFloat()/icon.intrinsicHeight.coerceAtLeast(1),
                Ui.dp(20f).toFloat()/icon.intrinsicWidth.coerceAtLeast(1))
            icon.setBounds(0,0,(icon.intrinsicWidth*scale).toInt().coerceAtLeast(1),
                (icon.intrinsicHeight*scale).toInt().coerceAtLeast(1))
            val pos=text.length
            text.append("\uFFFC\u00a0")
            text.setSpan(android.text.style.ImageSpan(icon,android.text.style.DynamicDrawableSpan.ALIGN_BASELINE),
                pos,pos+1,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        for(page in info.alternatives) {
            if(text.isNotEmpty()) text.append("   ")
            val from=text.length
            appendLogo(CardStandards.forApplication(page))
            text.append(displayText(page.label).replace(" ","\u00a0")).append("\u00a0›")
            text.setSpan(object:android.text.style.ClickableSpan(){
                override fun onClick(widget:View) { onSwitch(page) }
                override fun updateDrawState(ds:android.text.TextPaint) { ds.color=Ui.BLUE; ds.isUnderlineText=false }
            },from,text.length,android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if(info.otherApps.isNotBlank() && info.otherApps!="无") {
            if(text.isNotEmpty()) text.append("   ")
            val names=displayText(info.otherApps).split('、')
            names.forEachIndexed { index, name ->
                if(index>0) text.append('、')
                appendLogo(CardStandards.forDetectedName(name))
                text.append(name)
            }
        }
        if(text.isEmpty()) text.append("未读到")
        tv.movementMethod=if(info.alternatives.isEmpty()) null else android.text.method.LinkMovementMethod.getInstance()
        tv.text=text
        row.visibility=View.VISIBLE
    }

    /** 设置APDU日志（所有页面共用）；devMode且有日志时显示入口 */
    fun setLog(log: String, dev: Boolean) {
        intentLogText = if (dev) log else ""
        devModeOn = dev
        refreshLogBtn()
    }
    private fun refreshLogBtn() {
        panelRef?.findViewWithTag<View>("apduBtn")?.visibility =
            if (devModeOn && intentLogText.isNotBlank()) View.VISIBLE else View.GONE
    }
    private var devModeOn = false

    /** 失败态：title=nfcError动态文案, message=nfcNoUnionRemark(可空) */
    fun showError(message: String, title: String = "无法读取交联应用") {
        resetResultAnchor()
        setProgress(0)
        pulses.forEach { it.cancel() }
        scanningView.visibility = View.GONE
        foundView.visibility = View.GONE
        errorView.visibility = View.VISIBLE
        fInput.visibility = View.VISIBLE; fMatchBtn.visibility = View.VISIBLE
        eMsgTitle.text = title
        eMsg.text = message
        eMsg.visibility = if (message.isBlank()) View.GONE else View.VISIBLE
        refreshLayout()
    }

    fun showSimpleMessage(msg: String) = showError(msg)

    data class FoundInfo(
        val trips:TripHistory?=null, val face:String="", val ppse:String="—", val managementError:Boolean=false,
        val cardName: String = "", val algorithm: String = "", val df69: String = "",
        val otherApps: String = "无", val cardStatus: String = "", val cardNo: String = "",
        val issueDate: String = "", val expiryDate: String = "", val interchange: String = "",
        val cardType: String = "", val remark: String = "仅供参考",
        val matchCount: Int = 0, val channelsUnlisted: Boolean = false, val printed:Boolean=false,
        val page: CardPage = CardPage.TRANSIT, val balance: String = "",
        val alternatives: List<CardPage> = emptyList(), val apduLog: String = "", val devMode: Boolean = false,
        val expired: Boolean = false, val networkStatus:String="", val networkName:String="",
        val problems:Set<String> = emptySet(), val provinceError:Boolean=false, val cityError:Boolean=false, val numberLabel: String = "卡序列号", val interchangeLabel:String="互通卡种", val ppseSegments: List<Pair<String,String>> = emptyList(),
        val faceNumber:String="", val cityTitle:String="", val ownDirectories:List<String> = emptyList(),
        val cardMaker:String="未知", val chipMaker:String="未知", val faceNumberReason:String="",
        val issueDateConflict:String="", val expiryDateConflict:String="",
        val transitCodes:List<String> = emptyList(), val tripIssuerName:String="",
        val exportAnomaly:TripCardAnomaly?=null
    )
}
