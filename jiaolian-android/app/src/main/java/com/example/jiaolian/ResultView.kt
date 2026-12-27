package com.example.jiaolian

import android.content.Context
import android.graphics.Color
import android.util.TypedValue
import android.view.*
import android.widget.*

/**
 * 结果页 —— 严格按小程序 pages/result/result.wxml + result.wxss 重建。
 */
class ResultView(
    val ctx: Context,
    val engine: SearchEngine,
    val onQuery: (SearchEngine.SearchOpts) -> Unit,
    val onDetail: (SearchEngine.C) -> Unit,
    val onBack: () -> Unit
) {
    val root: ScrollView

    private var scope = SearchEngine.SearchOpts()
    private var keyword = ""
    private var province = ""
    private var area = ""
    private var areaName = ""
    private var cardno = ""
    private var cardnoLabel = ""
    private var allMode = false
    private val pays = mutableListOf<String>()
    private val cats = mutableListOf<String>()
    private val mins = mutableListOf<String>()

    private val payLogo = mapOf("digital" to "pay_pay_digital", "union" to "pay_pay_union", "alipay" to "pay_pay_alipay", "wechat" to "pay_pay_wechat", "other" to "pay_pay_other")
    private val catLogo = mapOf(
        "官方APP" to "logo_about", "其他APP" to "pay_pay_other",
        "云闪付" to "pay_pay_union", "云闪付小程序" to "pay_pay_union",
        "支付宝" to "pay_pay_alipay", "支付宝小程序" to "pay_pay_alipay",
        "微信" to "pay_pay_wechat", "微信小程序" to "pay_pay_wechat"
    )
    private fun drawableId(name: String) = ctx.resources.getIdentifier(name, "drawable", ctx.packageName)
    private fun payName(key: String) = when (key) { "digital" -> "数字人民币"; "union" -> "银联/云闪付"; "alipay" -> "支付宝"; "wechat" -> "微信"; else -> "其他渠道" }

    private lateinit var filterSearchText: TextView
    private lateinit var inputWrap: LinearLayout
    private lateinit var filterInput: EditText
    private lateinit var filterRow: FlowLayout
    private lateinit var payBox: FilterGroup
    private lateinit var catBox: FilterGroup
    private lateinit var minBox: FilterGroup
    private lateinit var metaText: TextView
    private lateinit var sortHint: TextView
    private lateinit var contentBox: LinearLayout
    private lateinit var navTitle: TextView
    private var loadNext: (() -> Unit)? = null
    private var currentList: List<SearchEngine.C> = emptyList()
    private var groupMode = false
    private var renderingFilterRow = false // 防重入

    init {
        root = ScrollView(ctx).apply { setBackgroundColor(Ui.BG); isVerticalScrollBarEnabled = false }
        root.viewTreeObserver.addOnScrollChangedListener {
            if (root.scrollY > 0 && !root.canScrollVertically(1)) loadNext?.invoke()
        }
        val page = Ui.linear(ctx, true).apply { setPadding(0, 0, 0, 0) }
        root.addView(page, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        // 自定义导航栏：状态栏高度白底 + ← 返回 + 动态标题（对齐小程序 setNavigationBarTitle）
        val navBar = Ui.linear(ctx, false).apply {
            setBackgroundColor(Color.WHITE)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.rpx(16f), Ui.statusBarHeight + Ui.rpx(10f), Ui.rpx(16f), Ui.rpx(10f))
        }
        navBar.addView(Ui.text(ctx, "‹ 返回", 26f, Ui.BLUE).apply { setOnClickListener { onBack() } })
        navTitle = Ui.text(ctx, "充值渠道", 28f, Color.parseColor("#202124"), true).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f); gravity = Gravity.CENTER
        }
        navBar.addView(navTitle)
        navBar.addView(View(ctx).apply { layoutParams = LinearLayout.LayoutParams(Ui.rpx(80f), 1) })
        page.addView(navBar)
        // 内容区恢复左右padding
        val contentPage = Ui.linear(ctx, true).apply { setPadding(Ui.rpx(24f), Ui.rpx(20f), Ui.rpx(24f), Ui.rpx(60f)) }
        page.addView(contentPage, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // filter-bar
        val filterBar = Ui.linear(ctx, true).apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = Ui.rpx(16f) } }
        val searchBox = Ui.linear(ctx, false).apply {
            background = Ui.rounded(Color.WHITE, 16f)
            setPadding(Ui.rpx(24f), 0, Ui.rpx(24f), 0)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.rpx(72f))
            gravity = Gravity.CENTER_VERTICAL
            setOnClickListener { toggleInput() }
        }
        searchBox.addView(Ui.text(ctx, "⌕", 36f, Color.parseColor("#9aa0a6")).apply { Ui.margins(this, 0,0,Ui.rpx(14f),0) })
        filterSearchText = Ui.text(ctx, "搜索", 27f, Color.parseColor("#8a9099")).apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }
        searchBox.addView(filterSearchText)
        filterBar.addView(searchBox)

        inputWrap = Ui.linear(ctx, false).apply {
            background = Ui.rounded(Color.WHITE, 16f, 2, Ui.BLUE)
            setPadding(Ui.rpx(20f), 0, Ui.rpx(20f), 0)
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.rpx(72f)).apply { bottomMargin = Ui.rpx(16f) }
            gravity = Gravity.CENTER_VERTICAL
        }
        filterInput = EditText(ctx).apply {
            hint = "搜索"; setTextSize(TypedValue.COMPLEX_UNIT_PX, Ui.rpx(27f).toFloat())
            setTextColor(Ui.TEXT); setHintTextColor(Color.parseColor("#9aa0a6")); background = null
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            isSingleLine = true
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH || actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) { applyKeyword(); true } else false
            }
        }
        inputWrap.addView(filterInput)
        inputWrap.addView(Ui.text(ctx, "清除", 25f, Ui.BLUE).apply { setPadding(Ui.rpx(20f),0,0,0); setOnClickListener { filterInput.setText(""); applyKeyword() } })
        filterBar.addView(inputWrap)
        contentPage.addView(filterBar)

        filterRow = FlowLayout(ctx).apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = Ui.rpx(16f) } }
        contentPage.addView(filterRow)

        payBox = FilterGroup("支付方式", SearchEngine.PAY_KEYS.map { it to payName(it) }, false) { key, on -> if (on) pays.add(key) else pays.remove(key) }
        catBox = FilterGroup("渠道分类", SearchEngine.CATEGORIES.map { it to it }, false) { key, on -> if (on) cats.add(key) else cats.remove(key) }
        minBox = FilterGroup("起充金额", emptyList(), false) { key, on -> if (on) mins.add(key) else mins.remove(key) }
        contentPage.addView(payBox.view); contentPage.addView(catBox.view); contentPage.addView(minBox.view)

        val meta = Ui.linear(ctx, false).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.rpx(4f), Ui.rpx(8f), Ui.rpx(4f), Ui.rpx(20f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        metaText = Ui.text(ctx, "共找到 0 条匹配记录", 25f, Color.parseColor("#6b7280")).apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }
        meta.addView(metaText)
        sortHint = Ui.text(ctx, "按行政区划分组", 24f, Ui.BLUE).apply {
            setOnClickListener { groupMode = !groupMode; text = if (groupMode) "列表视图" else "按行政区划分组"; render(currentList) }
        }
        meta.addView(sortHint)
        contentPage.addView(meta)

        contentBox = Ui.linear(ctx, true).apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT) }
        contentPage.addView(contentBox)
    }

    private inner class FilterGroup(
        private val title: String, items: List<Pair<String, String>>, initiallyOpen: Boolean,
        val onToggle: (String, Boolean) -> Unit
    ) {
        val view: LinearLayout
        private val titleText: TextView
        private val arrow: TextView
        private val chipsBox: FlowLayout
        private val selected = mutableSetOf<String>()
        private var allItems = items

        init {
            view = Ui.linear(ctx, true).apply {
                background = Ui.rounded(Color.WHITE, 16f)
                elevation = 2f
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = Ui.rpx(16f) }
            }
            val head = Ui.linear(ctx, false).apply { setPadding(Ui.rpx(22f), Ui.rpx(16f), Ui.rpx(22f), Ui.rpx(16f)); gravity = Gravity.CENTER_VERTICAL }
            titleText = Ui.text(ctx, "$title（可多选）", 25f, Ui.TEXT2).apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }
            head.addView(titleText)
            arrow = Ui.text(ctx, if (initiallyOpen) "收起 ▴" else "展开 ▾", 23f, Ui.BLUE)
            head.addView(arrow)
            view.addView(head)
            chipsBox = FlowLayout(ctx).apply {
                visibility = if (initiallyOpen) View.VISIBLE else View.GONE
                setPadding(Ui.rpx(22f), 0, Ui.rpx(22f), Ui.rpx(16f))
            }
            items.forEach { (key, label) -> chipsBox.addView(makeChip(key, label, false)) }
            view.addView(chipsBox)
            head.setOnClickListener {
                chipsBox.visibility = if (chipsBox.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                arrow.text = if (chipsBox.visibility == View.VISIBLE) "收起 ▴" else "展开 ▾"
            }
        }
        fun setItems(items: List<Pair<String, String>>) {
            allItems = items
            chipsBox.removeAllViews()
            items.forEach { (key, label) -> chipsBox.addView(makeChip(key, label, selected.contains(key))) }
        }
        fun setSelected(keys: List<String>) { selected.clear(); selected.addAll(keys); setItems(allItems) }
        fun setNames(names: String) { titleText.text = if (names.isBlank()) "$title（可多选）" else "$title：$names" }
        fun expand(open: Boolean) {
            chipsBox.visibility = if (open) View.VISIBLE else View.GONE
            arrow.text = if (open) "收起 ▴" else "展开 ▾"
        }
        private fun makeChip(key: String, label: String, isOn: Boolean): View {
            if (isOn) selected.add(key)
            val chip = Ui.text(ctx, label, 24f, if (isOn) Ui.BLUE else Ui.TEXT2).apply {
                background = Ui.rounded(if (isOn) Ui.LIGHTBLUE else Color.WHITE, 100f, 2, if (isOn) Ui.BLUE else Ui.BORDER)
                setPadding(Ui.rpx(24f), Ui.rpx(12f), Ui.rpx(24f), Ui.rpx(12f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0, Ui.rpx(12f), Ui.rpx(14f), 0) }
            }
            chip.setOnClickListener {
                if (selected.contains(key)) { selected.remove(key); chip.background = Ui.rounded(Color.WHITE,100f,2,Ui.BORDER); chip.setTextColor(Ui.TEXT2); chip.paint.isFakeBoldText = false }
                else { selected.add(key); chip.background = Ui.rounded(Ui.LIGHTBLUE,100f,2,Ui.BLUE); chip.setTextColor(Ui.BLUE); chip.paint.isFakeBoldText = true }
                onToggle(key, selected.contains(key)); refreshQuery()
            }
            return chip
        }
    }

    private fun toggleInput() {
        inputWrap.visibility = if (inputWrap.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        if (inputWrap.visibility == View.VISIBLE) { filterInput.setText(keyword); filterInput.requestFocus() }
    }
    private fun applyKeyword() {
        keyword = filterInput.text.toString().trim()
        cardno = ""; cardnoLabel = ""; allMode = false
        val digits = keyword.filterNot { it.isWhitespace() || it == '-' }
        if (Regex("[0-9]{8,}").matches(digits)) {
            cardno = digits
            cardnoLabel = "手输号段"
            keyword = ""
        }
        filterInput.setText("")
        inputWrap.visibility = View.GONE
        filterSearchText.text = keyword.ifBlank { "搜索" }
        refreshQuery()
    }
    fun currentOpts() = scope.copy(
        keyword = keyword, province = province, area = area, areaName = areaName,
        pays = pays.toList(), cats = cats.toList(), mins = mins.toList(),
        cardno = cardno, cardnoLabel = cardnoLabel, allMode = allMode)

    fun setQuery(opts: SearchEngine.SearchOpts, triggerQuery: Boolean = true) {
        scope = opts
        root.scrollTo(0,0)
        groupMode = false
        sortHint.text = "按行政区划分组"
        inputWrap.visibility = View.GONE
        filterInput.setText("")
        keyword = opts.keyword; province = opts.province; area = opts.area; areaName = opts.areaName
        pays.clear(); pays.addAll(opts.pays); cats.clear(); cats.addAll(opts.cats); mins.clear(); mins.addAll(opts.mins)
        cardno = opts.cardno; cardnoLabel = opts.cardnoLabel; allMode = opts.allMode
        filterSearchText.text = keyword.ifBlank { cardnoLabel.ifBlank { "搜索" } }
        // 动态标题（对齐小程序 result.js setNavigationBarTitle）
        val catNames = cats.joinToString("、")
        val minNames = mins.joinToString("、") { engine.getMinTiers().toMap()[it] ?: it }
        navTitle.text = when {
            cardnoLabel.isNotBlank() -> "卡号匹配"
            allMode -> "全部地区"
            catNames.isNotBlank() -> "分类 $catNames"
            minNames.isNotBlank() -> "起充 $minNames"
            else -> areaName.ifBlank { keyword }.ifBlank { "充值渠道" }
        }
        payBox.setSelected(pays); payBox.setNames(pays.joinToString("、") { payName(it) })
        catBox.setSelected(cats); catBox.setNames(cats.joinToString("、"))
        minBox.setSelected(mins)
        minBox.setItems(engine.sortMinTiers(engine.getMinTiers()))
        minBox.expand(mins.isNotEmpty())
        catBox.expand(cats.isNotEmpty())
        payBox.expand(pays.isNotEmpty())
        minBox.setNames(minNames)
        renderFilterRow()
        if (triggerQuery) onQuery(currentOpts())
    }

    /** 只重绘筛选条件行，不触发查询 */
    private fun clearArea() {
        province = ""; area = ""; areaName = ""
        scope = scope.copy(countyName="", district="", parentCity="", includeSubCities=false)
        refreshQuery()
    }
    private fun renderFilterRow() {
        if (renderingFilterRow) return
        renderingFilterRow = true
        try {
        filterRow.removeAllViews()
        fun chip(label: String, onClear: () -> Unit) {
            filterRow.addView(Ui.text(ctx, "$label ×", 23f, Ui.BLUE).apply {
                background = Ui.rounded(Ui.LIGHTBLUE, 100f); setPadding(Ui.rpx(20f), Ui.rpx(10f), Ui.rpx(20f), Ui.rpx(10f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0,0,Ui.rpx(12f),Ui.rpx(12f)) }
                setOnClickListener { onClear() }
            })
        }
        if (keyword.isNotBlank()) chip("关键词: $keyword") { keyword=""; filterSearchText.text="搜索"; refreshQuery() }
        if (province.isNotBlank() && area.isBlank()) chip("省级行政区划: $province") { clearArea() }
        if (area.isNotBlank()) chip("行政区划: ${areaName.ifBlank { area }}") { clearArea() }
        if (pays.isNotEmpty()) chip("支付: ${pays.joinToString("、"){payName(it)}}") { pays.clear(); payBox.setSelected(emptyList()); payBox.setNames(""); refreshQuery() }
        if (cats.isNotEmpty()) chip("分类: ${cats.joinToString("、")}") { cats.clear(); catBox.setSelected(emptyList()); catBox.setNames(""); refreshQuery() }
        if (cardnoLabel.isNotBlank()) chip(cardnoLabel) { cardno=""; cardnoLabel=""; refreshQuery() }
        if (mins.isNotEmpty()) chip("起充: ${mins.joinToString("、") { engine.getMinTiers().toMap()[it] ?: it }}") { mins.clear(); minBox.setSelected(emptyList()); minBox.setNames(""); refreshQuery() }
        } finally { renderingFilterRow = false }
    }
    fun setResults(list: List<SearchEngine.C>) { currentList = list; render(list) }
    private fun refreshQuery() {
        payBox.setNames(pays.joinToString("、") { payName(it) })
        catBox.setNames(cats.joinToString("、"))
        minBox.setNames(mins.joinToString("、") { engine.getMinTiers().toMap()[it] ?: it })
        filterSearchText.text = keyword.ifBlank { "搜索" }
        navTitle.text = if (cardnoLabel.isNotBlank()) "卡号匹配" else areaName.ifBlank { keyword }.ifBlank { "充值渠道" }
        onQuery(currentOpts())
    }

    private fun render(list: List<SearchEngine.C>) {
        run {
            val num = list.size.toString()
            val full = "共找到 $num 条匹配记录"
            val ss = android.text.SpannableString(full)
            val start = full.indexOf(num)
            ss.setSpan(android.text.style.ForegroundColorSpan(Ui.BLUE), start, start + num.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            ss.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), start, start + num.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            metaText.text = ss
        }
        renderFilterRow()
        loadNext = null
        contentBox.removeAllViews()
        if (list.isEmpty()) { renderEmpty(); return }
        val groups = if (groupMode) list.groupBy { it.province.ifBlank { "其他" } } else emptyMap()
        val rows = if (groupMode) groups.values.flatten() else list
        var index = 0
        val foot = Ui.text(ctx, "", 23f, Ui.BLUE).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(-1,-2)
            setPadding(0,Ui.rpx(30),0,Ui.rpx(30))
        }
        fun appendPage() {
            loadNext = null
            contentBox.removeView(foot)
            val until = minOf(index+40, rows.size)
            while (index < until) {
                val c = rows[index]
                if (groupMode && (index == 0 || rows[index-1].province != c.province)) {
                    val name = c.province.ifBlank { "其他" }
                    val head = Ui.linear(ctx,false).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(Ui.rpx(8),Ui.rpx(12),0,Ui.rpx(16))
                    }
                    head.addView(Ui.text(ctx,name,28f,Ui.TEXT,true))
                    head.addView(Ui.text(ctx,groups[name].orEmpty().size.toString(),20f,Ui.WHITE,true).apply {
                        background = Ui.rounded(Ui.BLUE,100f)
                        setPadding(Ui.rpx(12),Ui.rpx(2),Ui.rpx(12),Ui.rpx(2))
                        layoutParams = LinearLayout.LayoutParams(-2,-2).apply { leftMargin = Ui.rpx(10) }
                    })
                    contentBox.addView(head)
                }
                contentBox.addView(channelCard(c,groupMode))
                index++
            }
            foot.text = if (index < rows.size) "加载更多" else "— 已显示全部 —"
            foot.isEnabled = index < rows.size
            contentBox.addView(foot)
            if (index < rows.size) loadNext = { appendPage() }
        }
        foot.setOnClickListener { appendPage() }
        appendPage()
    }

    private fun copyFeedback(text: String) {
        try {
            val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("反馈", text))
            Toast.makeText(ctx, "反馈信息已复制，请粘贴发送给开发者", Toast.LENGTH_LONG).show()
        } catch (e: Exception) { Toast.makeText(ctx, "复制失败", Toast.LENGTH_SHORT).show() }
    }

    private fun renderEmpty() {
        val box = Ui.linear(ctx, true).apply { gravity = Gravity.CENTER_HORIZONTAL; setPadding(Ui.rpx(40f), Ui.rpx(100f), Ui.rpx(40f), Ui.rpx(100f)) }
        box.addView(Ui.text(ctx, "⌕", 90f, Color.parseColor("#c8cdd3")).apply { gravity = Gravity.CENTER })
        box.addView(Ui.text(ctx, "没有找到匹配的渠道", 30f, Color.parseColor("#3c4043"), true).apply { gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.rpx(28f) } })
        val desc = if (cardnoLabel.isNotBlank()) "未找到适用渠道，请核对号段或调整筛选条件" else "试试更换关键词，或清除筛选条件"
        box.addView(Ui.text(ctx, desc, 25f, Color.parseColor("#9aa0a6")).apply { gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.rpx(12f) } })
        val actions = Ui.linear(ctx,false).apply { gravity=Gravity.CENTER }
        actions.addView(Ui.text(ctx, "查看全部渠道", 26f, Color.WHITE).apply {
            background = Ui.rounded(Ui.BLUE, 100f); setPadding(Ui.rpx(40f), Ui.rpx(16f), Ui.rpx(40f), Ui.rpx(16f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.rpx(36f) }
            setOnClickListener { setQuery(SearchEngine.SearchOpts()) }
        })
        actions.addView(Ui.text(ctx, "复制反馈信息", 24f, Ui.BLUE).apply {
            background = Ui.rounded(Ui.LIGHTBLUE, 100f); setPadding(Ui.rpx(36f), Ui.rpx(14f), Ui.rpx(36f), Ui.rpx(14f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.rpx(36f); leftMargin = Ui.rpx(14) }
            setOnClickListener { copyFeedback("【交联指南·反馈更新】\n搜索条件：\n关键词：${if(keyword.count{it.isDigit()}>=8) "卡号查询" else keyword}\n行政区划：${areaName.ifBlank { area }}\n请补充新渠道信息：") }
        })
        box.addView(actions)
        contentBox.addView(box)
    }

    private fun channelCard(c: SearchEngine.C, inGroup: Boolean = false): View {
        val card = Ui.linear(ctx, true).apply {
            background = Ui.rounded(Color.WHITE, 20f)
            elevation = 3f
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = Ui.rpx(18f) }
            setPadding(Ui.rpx(26f), Ui.rpx(24f), Ui.rpx(26f), Ui.rpx(18f))
        }
        val body = Ui.linear(ctx, true).apply { setOnClickListener { onDetail(c) } }
        val head = Ui.linear(ctx, false).apply { gravity = Gravity.CENTER_VERTICAL }
        val loc = Ui.linear(ctx, false).apply { gravity = Gravity.CENTER_VERTICAL; layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }
        if (!inGroup && c.province.isNotBlank()) loc.addView(Ui.text(ctx, c.province, 21f, Ui.BLUE).apply {
            background = Ui.rounded(Ui.LIGHTBLUE, 8f); setPadding(Ui.rpx(12f), Ui.rpx(4f), Ui.rpx(12f), Ui.rpx(4f)); Ui.margins(this, 0,0,Ui.rpx(12f),0)
        })
        loc.addView(Ui.text(ctx, c.city, 30f, Color.parseColor("#202124"), true))
        if(c.networkStatus=="已退网") loc.addView(Ui.text(ctx," 已退网？",22f,Color.parseColor("#d93025"),true).apply {
            setOnClickListener { android.app.AlertDialog.Builder(ctx).setMessage("请注意${c.city}已退网").setPositiveButton("知道了",null).show() }
        })
        head.addView(loc)
        head.addView(Ui.text(ctx, "起充 ${c.min}", 24f, Color.parseColor("#e65100"), true))
        body.addView(head)

        val appRow = Ui.linear(ctx, false).apply { gravity = Gravity.CENTER_VERTICAL; layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.rpx(14f) } }
        appRow.addView(Ui.text(ctx, if (c.placeholder) "暂未收录适用渠道" else if (c.closed) "暂停服务 · ${c.app}" else c.app, 27f, Ui.TEXT2).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) })
        val catName = engine.categoryOf(c)
        val catId = drawableId(catLogo[catName] ?: "pay_pay_other")
        val catTag = Ui.linear(ctx, false).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(Ui.rpx(14f), Ui.rpx(6f), Ui.rpx(14f), Ui.rpx(6f)); background = Ui.rounded(Color.parseColor("#f1f3f5"), 100f) }
        (catTag.layoutParams as? LinearLayout.LayoutParams)?.setMargins(Ui.rpx(12f),0,0,0)
        if (catId != 0) catTag.addView(ImageView(ctx).apply { setImageResource(catId); layoutParams = LinearLayout.LayoutParams(Ui.rpx(28f), Ui.rpx(28f)).apply { setMargins(0,0,Ui.rpx(8f),0) } })
        catTag.addView(Ui.text(ctx, catName, 22f, Ui.TEXT2))
        if (!c.placeholder) appRow.addView(catTag)
        body.addView(appRow)

        val tags = FlowLayout(ctx).apply { setPadding(0,Ui.rpx(14),0,0) }
        engine.payTags(c).forEach { p ->
            val key = SearchEngine.PAY_KEYS.firstOrNull { payName(it) == p } ?: "other"
            val tid = drawableId(payLogo[key] ?: "pay_pay_other")
            val tag = Ui.linear(ctx, false).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(Ui.rpx(14f), Ui.rpx(6f), Ui.rpx(14f), Ui.rpx(6f)); background = Ui.rounded(Color.parseColor("#f1f3f5"), 100f); layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0,0,Ui.rpx(10f),Ui.rpx(10f)) } }
            if (tid != 0) tag.addView(ImageView(ctx).apply { setImageResource(tid); layoutParams = LinearLayout.LayoutParams(Ui.rpx(28f), Ui.rpx(28f)).apply { setMargins(0,0,Ui.rpx(8f),0) } })
            tag.addView(Ui.text(ctx, p, 22f, Ui.TEXT2))
            tags.addView(tag)
        }
        body.addView(tags)
        if (!inGroup && c.note.isNotBlank()) {
            body.addView(Ui.text(ctx, "备注: ${c.note}", 23f, Color.parseColor("#9aa0a6")).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0, Ui.rpx(12f), 0, 0) } })
        }
        card.addView(body)
        val fbRow = Ui.linear(ctx, false).apply { gravity = Gravity.END; layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.rpx(12f) } }
        fbRow.addView(Ui.text(ctx, "复制反馈", 22f, Color.parseColor("#8a9099")).apply {
            background = Ui.rounded(Color.parseColor("#f5f7fa"), 100f, 1, Ui.BORDER)
            setPadding(Ui.rpx(20f), Ui.rpx(8f), Ui.rpx(20f), Ui.rpx(8f))
            setOnClickListener { copyFeedback("【交联指南·反馈】\n渠道：${c.city}\n入口：${c.app}\n号段：${c.iinRaw}\n备注：${c.note}\n请补充具体问题：") }
        })
        card.addView(fbRow)
        return card
    }
}
