package com.example.jiaolian

import android.content.Context
import android.graphics.Color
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
    private lateinit var faceToggle: TextView
    private var expiredTipView: android.widget.TextView? = null
    private var expiredBadge: android.widget.TextView? = null
    private lateinit var viewMatchesBtn: android.widget.TextView
    private lateinit var fInput: android.widget.EditText
    private lateinit var fMatchBtn: android.widget.TextView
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
    private val fRows = mutableMapOf<String, Pair<LinearLayout, TextView>>()
    private val fDesc: TextView
    private val eMsg: TextView
    private lateinit var eMsgTitle: TextView
    private var progress = 0
    var foundCallCount = 0
    private var intentLogText = ""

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
            layoutParams = LinearLayout.LayoutParams(Ui.rpx(120f), Ui.rpx(120f)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = Ui.rpx(8f) }
        })
        foundView.addView(Ui.text(ctx, "读取成功", 32f, Color.parseColor("#202124"), true).apply {
            gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.rpx(16f) }
        })
        val infoBox = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.rounded(Color.parseColor("#f8f9fa"), 12f)
            setPadding(Ui.rpx(20f), Ui.rpx(12f), Ui.rpx(20f), Ui.rpx(12f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.rpx(20f) }
        }
        val fieldLabels = listOf("卡片名称", "PPSE命中项", "密钥版本", "算法标识", "其他应用", "启用标识", "卡序列号", "启用日期", "有效日期", "互通卡种", "卡种类型", "电子现金", "可用余额", "备注说明")
        fieldLabels.forEachIndexed { idx, label ->
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = Ui.rpx(52f)
                setPadding(0, Ui.rpx(6f), 0, Ui.rpx(6f))
            }
            row.addView(Ui.text(ctx, label, 23f, Color.parseColor("#9aa0a6")).apply { layoutParams = LinearLayout.LayoutParams(kotlin.math.ceil(paint.measureText("PPSE命中项")).toInt() + Ui.dp(8f), ViewGroup.LayoutParams.WRAP_CONTENT) })
            val valueText = Ui.text(ctx, "—", 25f, Color.parseColor("#202124"), true).apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }
            fRows[label] = row to valueText
            row.addView(valueText)
            if(label=="卡片名称") {
                faceToggle=Ui.text(ctx,"⇄",34f,Ui.BLUE,true).apply {
                    gravity=Gravity.CENTER
                    minimumWidth=Ui.dp(40f)
                    minimumHeight=Ui.dp(36f)
                    contentDescription="切换卡面名称"
                }
                row.addView(faceToggle)
            }
            if (label == "有效日期") {
                expiredBadge = Ui.text(ctx, "已过期", 20f, Color.parseColor("#d93025"), true).apply {
                    background = Ui.rounded(Color.parseColor("#fdecea"), 100f)
                    setPadding(Ui.rpx(12f), Ui.rpx(3f), Ui.rpx(12f), Ui.rpx(3f))
                    visibility = View.GONE
                    Ui.margins(this, Ui.rpx(10f), 0, 0, 0)
                }
                row.addView(expiredBadge)
            }
            if (idx != 0) infoBox.addView(View(ctx).apply {
                setBackgroundColor(Color.parseColor("#eceff1"))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1)
                row.tag = this
            })
            infoBox.addView(row)
        }
        foundView.addView(infoBox)
        expiredTipView = Ui.text(ctx, "当前卡片已过期，部分NFC充值渠道无法续期，请确认后再充值。", 22f, Color.parseColor("#d93025")).apply {
            visibility = View.GONE
            background = Ui.rounded(Color.parseColor("#fdecea"), 10f)
            setPadding(Ui.rpx(16f), Ui.rpx(12f), Ui.rpx(16f), Ui.rpx(12f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.rpx(12f) }
        }
        foundView.addView(expiredTipView)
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
        viewMatchesBtn = Ui.text(ctx, "查看匹配渠道", 26f, Color.WHITE, true).apply {
            background = Ui.rounded(Ui.BLUE, 12f); gravity = Gravity.CENTER
            setPadding(Ui.rpx(24f), Ui.rpx(20f), Ui.rpx(24f), Ui.rpx(20f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.rpx(24f) }
            setOnClickListener { onViewMatches(); dismiss() }
        }
        foundView.addView(viewMatchesBtn)
        foundView.addView(Ui.text(ctx, "关闭", 26f, Color.parseColor("#9aa0a6")).apply {
            gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.rpx(16f) }
            setOnClickListener { dismiss() }
        })
        val apduBtn = Ui.text(ctx, "查看原始APDU日志", 24f, Ui.BLUE).apply {
            gravity = Gravity.CENTER; visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.rpx(12f) }
            setOnClickListener {
                // 解析结构化日志，按小程序格式渲染
                val lines = intentLogText.split("\n")
                val apduRows = lines.filter { it.startsWith("APDU|") }
                val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.parseColor("#1a1a1a")); setPadding(Ui.rpx(24f), Ui.rpx(16f), Ui.rpx(24f), Ui.rpx(16f)) }
                // 头部：APDU 记录(N 项）+ 复制按钮
                val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
                head.addView(Ui.text(ctx, "APDU 记录（${apduRows.size} 项)", 24f, Color.parseColor("#ffffff"), true).apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) })
                val copyBtn = Ui.text(ctx, "复制", 24f, Color.parseColor("#8ab4f8")).apply { setPadding(Ui.rpx(16f),0,0,0); setOnClickListener {
                    val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("APDU", intentLogText))
                    Toast.makeText(ctx, "已复制", Toast.LENGTH_SHORT).show()
                } }
                head.addView(copyBtn); box.addView(head)
                // 摘要行（对齐小程序）：命中项(N): 名称 || 归类: 分类
                val hitNames = mutableListOf<String>()
                val hitCats = mutableListOf<String>()
                for (line in lines) {
                    if (line.startsWith("APDU|")) {
                        val p = line.split("|")
                        if (p.size >= 4 && p[3] == "9000") {
                            if (!hitNames.contains(p[2])) hitNames.add(p[2])
                            if (!hitCats.contains(p[1])) hitCats.add(p[1])
                        }
                    }
                }
                val summary = "命中项(${hitNames.size}): ${hitNames.joinToString(", ")} || 归类: ${hitCats.joinToString(", ")}"
                box.addView(Ui.text(ctx, summary, 21f, Color.parseColor("#9aa0a6")).apply { setPadding(0, Ui.rpx(8f), 0, Ui.rpx(4f)) })
                val scroller = ScrollView(ctx).apply { setBackgroundColor(Color.parseColor("#1a1a1a")) }
                val rowsBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(0, Ui.rpx(12f), 0, 0) }
                for (line in lines) {
                    if (line.startsWith("APDU|")) {
                        val p = line.split("|")
                        if (p.size >= 6) {
                            val cat = p[1]; val name = p[2]; val status = p[3]; val send = p[4]; val recv = p[5]
                            val ok = status == "9000" || status == "→" || status == "←"
                            val row = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(0, Ui.rpx(8f), 0, Ui.rpx(8f)) }
                            val meta = Ui.text(ctx, "$cat  $name", 21f, Color.parseColor("#ffffff"))
                            row.addView(meta)
                            row.addView(Ui.text(ctx, (if (ok) "✓" else "✗") + status, 21f, if (ok) Color.parseColor("#34a853") else Color.parseColor("#ff7043")))
                            if (send != "→" && send != "←") row.addView(Ui.text(ctx, "发送: $send", 19f, Color.parseColor("#b0b5bc")))
                            row.addView(Ui.text(ctx, "返回: $recv", 19f, Color.parseColor("#b0b5bc")))
                            rowsBox.addView(row)
                        }
                    } else if (line.isNotBlank()) {
                        rowsBox.addView(Ui.text(ctx, line, 20f, Color.parseColor("#9aa0a6")).apply { setPadding(0, Ui.rpx(4f), 0, Ui.rpx(4f)) })
                    }
                }
                scroller.addView(rowsBox); box.addView(scroller)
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
        errorView.addView(Ui.text(ctx, "无法读取卡片", 32f, Color.parseColor("#202124"), true).apply {
            gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.rpx(16f) }
        })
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
        errorView.addView(Ui.text(ctx, "重新读取", 26f, Color.WHITE, true).apply {
            background = Ui.rounded(Ui.BLUE, 12f); gravity = Gravity.CENTER
            setPadding(Ui.rpx(24f), Ui.rpx(20f), Ui.rpx(24f), Ui.rpx(20f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.rpx(12f) }
            setOnClickListener { showScanning() }
        })
        errorView.addView(Ui.text(ctx, "关闭", 26f, Color.parseColor("#9aa0a6")).apply {
            gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.rpx(16f) }
            setOnClickListener { dismiss() }
        })

        panel.addView(scanningView)
        panel.addView(foundView)
        panel.addView(errorView)
        panel.addView(apduBtn) // 公共底部：所有页面都显示日志入口
        panelRef = panel
        val scroll = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            addView(panel,FrameLayout.LayoutParams(-1,-2))
        }
        // 遮罩延伸到系统栏下，只将可滚动内容限制在安全区域。
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(mask) { v, insets ->
            val b=insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars() or
                androidx.core.view.WindowInsetsCompat.Type.displayCutout() or androidx.core.view.WindowInsetsCompat.Type.ime())
            v.setPadding(b.left,b.top+Ui.rpx(20),b.right,b.bottom+Ui.rpx(36))
            insets
        }
        mask.addView(scroll,FrameLayout.LayoutParams(Ui.rpx(600),-2,Gravity.CENTER))
    }

    /** visibility切换后强制布局刷新（弹层在decorView上，GONE→VISIBLE不自动重绘） */
    private fun refreshLayout() {
        mask.requestLayout()
        (panelRef?.parent as? ScrollView)?.scrollTo(0,0)
    }

    fun show() {
        if (mask.parent == null) { parent.addView(mask); androidx.core.view.ViewCompat.requestApplyInsets(mask); onShowCallback?.invoke() }
        showScanning()
    }

    fun dismiss() {
        pulses.forEach { it.cancel() }
        setProgress(0)
        intentLogText = ""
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
        pulses.forEach { it.start() }
        intentLogText = ""
        fInput.setText("")
        refreshLogBtn()
        scanningView.visibility = View.VISIBLE
        foundView.visibility = View.GONE
        errorView.visibility = View.GONE
        setProgress(0)
        refreshLayout()
        onRead()
    }

    /** 成功态：只改文字 + visibility，不重建 View */
    fun showFound(info: FoundInfo) {
        pulses.forEach { it.cancel() }
        scanningView.visibility = View.GONE
        errorView.visibility = View.GONE
        foundView.visibility = View.VISIBLE
        fRows.values.forEach { (row, tv) -> row.visibility = View.GONE; tv.text = "—" }
        setRow("卡片名称",info.cardName)
        val title=fRows.getValue("卡片名称")
        val label=title.first.getChildAt(0) as TextView
        val prefs=ctx.getSharedPreferences("display",Context.MODE_PRIVATE)
        var showFace=info.face.isNotBlank() && prefs.getBoolean("cardFace",false)
        fun renderTitle() {
            label.text=if(showFace) "卡面名称" else "卡片名称"
            title.second.text=displayText(if(showFace) info.face else info.cardName).ifBlank { "—" }
            faceToggle.contentDescription=if(showFace) "切换卡片名称" else "切换卡面名称"
        }
        faceToggle.visibility=if(info.face.isNotBlank()) View.VISIBLE else View.GONE
        renderTitle()
        faceToggle.setOnClickListener {
            showFace=!showFace
            prefs.edit().putBoolean("cardFace",showFace).apply()
            renderTitle()
        }
        setRow("PPSE命中项",info.ppse)
        if(info.ppse.endsWith("(异常)")) fRows.getValue("PPSE命中项").second.setTextColor(Color.parseColor("#d93025"))
        showApps(info)
        if (info.page != CardPage.TRANSIT) {
            setRow("卡序列号", info.cardNo)
            setRow("卡种类型", info.cardType)
            setRow("可用余额", info.balance)
            setRow("备注说明", info.remark)
        } else {
            setRow("密钥版本", info.algorithm)
            setRow("算法标识", info.df69)
            setRow("启用标识", info.cardStatus)
            setRow("卡序列号", info.cardNo)
            setRow("启用日期", info.issueDate)
            setRow("有效日期", info.expiryDate)
            if (info.expired) fRows["有效日期"]?.second?.setTextColor(Color.parseColor("#d93025"))
            expiredBadge?.visibility = if (info.expired) View.VISIBLE else View.GONE
            setRow("互通卡种", info.interchange)
            setRow("卡种类型", info.cardType)
            fun tint(key:String,value:String,ok:String,red:String?=null) {
                val code=value.substringBefore("(")
                if(code.length!=ok.length || !Regex("[0-9A-F]+").matches(code) || code==ok) return
                val color=if(red==null || red==code) "#d93025" else "#DBA100"
                fRows.getValue(key).second.setTextColor(Color.parseColor(color))
            }
            tint("卡种类型",info.cardType,"01","00")
            if(!info.managementError)
                tint("互通卡种",info.interchange,"0001","0000")
            tint("算法标识",info.df69,"00")
            setRow("电子现金", info.eCash)
            setRow("可用余额",info.balance)
            setRow("备注说明", info.remark)
        }
        fRows.values.forEach { (row, _) -> (row.tag as? View)?.visibility = row.visibility }
        expiredTipView?.visibility = if (info.expired) View.VISIBLE else View.GONE
        fDesc.text = "按卡名和适用条件匹配到 "+info.matchCount+" 条充值渠道"
        viewMatchesBtn.visibility = View.VISIBLE
        intentLogText = info.apduLog
        devModeOn = info.devMode
        refreshLogBtn()
        refreshLayout()
    }
    private fun displayText(s:String)=s.replace('（','(').replace('）',')')
    private fun setRow(label: String, value: String) {
        val (row, tv) = fRows[label] ?: return
        tv.text = displayText(value).ifBlank { "—" }
        tv.setTextColor(Color.parseColor("#202124"))
        row.setOnClickListener(null)
        row.visibility = View.VISIBLE
    }
    private fun showApps(info:FoundInfo) {
        val (row,tv)=fRows.getValue("其他应用")
        val text=android.text.SpannableStringBuilder()
        for(page in info.alternatives) {
            if(text.isNotEmpty()) text.append("   ")
            val from=text.length
            text.append(displayText(page.label).replace(" ","\u00a0")).append("\u00a0›")
            text.setSpan(object:android.text.style.ClickableSpan(){
                override fun onClick(widget:View) { onSwitch(page) }
                override fun updateDrawState(ds:android.text.TextPaint) { ds.color=Ui.BLUE; ds.isUnderlineText=false }
            },from,text.length,android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if(info.otherApps.isNotBlank() && info.otherApps!="无") {
            if(text.isNotEmpty()) text.append("   ")
            text.append(displayText(info.otherApps))
        }
        if(text.isEmpty()) text.append("无")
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
        val face:String="", val ppse:String="—", val managementError:Boolean=false,
        val cardName: String = "", val algorithm: String = "", val df69: String = "",
        val otherApps: String = "无", val cardStatus: String = "", val cardNo: String = "",
        val issueDate: String = "", val expiryDate: String = "", val interchange: String = "",
        val cardType: String = "", val eCash: String = "无", val remark: String = "仅供参考",
        val matchCount: Int = 0, val channelsUnlisted: Boolean = false, val printed:Boolean=false,
        val page: CardPage = CardPage.TRANSIT, val balance: String = "",
        val alternatives: List<CardPage> = emptyList(), val apduLog: String = "", val devMode: Boolean = false,
        val expired: Boolean = false
    )
}
