package com.example.jiaolian

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.InputType
import android.util.TypedValue
import android.view.*
import android.view.ViewGroup
import android.widget.*
import java.util.Locale

/** 高保真首页 —— 按小程序 index.wxml + index.wxss 逐像素还原 */
class HomeView(
    val ctx: Context,
    val engine: SearchEngine,
    val onSearch: (String) -> Unit,
    val onAreaSearch: (SearchEngine.SearchOpts) -> Unit,
    val onPay: (String) -> Unit,
    val onFilterApply: (List<String>, List<String>, List<String>) -> Unit,
    val onMenu: (String) -> Unit,
    val onNfc: (String) -> Unit,
    val onHistory: (SearchEngine.SearchOpts) -> Unit
) {
    val root: FrameLayout
    private val selectedCats = mutableSetOf<String>()
    private val selectedPays = mutableSetOf<String>()
    private val selectedMins = mutableSetOf<String>()
    private var areaLabel = "全国"
    private var province = ""
    private var area = ""
    private lateinit var areaPickerText: TextView
    private lateinit var historyBox: LinearLayout
    private var historyPopup: PopupWindow? = null
    private fun showHistory(anchor: View) {
        val popup = historyPopup ?: return
        if (history.isEmpty() || popup.isShowing || !anchor.isAttachedToWindow || anchor.width == 0) return
        popup.width = anchor.width
        popup.showAsDropDown(anchor,0,Ui.rpx(8))
    }
    private lateinit var catGrid: LinearLayout
    private lateinit var minGrid: LinearLayout
    private lateinit var payGrid: LinearLayout
    private var menuPopup: android.widget.PopupWindow? = null
    private lateinit var etKeyword: EditText
    private data class Entry(val label: String, val opts: SearchEngine.SearchOpts)
    private val prefs = ctx.getSharedPreferences("searchHistory", Context.MODE_PRIVATE)
    private val gson = com.google.gson.Gson()
    private val history = runCatching {
        gson.fromJson(prefs.getString("entries", "[]"), Array<Entry>::class.java).toMutableList()
    }.getOrElse { mutableListOf() }
    private fun saveHistory() {
        prefs.edit().putString("entries", gson.toJson(history)).apply()
        renderHistory()
        if (history.isEmpty()) historyPopup?.dismiss()
    }
    private fun isCard(text: String) = Regex("[0-9]{8,}").containsMatchIn(text.filterNot { it.isWhitespace() || it == '-' })
    fun hideHistory() {
        historyPopup?.dismiss()
        etKeyword.clearFocus()
        (ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
            .hideSoftInputFromWindow(root.windowToken,0)
    }
    private var areaTree: com.google.gson.JsonArray? = null
    private var areaIndex = intArrayOf(0, 0, 0)
    private var pendingAreaOpts: SearchEngine.SearchOpts? = null
    private var catCountText: TextView? = null
    private var minCountText: TextView? = null

    init {
        Ui.init(ctx)
        root = FrameLayout(ctx).apply { isFocusableInTouchMode = true; setBackgroundColor(Ui.BG) }
        val scroll = ScrollView(ctx).apply {
            setBackgroundColor(Ui.BG)
            isVerticalScrollBarEnabled = false
            isFillViewport = true // 内容不足时撑满，让 footer 落到底部
        }
        val page = Ui.linear(ctx, true).apply {
            setPadding(0, 0, 0, Ui.rpx(24f))
        }
        scroll.addView(page, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(scroll, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        page.addView(buildHero())
        page.addView(buildSearchBar())
        page.addView(buildAreaSection())
        page.addView(buildCatSection())
        page.addView(buildPaySection())
        page.addView(buildMinSection())

        // footer 在文档流最后 + weight 占位推到底（输入法弹出时正常跟随，不悬浮）
        page.addView(View(ctx).apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f) })
        page.addView(Ui.text(ctx, "APP版本 ${ctx.packageManager.getPackageInfo(ctx.packageName,0).versionName} · 仅供参考，以各官方渠道为准", 21f, Ui.HINT).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.rpx(16f) }
        })
    }

    /** hero：蓝色渐变 + 标题 + 版本badge + ⋯菜单 + 副标题 + 3统计 */
    private fun buildHero(): View {
        val hero = Ui.linear(ctx, true).apply {
            background = Ui.gradientBlue()
            setPadding(Ui.rpx(32f), Ui.statusBarHeight + Ui.rpx(32f), Ui.rpx(32f), Ui.rpx(28f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = Ui.rpx(24f) }
        }
        val top = Ui.linear(ctx, false).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(Ui.text(ctx, "交联指南", 40f, Ui.WHITE, true))
        top.addView(Ui.text(ctx, "数据版本 ${DataStore.version}", 19f, Ui.WHITE).apply {
            background = Ui.rounded(Color.TRANSPARENT, 100f, 1, Color.parseColor("#80FFFFFF"))
            setPadding(Ui.rpx(12f), Ui.rpx(4f), Ui.rpx(12f), Ui.rpx(4f))
            Ui.margins(this, Ui.rpx(16f))
            alpha = 0.9f
        })
        // 占位把⋯推到最右（小程序 header-menu-btn margin-left:auto）
        top.addView(View(ctx).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
        // 三个点用真实圆点 View 横排（避免 ⋯ 字符基线偏下的问题）
        val menuBtn = Ui.linear(ctx, false).apply {
            background = Ui.rounded(Color.parseColor("#40A0C8FF"), 100f)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(Ui.rpx(56f), Ui.rpx(56f))
        }
        repeat(3) {
            menuBtn.addView(View(ctx).apply {
                background = Ui.rounded(Ui.WHITE, 100f)
                layoutParams = LinearLayout.LayoutParams(Ui.rpx(8f), Ui.rpx(8f)).apply { setMargins(Ui.rpx(3f), 0, Ui.rpx(3f), 0) }
            })
        }
        top.addView(menuBtn)

        // 菜单用 PopupWindow 悬浮，不参与 hero 布局（避免撑高 hero）
        val menuItems = listOf("privacy" to "隐私政策", "about" to "关于本工具", "feature" to "功能介绍", "notice" to "使用须知", "thanks" to "特别鸣谢", "appLog" to "APP更新日志", "dataLog" to "数据更新日志", "testMini" to "微信小程序")
        val menuView = Ui.linear(ctx, true).apply {
            setBackgroundColor(Color.WHITE)
            background = Ui.rounded(Ui.WHITE, 12f)
            elevation = 8f
            clipChildren = true
            clipToPadding = true
        }
        menuItems.forEach { (key, label) ->
            // 每项：白底文字 + 底部1px分隔线（同小程序 border-bottom #eceff1）
            val row = Ui.linear(ctx, true).apply { setBackgroundColor(Color.WHITE) }
            row.addView(Ui.text(ctx, label, 26f, Ui.TEXT2).apply {
                setPadding(Ui.rpx(24f), Ui.rpx(18f), Ui.rpx(24f), Ui.rpx(18f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                setOnClickListener { menuPopup?.dismiss(); onMenu(key) }
            })
            row.addView(View(ctx).apply {
                setBackgroundColor(Color.parseColor("#eceff1"))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1)
            })
            menuView.addView(row)
        }
        menuPopup = android.widget.PopupWindow(menuView, Ui.rpx(240f), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            isOutsideTouchable = true
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        }
        menuBtn.setOnClickListener { v ->
            hideHistory()
            if (menuPopup?.isShowing == true) menuPopup?.dismiss()
            else menuPopup?.showAsDropDown(v, -(Ui.rpx(240f) - v.width), Ui.rpx(6f))
        }
        val container = FrameLayout(ctx)
        container.addView(top, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // 重建hero：container替代top
        hero.removeAllViews()
        hero.addView(container)
        hero.addView(Ui.text(ctx, "全国交通一卡通 · 充值渠道速查", 23f, Ui.WHITE).apply { alpha = 0.88f; layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.rpx(6f) } })
        val stats = Ui.linear(ctx, false).apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.rpx(22f) } }
        val statsData = listOf(DataStore.statsChannels.toString() to "充值渠道",
            DataStore.statsProvinces.toString() to "省级行政区划",DataStore.statsPayMethods.toString() to "支付方式")
        statsData.forEach { (num, label) ->
            val cell = Ui.linear(ctx, true).apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f); gravity = Gravity.CENTER }
            val n = Ui.text(ctx, num, 38f, Ui.WHITE, true)
            val l = Ui.text(ctx, label, 21f, Ui.WHITE).apply { alpha = 0.85f; layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.rpx(4f) } }
            cell.addView(n); cell.addView(l); stats.addView(cell)
        }
        hero.addView(stats)
        return hero
    }

    /** 搜索栏：⌕ input NFC 搜索 + 历史下拉 */
    private fun buildSearchBar(): View {
        val wrap = Ui.linear(ctx, true).apply {
            background = Ui.rounded(Ui.WHITE, 20f)
            elevation = 2f
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(Ui.rpx(28),0,Ui.rpx(28),Ui.rpx(26)) }
        }
        val bar = Ui.linear(ctx, false).apply {
            background = Ui.rounded(Ui.WHITE, 20f)
            setPadding(Ui.rpx(24f), Ui.rpx(10f), Ui.rpx(10f), Ui.rpx(10f))
            gravity = Gravity.CENTER_VERTICAL
        }
        bar.addView(Ui.text(ctx, "⌕", 38f, Color.parseColor("#9aa0a6")).apply { Ui.margins(this, 0,0,Ui.rpx(14f),0) })
        etKeyword = EditText(ctx).apply {
            hint = "卡/号/区划/渠道/支付/起充等"
            setTextSize(TypedValue.COMPLEX_UNIT_PX, Ui.rpx(27f).toFloat())
            setTextColor(Ui.TEXT); setHintTextColor(Color.parseColor("#9aa0a6"))
            background = null; inputType = InputType.TYPE_CLASS_TEXT
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, Ui.rpx(56f), 1f)
            isSingleLine = true
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            setOnEditorActionListener { _, id, _ ->
                if (id == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) { doSearch(); true } else false
            }
            setOnFocusChangeListener { _, has -> if (has) showHistory(bar) else historyPopup?.dismiss() }
            setOnClickListener { showHistory(bar) }
        }
        bar.addView(etKeyword)
        val nfcBtn = Ui.text(ctx, "NFC", 22f, Ui.BLUE, true).apply {
            background = Ui.rounded(Color.TRANSPARENT, 12f, 2, Ui.BLUE)
            setPadding(Ui.rpx(14f), Ui.rpx(12f), Ui.rpx(14f), Ui.rpx(12f))
            Ui.margins(this, 0,0,Ui.rpx(10f),0)
            setOnClickListener {
                val kw = etKeyword.text.toString().trim()
                hideHistory()
                if (kw in listOf("978","438","114514") || isCard(kw)) etKeyword.setText("")
                onNfc(kw)
            }
        }
        bar.addView(nfcBtn)
        val searchBtn = Ui.text(ctx, "搜索", 25f, Ui.WHITE).apply {
            background = Ui.rounded(Ui.BLUE, 12f)
            setPadding(Ui.rpx(28f), Ui.rpx(12f), Ui.rpx(28f), Ui.rpx(12f))
            setOnClickListener { doSearch() }
        }
        bar.addView(searchBtn)
        wrap.addView(bar)

        // 历史下拉
        historyBox = Ui.linear(ctx, true).apply {
            background = Ui.rounded(Ui.WHITE, 16f)
            elevation = 10f
            setPadding(Ui.rpx(24f), Ui.rpx(20f), Ui.rpx(24f), Ui.rpx(12f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.rpx(8f) }
        }
        historyPopup = PopupWindow(historyBox,-2,-2,false).apply {
            isOutsideTouchable = true
            inputMethodMode = PopupWindow.INPUT_METHOD_NEEDED
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            elevation = Ui.dp(6f).toFloat()
        }
        renderHistory()
        return wrap
    }

    private fun doSearch() {
        val kw = etKeyword.text.toString().trim()
        hideHistory()
        if (kw.contains("烤鸭")) {
            etKeyword.setText("")
            val sky = FrameLayout(ctx).apply {
                background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(Color.parseColor("#87ceeb"),Color.parseColor("#e0f6ff"),Color.parseColor("#fff7e6")))
            }
            val duck = ImageView(ctx).apply { setImageResource(ctx.resources.getIdentifier("roast_duck","drawable",ctx.packageName)) }
            sky.addView(duck, FrameLayout.LayoutParams(Ui.rpx(290),Ui.rpx(290), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
            root.addView(sky, FrameLayout.LayoutParams(-1,-1))
            duck.animate().translationY(-root.height.toFloat()).rotation(-15f).setDuration(3000L)
                .withEndAction { root.removeView(sky) }.start()
            sky.setOnClickListener { duck.animate().cancel(); root.removeView(sky) }
            return
        }
        if (isCard(kw)) etKeyword.setText("")
        onSearch(kw)
    }

    fun addHistory(label: String, opts: SearchEngine.SearchOpts) {
        if (label.isBlank() || isCard(label) || isCard(opts.keyword) || opts.cardno.isNotBlank() || opts.cardnoLabel.isNotBlank()) return
        history.removeAll { it.label == label }
        history.add(0, Entry(label, opts))
        saveHistory()
        historyPopup?.dismiss()
    }

    private fun renderHistory() {
        historyBox.removeAllViews()
        val head = Ui.linear(ctx, false).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(Ui.text(ctx, "搜索历史", 22f, Color.parseColor("#9aa0a6")))
        val clear = Ui.text(ctx, "清空", 22f, Ui.BLUE).apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f); gravity = Gravity.END; setOnClickListener { history.clear(); saveHistory() } }
        head.addView(clear); historyBox.addView(head)
        val list = FlowLayout(ctx)
        history.forEach { h ->
            val chip = Ui.linear(ctx, false).apply {
                background = Ui.rounded(Color.parseColor("#f1f3f5"), 100f)
                setPadding(Ui.rpx(20f), Ui.rpx(8f), Ui.rpx(12f), Ui.rpx(8f))
                layoutParams = ViewGroup.MarginLayoutParams(-2,-2).apply { setMargins(0,0,Ui.rpx(12),Ui.rpx(12)) }
                gravity = Gravity.CENTER_VERTICAL
            }
            chip.addView(Ui.text(ctx, h.label, 23f, Color.parseColor("#5f6368")).apply {
                maxWidth = Ui.rpx(520); maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
                setOnClickListener { etKeyword.setText(h.opts.keyword); hideHistory(); onHistory(h.opts) }
            })
            chip.addView(Ui.text(ctx, " ×", 23f, Color.parseColor("#9aa0a6")).apply {
                Ui.margins(this, Ui.rpx(6f), 0, 0, 0)
                setOnClickListener { history.remove(h); saveHistory() }
            })
            list.addView(chip)
        }
        val scroller = object : ScrollView(ctx) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(Ui.rpx(300), View.MeasureSpec.AT_MOST))
            }
        }
        scroller.addView(list)
        scroller.setOnTouchListener { v, _ -> v.parent.requestDisallowInterceptTouchEvent(true); false }
        historyBox.addView(scroller)
    }

    /** 行政区划查找 */
    private fun buildAreaSection(): View {
        val sec = Ui.linear(ctx, true).apply { setPadding(Ui.rpx(28f),0,Ui.rpx(28f),0); layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = Ui.rpx(24f) } }
        sec.addView(sectionHead("按行政区划查找", "民政部行政区划"))
        val row = Ui.linear(ctx, false).apply { gravity = Gravity.CENTER_VERTICAL }
        areaPickerText = Ui.text(ctx, "全国", 26f, Ui.TEXT2).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val picker = Ui.linear(ctx, false).apply {
            background = Ui.rounded(Ui.WHITE, 20f)
            elevation = 2f
            setPadding(Ui.rpx(24f), 0, Ui.rpx(24f), 0)
            layoutParams = LinearLayout.LayoutParams(0, Ui.rpx(76f), 1f)
            gravity = Gravity.CENTER_VERTICAL
            setOnClickListener { hideHistory(); showAreaPicker() }
        }
        picker.addView(areaPickerText)
        picker.addView(Ui.text(ctx, "▾", 26f, Ui.BLUE).apply { Ui.margins(this, Ui.rpx(12f),0,0,0) })
        row.addView(picker)
        val btn = Ui.text(ctx, "查找", 26f, Ui.WHITE, true).apply {
            background = Ui.rounded(Ui.BLUE, 14f)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(Ui.rpx(130f), Ui.rpx(76f)).apply { setMargins(Ui.rpx(14f),0,0,0) }
            setOnClickListener {
                val o = pendingAreaOpts
                onAreaSearch(o ?: SearchEngine.SearchOpts(allMode=true))
            }
        }
        row.addView(btn)
        sec.addView(row)
        return sec
    }

    /** 区划数据树缓存 */
    private fun loadAreaTree(): com.google.gson.JsonArray {
        areaTree?.let { return it }
        val t = DataStore.areasJson?.getAsJsonArray("provinces") ?: com.google.gson.JsonArray()
        areaTree = t
        return t
    }

    /** 省/市/区县 三级联动 picker（对齐小程序 areaUtil） */
    private fun showAreaPicker() {
        val tree = loadAreaTree()
        val provNames = mutableListOf("全国")
        tree.forEach { provNames.add(it.asJsonObject.get("name").asString) }
        fun cityNames(pi: Int): List<String> {
            val out = mutableListOf("全省 / 全市")
            if (pi > 0) tree[pi - 1].asJsonObject.getAsJsonArray("cities")?.forEach { out.add(it.asJsonObject.get("name").asString) }
            return out
        }
        fun countyNames(pi: Int, ci: Int): List<String> {
            val out = mutableListOf("全部区县")
            if (pi > 0 && ci > 0) {
                tree[pi - 1].asJsonObject.getAsJsonArray("cities")?.get(ci - 1)?.asJsonObject
                    ?.getAsJsonArray("counties")?.forEach { out.add(it.asJsonObject.get("name").asString) }
            }
            return out
        }
        val row = Ui.linear(ctx, false).apply { setPadding(Ui.rpx(12f), Ui.rpx(16f), Ui.rpx(12f), 0) }
        val pProv = NumberPicker(ctx).apply {
            minValue = 0; maxValue = provNames.size - 1; value = areaIndex[0].coerceIn(0, provNames.size - 1)
            displayedValues = provNames.toTypedArray(); wrapSelectorWheel = false
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val pCity = NumberPicker(ctx).apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f); wrapSelectorWheel = false }
        val pCounty = NumberPicker(ctx).apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f); wrapSelectorWheel = false }
        fun setOptions(picker: NumberPicker, names: List<String>, initial: Int) {
            picker.displayedValues = null
            picker.minValue = 0
            picker.maxValue = names.lastIndex
            picker.value = initial.coerceIn(0, names.lastIndex)
            picker.displayedValues = names.toTypedArray()
            picker.wrapSelectorWheel = false
            picker.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        }
        pProv.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        fun refreshCounty(q: Int = 0) = setOptions(pCounty, countyNames(pProv.value,pCity.value), q)
        fun refreshCity(c: Int = 0, q: Int = 0) {
            setOptions(pCity,cityNames(pProv.value),c)
            refreshCounty(q)
        }
        pProv.setOnValueChangedListener { _, _, _ -> refreshCity() }
        pCity.setOnValueChangedListener { _, _, _ -> refreshCounty() }
        refreshCity(areaIndex[1], areaIndex[2])
        row.addView(pProv); row.addView(pCity); row.addView(pCounty)
        android.app.AlertDialog.Builder(ctx).setTitle("选择行政区划").setView(row)
            .setPositiveButton("确定") { _, _ -> applyArea(pProv.value, pCity.value, pCounty.value) }
            .setNegativeButton("取消", null).show()
    }

    /** 解析三级选择并回退（对齐小程序 queryOf） */
    private fun applyArea(pi: Int, ci: Int, qi: Int) {
        val tree = loadAreaTree()
        areaIndex = intArrayOf(pi, ci, qi)
        val provObj = if (pi > 0) tree[pi - 1].asJsonObject else null
        val provName = provObj?.get("name")?.asString ?: "全国"
        val provShort = provObj?.get("short")?.asString ?: ""
        val cities = provObj?.getAsJsonArray("cities")
        val cityObj = if (ci > 0 && cities != null) cities[ci - 1].asJsonObject else null
        val cityName = cityObj?.get("name")?.asString
        val counties = cityObj?.getAsJsonArray("counties")
        val countyObj = if (qi > 0 && counties != null) counties[qi - 1].asJsonObject else null
        val countyName = countyObj?.get("name")?.asString

        var areaName = ""
        var label = provName
        var level = "province"
        if (countyName != null) { areaName = countyName; level = "county"; label = "$provName · ${cityName ?: ""} · $countyName" }
        else if (cityName != null) { areaName = cityName; level = "city"; label = "$provName · $cityName" }

        val selectedDistrict = if (level == "city" && areaName.isNotBlank()) areaName else ""
        var subCities = level == "city" && areaName.isNotBlank()
        fun hitOf(a: String) = engine.hasArea(provShort,a)
        if (areaName.isNotBlank()) {
            var hit = hitOf(areaName)
            if (!hit && level == "county" && cityName != null) {
                areaName = cityName; label = "$provName · $cityName"; subCities = false
                hit = hitOf(areaName)
            }
            if (!hit && level == "city" && cityObj != null && (cityObj.getAsJsonArray("counties")?.size() ?: 0) == 0) {
                areaName = ""; label = provName; subCities = false
            }
        }
        if (countyName != null && cityName == "金华市") {
            areaName = cityName
            label = "$provName · $cityName · $countyName"
        }
        areaPickerText.text = label
        province = provShort
        area = areaName
        pendingAreaOpts = SearchEngine.SearchOpts(
            province = provShort, area = areaName, areaName = label,
            includeSubCities = subCities, countyName = if (level == "county") countyName ?: "" else "",
            district = selectedDistrict
        )
    }

    private fun sectionHead(title: String, hint: String? = null, more: String? = null, onMore: (() -> Unit)? = null): View {
        val h = Ui.linear(ctx, false).apply { gravity = Gravity.CENTER_VERTICAL; layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = Ui.rpx(14f) } }
        h.addView(Ui.text(ctx, title, 28f, Color.parseColor("#202124"), true))
        if (hint != null) h.addView(Ui.text(ctx, hint, 20f, Ui.HINT).apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f); gravity = Gravity.END })
        if (more != null) h.addView(Ui.text(ctx, more, 23f, Ui.BLUE).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f); gravity = Gravity.END
            if (onMore != null) setOnClickListener { onMore() }
        })
        return h
    }

    /** 渠道分类卡片网格（4 张卡，每张主+小程序半列） */
    private fun buildCatSection(): View {
        val sec = Ui.linear(ctx, true).apply { setPadding(Ui.rpx(28f),0,Ui.rpx(28f),0); layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = Ui.rpx(24f) } }
        val catHead = Ui.linear(ctx, false).apply { gravity = Gravity.CENTER_VERTICAL; layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = Ui.rpx(14f) } }
        catHead.addView(Ui.text(ctx, "按渠道分类查找", 28f, Color.parseColor("#202124"), true))
        catCountText = Ui.text(ctx, "", 20f, Ui.HINT).apply { Ui.margins(this, Ui.rpx(12f), 0, 0, 0) }
        catHead.addView(catCountText)
        catHead.addView(View(ctx).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
        catHead.addView(Ui.text(ctx, "查找 ›", 23f, Ui.BLUE).apply { setOnClickListener { applyFilter("cats") } })
        sec.addView(catHead)
        catGrid = Ui.linear(ctx, false).apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT) }
        val cards = listOf(
            Quad("官方APP", "其他APP", "官方", "APP", null, true, "其他", "APP"),
            Quad("云闪付", "云闪付小程序", null, null, "pay_pay_union", false, "小程序", null),
            Quad("支付宝", "支付宝小程序", null, null, "pay_pay_alipay", false, "小程序", null),
            Quad("微信", "微信小程序", null, null, "pay_pay_wechat", false, "小程序", null)
        )
        cards.forEachIndexed { i,q ->
            val card = buildCatCard(q)
            if (i == cards.lastIndex) (card.layoutParams as LinearLayout.LayoutParams).rightMargin = 0
            catGrid.addView(card)
        }
        sec.addView(catGrid)
        return sec
    }

    data class Quad(val mainKey: String, val miniKey: String, val mainText: String?, val mainEn: String?, val logo: String?, val other: Boolean, val miniText: String, val miniEn: String?)

    private fun buildCatCard(q: Quad): View {
        val card = Ui.linear(ctx, false).apply {
            background = Ui.rounded(Ui.WHITE, 14f, 2, Ui.BORDER)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(0,0,Ui.rpx(12f),0) }
            setPadding(0, Ui.rpx(16f), 0, Ui.rpx(16f))
            gravity = Gravity.CENTER_VERTICAL
        }
        val main = Ui.linear(ctx, true).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f); gravity = Gravity.CENTER; isClickable = true
        }
        if (q.logo != null) {
            val id = ctx.resources.getIdentifier(q.logo, "drawable", ctx.packageName)
            main.addView(ImageView(ctx).apply { setImageResource(id); layoutParams = LinearLayout.LayoutParams(Ui.rpx(56f), Ui.rpx(56f)) })
            main.addView(Ui.text(ctx, q.mainKey, 20f, Ui.TEXT2).apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.rpx(8f) } })
        } else {
            main.addView(Ui.text(ctx, q.mainText!!.toCharArray().joinToString("\n"), 22f, Ui.TEXT2, true).apply { gravity = Gravity.CENTER })
            main.addView(Ui.text(ctx, q.mainEn!!, 20f, Ui.TEXT2, true))
        }
        main.setOnClickListener { toggleCat(q.mainKey, main) }
        card.addView(main)
        card.addView(View(ctx).apply { setBackgroundColor(Color.parseColor("#eceff1")) },LinearLayout.LayoutParams(maxOf(1,Ui.rpx(1)), -1))

        val mini = Ui.linear(ctx, true).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            gravity = Gravity.CENTER
            setOnClickListener { toggleCat(q.miniKey, this) }
        }
        // border-left 用左侧细线代替
        val miniTextColor = when (q.miniKey) { "支付宝小程序" -> Color.parseColor("#1677ff"); "微信小程序" -> Color.parseColor("#09bb07"); "云闪付小程序" -> Ui.RED; else -> Color.parseColor("#7030A0") }
        mini.addView(Ui.text(ctx, q.miniText.toCharArray().joinToString("\n"), 22f, miniTextColor, true).apply { gravity = Gravity.CENTER })
        if (q.miniEn != null) mini.addView(Ui.text(ctx, q.miniEn, 20f, miniTextColor, true))
        (mini.layoutParams as LinearLayout.LayoutParams).rightMargin = Ui.rpx(8)
        card.addView(mini)
        return card
    }
    private fun toggleCat(key: String, view: View) {
        if (selectedCats.contains(key)) { selectedCats.remove(key); view.alpha = 1f } else { selectedCats.add(key); view.alpha = 0.5f }
        // 只切选中态，不跳转（同小程序 onCatTap）
        catCountText?.text = if (selectedCats.isEmpty()) "" else "已选 ${selectedCats.size} 项"
    }

    /** 点「查找 ›」：带所有已选条件跳转 */
    private fun applyFilter(type: String) {
        if (type == "cats" && selectedCats.isEmpty()) { Toast.makeText(ctx, "请先选择渠道分类", Toast.LENGTH_SHORT).show(); return }
        if (type == "mins" && selectedMins.isEmpty()) { Toast.makeText(ctx, "请先选择起充金额", Toast.LENGTH_SHORT).show(); return }
        onFilterApply(selectedCats.toList(), selectedPays.toList(), selectedMins.toList())
    }

    /** 支付方式图标网格（4+其他） */
    private fun buildPaySection(): View {
        val sec = Ui.linear(ctx, true).apply { setPadding(Ui.rpx(28f),0,Ui.rpx(28f),0); layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = Ui.rpx(24f) } }
        sec.addView(sectionHead("按支付方式查找"))
        payGrid = Ui.linear(ctx, false).apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT) }
        val pays = listOf(
            Triple("digital", "数字人民币", "pay_pay_digital"),
            Triple("union", "银联/云闪付", "pay_pay_union"),
            Triple("alipay", "支付宝", "pay_pay_alipay"),
            Triple("wechat", "微信", "pay_pay_wechat"),
            Triple("other", "其他", "pay_pay_other")
        )
        pays.forEach { (key, name, logo) ->
            val item = Ui.linear(ctx, true).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(0,0,Ui.rpx(12f),0) }
                gravity = Gravity.CENTER; setPadding(0, Ui.rpx(16f), 0, Ui.rpx(16f)); isClickable = true
                background = Ui.rounded(when(key) { "digital" -> Color.parseColor("#fff3e0"); "union" -> Color.parseColor("#fdecec"); "alipay" -> Color.parseColor("#e8f1ff"); "wechat" -> Color.parseColor("#e7f6ec"); else -> Color.parseColor("#f3e9fb") }, 14f)
            }
            val id = ctx.resources.getIdentifier(logo, "drawable", ctx.packageName)
            item.addView(ImageView(ctx).apply { setImageResource(id); layoutParams = LinearLayout.LayoutParams(Ui.rpx(56f), Ui.rpx(56f)) })
            item.addView(Ui.text(ctx, name.replace("/云闪付", ""), 20f, Ui.TEXT2).apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.rpx(8f) } })
            item.setOnClickListener {
                // 小程序 onPayTap：单击立即跳结果页（单个支付筛选）
                onPay(key)
            }
            if (key == "other") (item.layoutParams as LinearLayout.LayoutParams).rightMargin=0
            payGrid.addView(item)
        }
        sec.addView(payGrid)
        return sec
    }

    /** 起充金额 chips */
    private fun buildMinSection(): View {
        val sec = Ui.linear(ctx, true).apply { setPadding(Ui.rpx(28f),0,Ui.rpx(28f),0); layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = Ui.rpx(16f) } }
        val minHead = Ui.linear(ctx, false).apply { gravity = Gravity.CENTER_VERTICAL; layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = Ui.rpx(14f) } }
        minHead.addView(Ui.text(ctx, "按起充金额查找", 28f, Color.parseColor("#202124"), true))
        minCountText = Ui.text(ctx, "", 20f, Ui.HINT).apply { Ui.margins(this, Ui.rpx(12f), 0, 0, 0) }
        minHead.addView(minCountText)
        minHead.addView(View(ctx).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
        minHead.addView(Ui.text(ctx, "查找 ›", 23f, Ui.BLUE).apply { setOnClickListener { applyFilter("mins") } })
        sec.addView(minHead)
        minGrid = Ui.linear(ctx, true).apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT) }
        // 使用小程序 sortMinTiers 的顺序：无+≤20 → 大数字 → 外币
        val tiers = engine.sortMinTiers(engine.getMinTiers())
        val screenPx = ctx.resources.displayMetrics.widthPixels
        val availablePx = screenPx - Ui.rpx(56f) // 减去左右28rpx padding
        var row = Ui.linear(ctx, false).apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT) }
        var rowWidth = 0
        tiers.forEach { (key, label) ->
            val chip = Ui.text(ctx, label, 23f, Ui.TEXT2).apply {
                maxLines = 1
                background = Ui.rounded(Ui.WHITE, 100f, 2, Ui.BORDER)
                setPadding(Ui.rpx(20f), Ui.rpx(10f), Ui.rpx(20f), Ui.rpx(10f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0,0,Ui.rpx(12f),Ui.rpx(12f)) }
                setOnClickListener {
                    if (selectedMins.contains(key)) { selectedMins.remove(key); background = Ui.rounded(Ui.WHITE,100f,2,Ui.BORDER); setTextColor(Ui.TEXT2); paint.isFakeBoldText = false }
                    else { selectedMins.add(key); background = Ui.rounded(Ui.LIGHTBLUE,100f,2,Ui.BLUE); setTextColor(Ui.BLUE); paint.isFakeBoldText = true }
                    minCountText?.text = if (selectedMins.isEmpty()) "" else "已选 ${selectedMins.size} 项"
                    // 只切选中态，不跳转
                }
            }
            // 精确测量 chip 宽度：先 measure 再决定换行（避免估算偏差）
            chip.measure(0, 0)
            val chipW = chip.measuredWidth + Ui.rpx(12f)
            if (rowWidth + chipW > availablePx && rowWidth > 0) {
                minGrid.addView(row)
                row = Ui.linear(ctx, false).apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT) }
                rowWidth = 0
            }
            row.addView(chip)
            rowWidth += chipW
        }
        if (row.childCount > 0) minGrid.addView(row)
        sec.addView(minGrid)
        return sec
    }

}
