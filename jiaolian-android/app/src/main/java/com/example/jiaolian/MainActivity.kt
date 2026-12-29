package com.example.jiaolian

import androidx.core.view.WindowCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.Color
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.os.Bundle
import android.util.TypedValue
import android.view.*
import android.view.ViewGroup
import android.widget.*
import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity

/** 主 Activity —— 高保真小程序 UI + 八达通识别模块 */
class MainActivity : AppCompatActivity() {
    internal val tripCardBackup=TripCardBackupUi(this)
    internal val tripExportEditsBackup=TripExportEditsBackupUi(this)

    private var feedbackPickerCallback:((android.net.Uri?)->Unit)?=null
    private val feedbackMediaPicker=registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        val callback=feedbackPickerCallback
        feedbackPickerCallback=null
        callback?.invoke(uri)
    }
    internal fun pickFeedbackMedia(onPicked:(android.net.Uri?)->Unit):Boolean {
        if(feedbackPickerCallback!=null)return false
        feedbackPickerCallback=onPicked
        return runCatching { feedbackMediaPicker.launch(FeedbackMedia.mimeTypes) }.fold(
            onSuccess={true},onFailure={feedbackPickerCallback=null;false})
    }

    private var pendingTripScreenshot:java.io.File?=null
    private val tripScreenshotDestination=registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("image/png")) { uri ->
        val file=pendingTripScreenshot
        pendingTripScreenshot=null
        if(uri!=null && file!=null)Thread {
            val ok=runCatching {
                checkNotNull(contentResolver.openOutputStream(uri)).use { out->file.inputStream().use { it.copyTo(out) } }
            }.isSuccess
            runOnUiThread { Toast.makeText(this,if(ok)"长图已保存" else "保存长图失败",Toast.LENGTH_SHORT).show() }
        }.start()
    }
    internal fun saveTripScreenshotDocument(file:java.io.File) {
        pendingTripScreenshot=file
        runCatching { tripScreenshotDestination.launch(file.name) }.onFailure {
            pendingTripScreenshot=null
            Toast.makeText(this,"无法打开长图保存窗口",Toast.LENGTH_SHORT).show()
        }
    }
    private fun pendingTripCsv()=java.io.File(cacheDir,"trip-export-pending-v2.json")
    private var tripCsvInFlight=false
    private var onTripCsvQueueChanged:(()->Unit)?=null
    private val tripCsvDestination=registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        val pending=pendingTripCsv()
        val notify=onTripCsvQueueChanged
        onTripCsvQueueChanged=null
        val drafts=if(uri==null)emptyList() else runCatching {
            TripExportBatch.decode(pending.readText(Charsets.UTF_8))
        }.getOrDefault(emptyList())
        pending.delete()
        if(uri==null)tripCsvInFlight=false
        else if(TripExportBatch.canExport(drafts))Thread {
            val text="\uFEFF"+TripExportBatch.csv(drafts)
            val ok=runCatching {
                checkNotNull(contentResolver.openOutputStream(uri,"wt")).use { it.write(text.toByteArray(Charsets.UTF_8)) }
            }.isSuccess
            runOnUiThread {
                tripCsvInFlight=false
                val storage=getSharedPreferences("trip_export_local_v1",Context.MODE_PRIVATE)
                val message=when {
                    !ok -> "CSV 保存失败，可从暂存列表重试"
                    !TripExportBatch.removeExported(storage,drafts) -> "CSV 已导出，但未能移除暂存记录"
                    else -> "CSV 已导出"
                }
                notify?.invoke()
                Toast.makeText(this,message,Toast.LENGTH_SHORT).show()
            }
        }.start()
        else {
            tripCsvInFlight=false
            Toast.makeText(this,"CSV 已失效，可从暂存列表重试",Toast.LENGTH_SHORT).show()
        }
    }
    internal fun saveTripCsvDocument(drafts:List<TripExportBatch.Draft>,onQueueChanged:()->Unit) {
        if(tripCsvInFlight || !TripExportBatch.canExport(drafts))return
        val file=pendingTripCsv()
        tripCsvInFlight=true
        onTripCsvQueueChanged=onQueueChanged
        runCatching {
            file.writeText(TripExportBatch.encode(drafts),Charsets.UTF_8)
            val stamp=java.text.SimpleDateFormat("yyyyMMdd-HHmmss",java.util.Locale.ROOT).format(java.util.Date())
            tripCsvDestination.launch("交联面条站-$stamp.csv")
        }.onFailure {
            file.delete()
            tripCsvInFlight=false
            onTripCsvQueueChanged=null
            Toast.makeText(this,"无法打开 CSV 保存窗口",Toast.LENGTH_SHORT).show()
        }
    }
    private lateinit var engine: SearchEngine
    private val manufacturerNames by lazy {
        runCatching { assets.open("card-manufacturers.tsv").bufferedReader(Charsets.UTF_8).use { CardManufacturers.table(it.lineSequence()) } }
            .getOrDefault(emptyMap())
    }
    private var nfcReader: NfcReader? = null
    private var nfcAdapter: NfcAdapter? = null
    private var nfcDialog: NfcDialog? = null
    private var detailMatches = emptyList<SearchEngine.C>()
    private var currentSession = CardSession() // 一次读卡的完整数据（交联、住建部、岭南通、八达通），各页面共用
    private val nfcUiHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var nfcTimeout: Runnable? = null
    private var devMode = false

    private lateinit var homeView: HomeView
    private lateinit var resultView: ResultView
    private lateinit var aboutPage: ScrollView
    private lateinit var detailPage: ScrollView
    private lateinit var aboutPageContent: LinearLayout
    private lateinit var container: FrameLayout
    private val pageStack = java.util.ArrayDeque<Int>()   // 页面导航栈（逐级返回用）
    private var currentPage = 0
    // Leave the launcher preview to Android when there is no in-app destination.
    private var backPreviewPage: View? = null
    private var backCurrentPage: View? = null
    private var backNfcPreview: NfcDialog? = null
    private val pageBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackStarted(backEvent: BackEventCompat) {
            resetBackPreview()
            val overlay = nfcDialog?.takeIf { it.isShowing }
            if (overlay != null) backNfcPreview = overlay
            else if (currentPage != 0) {
                backCurrentPage = viewForPage(currentPage)
                backPreviewPage = viewForPage(pageStack.peek() ?: 0)?.also {
                    it.visibility = View.VISIBLE
                    // Keep the destination behind the current page even when returning from About.
                    backCurrentPage?.translationZ = Ui.dp(1f).toFloat()
                }
            }
            handleOnBackProgressed(backEvent)
        }
        override fun handleOnBackProgressed(backEvent: BackEventCompat) {
            val progress = backEvent.progress.coerceIn(0f, 1f)
            val edge = if (backEvent.swipeEdge == BackEventCompat.EDGE_RIGHT) -1f else 1f
            backNfcPreview?.previewBack(progress, edge)
            backCurrentPage?.apply {
                translationX = width * .32f * progress * edge
                alpha = 1f - .38f * progress
                scaleX = 1f - .06f * progress
                scaleY = scaleX
            }
        }
        override fun handleOnBackCancelled() = resetBackPreview()
        override fun handleOnBackPressed() {
            resetBackPreview()
            val overlay = nfcDialog?.takeIf { it.isShowing }
            if (overlay != null) overlay.dismiss()
            else if (currentPage != 0) goBackOnePage()
        }
    }

    private fun viewForPage(page: Int): View? = when (page) {
        0 -> homeView.root
        1 -> resultView.root
        3 -> detailPage
        4 -> aboutPage
        else -> null
    }

    private fun resetBackPreview() {
        backNfcPreview?.previewBack(0f, 1f)
        backNfcPreview = null
        backCurrentPage?.apply {
            translationX = 0f
            translationZ = 0f
            alpha = 1f
            scaleX = 1f
            scaleY = 1f
        }
        backCurrentPage = null
        backPreviewPage?.visibility = View.GONE
        backPreviewPage = null
    }

    private fun refreshBackCallback() {
        pageBackCallback.isEnabled = currentPage != 0 || nfcDialog?.isShowing == true
    }
    private var pagesContent: com.google.gson.JsonObject? = null

    private var currentResults: List<SearchEngine.C> = emptyList()
    @Volatile private var scanEpoch = 0L
    @Volatile private var nfcForeground = false
    private var idleNfcArmed = false
    private var nfcWatcherRegistered = false
    private val nfcWatcher = object: android.content.BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!nfcForeground || intent.action!=NfcAdapter.ACTION_ADAPTER_STATE_CHANGED) return
            if (nfcAdapter?.isEnabled == true) {
                startIdleNfc()
            } else {
                val wasReading=scanning
                idleNfcArmed=false
                endScan(restoreIdle=false)
                if(wasReading) nfcDialog?.showError("打开 NFC 后可点击重新读取","NFC 已关闭")
            }
        }
    }
    private var updateRequested = false
    private var updateChecking = false
    private var manualUpdateRequested = false
    private var pendingUpdate: AppUpdate.Offer? = null
    private var updateDialog: AlertDialog? = null
    private val updateInstaller = UpdateInstaller(this)

    @Suppress("DEPRECATION")
    private fun installedUpdateIdentity(): AppUpdate.Installed? {
        val modern = android.os.Build.VERSION.SDK_INT >= 28
        val flags = if (modern) android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES
            else android.content.pm.PackageManager.GET_SIGNATURES
        val info = packageManager.getPackageInfo(packageName, flags)
        val signers = if (modern) info.signingInfo?.apkContentsSigners else info.signatures
        val current = signers?.singleOrNull() ?: return null
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(current.toByteArray()).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return AppUpdate.Installed(
            BuildConfig.UPDATE_CHANNEL, packageName, androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(info), digest,
            android.os.Build.VERSION.SDK_INT, android.os.Build.SUPPORTED_ABIS.toList()
        )
    }

    private fun checkForUpdateOnStartup() {
        if (updateRequested || !PrivacyStore.isAgreed(this) || BuildConfig.UPDATE_MANIFEST_URL.isBlank()) return
        updateRequested = true
        checkForUpdate(manual = false)
    }

    private fun checkForUpdate(manual: Boolean) {
        if (!PrivacyStore.isAgreed(this) || BuildConfig.UPDATE_MANIFEST_URL.isBlank()) return
        if (manual) {
            manualUpdateRequested = true
            Toast.makeText(this, "正在检查更新…", Toast.LENGTH_SHORT).show()
        }
        if (updateChecking) return
        updateChecking = true
        val hosts = BuildConfig.UPDATE_DOWNLOAD_HOSTS.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        Thread({
            val installed = runCatching { installedUpdateIdentity() }.getOrNull()
            val result = installed?.let { AppUpdate.checkForNewVersion(BuildConfig.UPDATE_MANIFEST_URL, hosts, it) }
            runOnUiThread {
                updateChecking = false
                val requestedByUser = manualUpdateRequested
                manualUpdateRequested = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                val offer = result?.offer
                if (offer != null) {
                    pendingUpdate = offer
                    showPendingUpdate()
                } else if (result?.upToDate == true) {
                    Toast.makeText(this, "当前已是最新版本", Toast.LENGTH_SHORT).show()
                } else if (requestedByUser) {
                    Toast.makeText(this, "未能检查更新，请稍后重试", Toast.LENGTH_LONG).show()
                }
            }
        }, "JiaolianUpdateCheck").start()
    }

    private fun showPendingUpdate() {
        val offer = pendingUpdate ?: return
        if (!nfcForeground || isFinishing || isDestroyed || nfcDialog?.isShowing == true ||
            updateDialog?.isShowing == true || !PrivacyStore.isAgreed(this)) return
        pendingUpdate = null
        val isTest = BuildConfig.UPDATE_CHANNEL == "test"
        updateDialog = UpdatePrompt.create(this, offer, BuildConfig.VERSION_NAME, isTest,
            onDownload = {
                val native = offer.nativeDownload
                if (!isTest) {
                    val installed = runCatching { installedUpdateIdentity() }.getOrNull()
                    if (native == null || installed == null) {
                        Toast.makeText(this, "无法核验更新信息，请重新检查更新", Toast.LENGTH_LONG).show()
                    } else {
                        UpdateTransferPrompt.show(
                            this, installed, native.versionCode, native.url,
                            { host -> host == native.url.host || CnbTestUpdate.canRedirectTo(host) },
                            null, native.sha256, onAuthRejected = {}, onRetryAuth = {},
                            onVerified = updateInstaller::review
                        )
                    }
                } else if (native != null) {
                    startCnbTransfer(offer, native)
                } else if (!UpdatePrompt.openDownload(this, offer.download)) {
                    pendingUpdate = offer
                    Toast.makeText(this, "无法打开下载页，请安装可用的浏览器后重试", Toast.LENGTH_SHORT).show()
                }
            },
            onDismiss = { dialog -> if (updateDialog === dialog) updateDialog = null }
        ).also { it.show() }
    }

    private fun startCnbTransfer(offer: AppUpdate.Offer, native: CnbTestUpdate.Download, forcePrompt: Boolean = false) {
        val installed = runCatching { installedUpdateIdentity() }.getOrNull() ?: return
        fun download(token: String, remember: Boolean, fromStorage: Boolean) {
            UpdateTransferPrompt.show(
                this, installed, native.versionCode, native.url, CnbTestUpdate::canRedirectTo,
                "Bearer $token", native.sha256,
                onAuthRejected = {
                    if (fromStorage) CnbUpdateTokenStore.clearIfMatches(this, token)
                },
                onRetryAuth = {
                    startCnbTransfer(offer, native, forcePrompt = true)
                }
            ) { file ->
                val saved = fromStorage || (remember && CnbUpdateTokenStore.remember(this, token))
                if (remember && !saved) {
                    Toast.makeText(this, "本机未能保存授权；下次下载需要重新输入", Toast.LENGTH_LONG).show()
                }
                updateInstaller.review(file)
            }
        }
        val saved = if (forcePrompt) null else CnbUpdateTokenStore.read(this)
        if (saved != null) {
            download(saved, remember = false, fromStorage = true)
        } else {
            CnbTestUpdate.askForToken(this, onWeb = {
                if (!UpdatePrompt.openDownload(this, offer.download)) {
                    Toast.makeText(this, "无法打开 CNB 下载页", Toast.LENGTH_SHORT).show()
                }
            }) { token, remember -> download(token, remember, fromStorage = false) }
        }
    }

    private var scanning = false
    private var scannedRows: List<SearchEngine.C>? = null

    override fun onSaveInstanceState(outState:Bundle) {
        pendingTripScreenshot?.name?.let { outState.putString("pendingTripScreenshot",it) }
        super.onSaveInstanceState(outState)
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        pendingTripScreenshot=savedInstanceState?.getString("pendingTripScreenshot")
            ?.takeIf { it.startsWith("交联指南-卡内记录-") && it.endsWith(".png") && !it.contains('/') }
            ?.let { java.io.File(java.io.File(cacheDir,"trip-screenshots"),it) }
        // 全局崩溃捕获：任何线程崩溃都显示红字错误页（点击后崩溃也能抓到）
        Thread.setDefaultUncaughtExceptionHandler { _, e ->
            android.util.Log.e("JIAOLIAN_CRASH", "崩溃", e)
            try {
                val msg = "${e.javaClass.simpleName}: ${e.message}\n\n" +
                    e.stackTrace.take(12).joinToString("\n") { "  ${it.fileName}:${it.lineNumber} ${it.methodName}" }
                val intent = android.content.Intent(this, CrashActivity::class.java)
                intent.putExtra("msg", msg)
                intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(intent)
            } catch (_: Throwable) {}
            android.os.Process.killProcess(android.os.Process.myPid())
        }
        try {
            onCreateReal(savedInstanceState)
        } catch (e: Throwable) {
            showCrashPage(e)
        }
    }

    private fun showCrashPage(e: Throwable) {
        val msg = "${e.javaClass.simpleName}: ${e.message}\n\n" +
            e.stackTrace.take(12).joinToString("\n") { "  ${it.fileName}:${it.lineNumber} ${it.methodName}" }
        setContentView(InnerUi.errorPage(this,msg))
    }

    private fun onCreateReal(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        supportActionBar?.hide()
        DataStore.load(this)
        pagesContent = try { com.google.gson.JsonParser.parseString(DataStore.assetText("pages-content.json")).asJsonObject } catch (e: Exception) { null }
        engine = SearchEngine()
        Ui.init(this)
        WindowCompat.setDecorFitsSystemWindows(window,false)
        Ui.statusBarHeight=0 // 状态栏由根部的安全区域统一占位
        nfcReader = NfcReader()
        nfcAdapter = NfcAdapter.getDefaultAdapter(this)

        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Ui.BG))
        container = FrameLayout(this).apply { setBackgroundColor(Ui.BG) }
        val pages=FrameLayout(this)
        container.addView(pages,matchParams())
        statusFill=View(this)
        container.addView(statusFill,FrameLayout.LayoutParams(-1,0,Gravity.TOP))
        ViewCompat.setOnApplyWindowInsetsListener(container) { _,insets ->
            val safe=insets.getInsets(WindowInsetsCompat.Type.systemBars() or
                WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            pages.setPadding(safe.left,safe.top,safe.right,safe.bottom)
            if(statusFill.layoutParams.height!=safe.top)
                statusFill.layoutParams=FrameLayout.LayoutParams(-1,safe.top,Gravity.TOP)
            insets
        }
        setContentView(container)

        homeView = HomeView(this, engine,
            onSearch = { kw ->
                val o = SearchEngine.SearchOpts(keyword = kw)
                val digits = kw.filterNot { it.isWhitespace() || it == '-' }
                if (Regex("[0-9]{8,}").matches(digits)) showMatches(engine.matchCardNo(digits),"手输号段")
                else { doSearch(o); if(kw!="114514") homeView.addHistory(kw,o) }
            },
            onAreaSearch = { opts ->
                doSearch(opts)
                if (opts.province.isNotBlank()) homeView.addHistory("地区：" + opts.areaName.ifBlank { opts.province }, opts)
            },
            onPay = { pay ->
                val o = SearchEngine.SearchOpts(pays = listOf(pay))
                doSearch(o)
                homeView.addHistory("支付方式：" + SearchEngine.payLabel(pay), o)
            },
            onFilterApply = { cats, pays, mins ->
                val opts = SearchEngine.SearchOpts(cats = cats, pays = pays, mins = mins)
                doSearch(opts)
                val parts = mutableListOf<String>()
                if (cats.isNotEmpty()) parts.add("分类：" + cats.joinToString("/"))
                if (pays.isNotEmpty()) parts.add("支付：" + pays.joinToString("/"))
                if (mins.isNotEmpty()) parts.add("起充：" + mins.joinToString("/") { engine.getMinTiers().toMap()[it] ?: it })
                val label = parts.joinToString(" ")
                homeView.addHistory(label, opts)
            },
            onMenu = { key -> when(key) {
                "testMini" -> tryOpenOwnMini()
                "tripPack" -> TripDialog.show(this,TripHistory(),openPack=true)
                "issueFeedback" -> IssueFeedback.show(this,FeedbackSource.HOME,readLog=FeedbackReadLog.of(currentSession.apduLogs))
                "appLogCurrent" -> showAboutPage("appLog",BuildConfig.VERSION_NAME.removeSuffix("-debug"))
                "dataLogCurrent" -> showAboutPage("dataLog",DataStore.version)
                else -> showAboutPage(key)
            } },
            onNfc = { kw ->
                // 开发者模式口令（同小程序）：978/438/114514
                val requested = kw in setOf("978", "438", "114514")
                if (requested) Toast.makeText(this, when(kw) { "978" -> "您已进入开发者模式"; "438" -> "欢迎您莅临讨事集团"; else -> "你是一个一个一个啊" }, Toast.LENGTH_SHORT).show()
                openNfcDialog(kw)
            },
            onHistory = { opts -> doSearch(opts) }
        )
        pages.addView(homeView.root, matchParams())

        resultView = ResultView(this, engine,
            onQuery = { opts ->
                if (opts.cardnoLabel.isBlank() || opts.cardno.isNotBlank()) scannedRows = null
                resultView.setResults(scannedRows?.let { engine.filterRows(it, opts) } ?: engine.search(opts))
            },
            onDetail = { c -> showDetail(c) },
            onBack = { onBackPressedDispatcher.onBackPressed() }
        )
        pages.addView(resultView.root, matchParams())
        resultView.root.visibility = View.GONE

        aboutPage = buildAboutPage()
        pages.addView(aboutPage, matchParams())
        aboutPage.visibility = View.GONE
        detailPage = ScrollView(this).apply { setBackgroundColor(Ui.BG); isVerticalScrollBarEnabled = false }
        pages.addView(detailPage, matchParams())
        detailPage.visibility = View.GONE

        onBackPressedDispatcher.addCallback(this, pageBackCallback)
        applyBarColors(true)
        // 首次进入弹隐私政策（同小程序 onLoad）
        if (!PrivacyStore.isAgreed(this)) showPrivacyDialog()
    }

    /** 隐私政策弹窗：10秒倒计时、遮罩不可关、同意存本地、不同意退出 */
    private fun showPrivacyDialog() {
        val scroll = ScrollView(this).apply { setBackgroundColor(Color.WHITE) }
        val box = Ui.linear(this, true).apply { setPadding(Ui.rpx(36f), Ui.rpx(36f), Ui.rpx(36f), Ui.rpx(24f)) }
        scroll.addView(box, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        box.addView(Ui.text(this, "隐私政策", 40f, Ui.TEXT, true))
        box.addView(Ui.text(this, "隐私政策版本 ${PrivacyStore.CONTENT_VERSION}", 22f, Ui.MUTED).apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.rpx(8f) } })
        box.addView(Ui.text(this, "欢迎使用「交联指南」。我们重视你的隐私，请在使用前了解以下说明：", 25f, Ui.TEXT2).apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.rpx(20f) } })
        val privacyText = aboutContent("privacy").substringAfter("：\n")
        privacyText.split("\n").filter { it.isNotBlank() }.forEach { line ->
            val heading = Regex("^[一二三四五]、").containsMatchIn(line)
            box.addView(Ui.text(this, line, if (heading) 26f else 23f, if (heading) Ui.TEXT else Ui.TEXT2, heading).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.rpx(if (heading) 16 else 8) }
            })
        }
        val dlg = AlertDialog.Builder(this).setTitle("").setView(scroll)
            .setCancelable(false) // 遮罩不可关，必须明确点按钮
            .create()
        // 用自定义按钮实现倒计时（setButton 后 show 再覆盖文字）
        dlg.setButton(AlertDialog.BUTTON_POSITIVE, "请阅读 10 秒后同意") { _, _ -> }
        dlg.setButton(AlertDialog.BUTTON_NEGATIVE, "不同意并退出") { _, _ -> finish() }
        dlg.setOnShowListener {
            val agreeBtn = dlg.getButton(AlertDialog.BUTTON_POSITIVE)
            var left = 10
            agreeBtn.isEnabled = false
            val timer = android.os.Handler(android.os.Looper.getMainLooper())
            val tick = object : Runnable {
                override fun run() {
                    left--
                    if (left <= 0) { agreeBtn.isEnabled = true; agreeBtn.text = "同意并继续" }
                    else { agreeBtn.text = "请阅读 $left 秒后同意"; timer.postDelayed(this, 1000) }
                }
            }
            timer.postDelayed(tick, 1000)
            agreeBtn.setOnClickListener {
                if (!agreeBtn.isEnabled) return@setOnClickListener
                PrivacyStore.agree(this@MainActivity)
                dlg.dismiss()
                checkForUpdateOnStartup()
            }
        }
        dlg.show()
    }

    private fun matchParams() = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

    private fun showPage(idx: Int, fromNav: Boolean = true) {
        if (fromNav && idx != currentPage) {
            pageStack.push(currentPage)
        }
        resetBackPreview()
        currentPage = idx
        refreshBackCallback()
        homeView.root.visibility = if (idx == 0) View.VISIBLE else View.GONE
        resultView.root.visibility = if (idx == 1) View.VISIBLE else View.GONE
        detailPage.visibility = if (idx == 3) View.VISIBLE else View.GONE
        aboutPage.visibility = if (idx == 4) View.VISIBLE else View.GONE
        // 按页面切换状态栏/导航栏颜色：首页蓝色匹配hero，其他页白色匹配内容
        applyBarColors(idx == 0)
        addBackButtons()
    }

    private lateinit var statusFill:View
    private fun applyBarColors(isHome:Boolean, dimmed:Boolean=false) {
        val sdk=android.os.Build.VERSION.SDK_INT
        val darkIcons=!isHome && sdk>=23
        val top=when { isHome -> Ui.HERO_BLUE; currentPage==3 -> Ui.BG; else -> Ui.WHITE }
        statusFill.setBackgroundColor(if(!isHome && sdk<23) Color.DKGRAY else top)
        window.statusBarColor=Color.TRANSPARENT
        window.navigationBarColor=if(sdk<26) Color.DKGRAY else Color.TRANSPARENT
        if(sdk>=28) window.navigationBarDividerColor=Color.TRANSPARENT
        if(sdk>=29) {
            window.isNavigationBarContrastEnforced=false
            window.isStatusBarContrastEnforced=false
        }
        WindowCompat.getInsetsController(window,window.decorView).apply {
            isAppearanceLightStatusBars=darkIcons && !dimmed
            isAppearanceLightNavigationBars=sdk>=26 && !dimmed
        }
    }
    private fun applyBarColorsDimmed()=applyBarColors(currentPage==0,true)

    /** 给结果页/NFC页/关于页顶部加「← 返回」（幂等） */
    private fun addBackButtons() {
        fun addBack(parent: ViewGroup, tag: String) {
            if (parent.getChildAt(0)?.getTag(0x7F000001) == tag) return
            val back = TextView(this).apply {
                text = "‹ 返回"; textSize = 15f; minHeight = Ui.dp(44f); gravity = Gravity.CENTER_VERTICAL; setTextColor(Ui.BLUE)
                setPadding(Ui.rpx(24f), Ui.rpx(16f), Ui.rpx(24f), Ui.rpx(16f))
                setBackgroundColor(Ui.WHITE)
                setTag(0x7F000001, tag)
                setOnClickListener { onBackPressedDispatcher.onBackPressed() }
            }
            parent.addView(back, 0, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        // resultView 已有自定义标题栏（含返回），不再加"← 返回"
        (aboutPage.getChildAt(0) as? ViewGroup)?.let { addBack(it, "back_about") }
    }

    private fun goBackOnePage() {
        if (currentPage == 1) {
            scannedRows = null
            currentResults = emptyList()
            resultView.setQuery(SearchEngine.SearchOpts(),false)
            resultView.setResults(emptyList())
        }
        val prev = if (pageStack.isNotEmpty()) pageStack.pop() else 0
        showPage(prev, fromNav = false)
    }

    private fun doSearch(opts: SearchEngine.SearchOpts) {
        homeView.hideHistory()
        scannedRows = null
        currentResults = engine.search(opts)
        resultView.setQuery(opts, triggerQuery = false)   // 同步筛选条件，避免重复查询
        resultView.setResults(currentResults)
        showPage(1)
    }

    private fun showDetail(c: SearchEngine.C) {
        detailPage.removeAllViews()
        val page = Ui.linear(this, true).apply { setPadding(Ui.rpx(24f), Ui.statusBarHeight + Ui.rpx(24f), Ui.rpx(24f), Ui.rpx(60f)) }
        // 详情页标题栏：← 返回 + 城市名（对齐小程序导航栏）
        val bar = Ui.linear(this, false).apply {
            background = Ui.rounded(Ui.WHITE,20f)
            minimumHeight = Ui.dp(46f)
            layoutParams = LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=Ui.rpx(20) }
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.rpx(16f), Ui.rpx(10f), Ui.rpx(16f), Ui.rpx(10f))
        }
        bar.addView(Ui.text(this, "‹ 返回", 28f, Ui.BLUE).apply { minHeight=Ui.dp(44f);gravity=Gravity.CENTER_VERTICAL;setOnClickListener { onBackPressedDispatcher.onBackPressed() } })
        val title = Ui.text(this, c.city.ifBlank { c.province }.ifBlank { "渠道详情" }, 28f, Color.parseColor("#202124"), true).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f); gravity = Gravity.CENTER
        }
        bar.addView(title)
        bar.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(Ui.rpx(80f), 1) })
        page.addView(bar)
        val cat = c.category
        val displayCat = engine.categoryOf(c)

        // detail-head：135°渐变卡片（省白边胶囊+城市同行、最低充值一行），对齐小程序
        val head = Ui.linear(this, true).apply {
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor("#1a73e8"), Color.parseColor("#3f8ef7"))
            ).apply { cornerRadius = Ui.rpx(20f).toFloat() }
            setPadding(Ui.rpx(32f), Ui.rpx(36f), Ui.rpx(32f), Ui.rpx(36f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = Ui.rpx(24f) }
        }
        val locRow = Ui.linear(this, false).apply { gravity = Gravity.CENTER_VERTICAL }
        locRow.addView(Ui.text(this, c.province, 22f, Ui.WHITE).apply {
            background = Ui.rounded(Color.TRANSPARENT, 8f, 1, Color.parseColor("#80FFFFFF"))
            setPadding(Ui.rpx(16f), Ui.rpx(6f), Ui.rpx(16f), Ui.rpx(6f))
            Ui.margins(this, 0, 0, Ui.rpx(16f), 0)
        })
        locRow.addView(Ui.text(this, c.city, 40f, Ui.WHITE, true))
        head.addView(locRow)
        val minRow = Ui.linear(this, false).apply { gravity = Gravity.BOTTOM; layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.rpx(26f) } }
        minRow.addView(Ui.text(this, "最低充值", 24f, Ui.WHITE).apply { alpha = 0.85f; Ui.margins(this, 0, 0, Ui.rpx(16f), 0) })
        minRow.addView(Ui.text(this, c.min, 46f, Ui.WHITE, true))
        if (c.min.toDoubleOrNull() != null) minRow.addView(Ui.text(this, "元", 24f, Ui.WHITE).apply { alpha = 0.85f; Ui.margins(this, Ui.rpx(6f), 0, 0, 0) })
        head.addView(minRow)
        page.addView(head)

        // 通用卡片工厂
        fun card(): LinearLayout = Ui.linear(this, true).apply {
            background = Ui.rounded(Color.WHITE, 20f)
            elevation = 2f
            setPadding(Ui.rpx(30f), Ui.rpx(28f), Ui.rpx(30f), Ui.rpx(28f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = Ui.rpx(20f) }
        }
        fun fieldLabel(text: String) = Ui.text(this, text, 23f, Color.parseColor("#8a9099")).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = Ui.rpx(14f) }
        }

        // 充值入口卡片
        val appCard = card()
        appCard.addView(fieldLabel("充值入口 / APP"))
        appCard.addView(Ui.text(this, c.app, 32f, Color.parseColor("#202124"), true))
        val catRow = Ui.linear(this, false).apply { gravity = Gravity.CENTER_VERTICAL; layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.rpx(12f) } }
        val catId = when (displayCat) {
            "官方APP" -> resources.getIdentifier("logo_about", "drawable", packageName)
            "其他APP" -> resources.getIdentifier("pay_pay_other", "drawable", packageName)
            "云闪付", "云闪付小程序" -> resources.getIdentifier("pay_pay_union", "drawable", packageName)
            "支付宝", "支付宝小程序" -> resources.getIdentifier("pay_pay_alipay", "drawable", packageName)
            "微信", "微信小程序" -> resources.getIdentifier("pay_pay_wechat", "drawable", packageName)
            else -> 0
        }
        if (catId != 0) catRow.addView(ImageView(this).apply { setImageResource(catId); layoutParams = LinearLayout.LayoutParams(Ui.rpx(36f), Ui.rpx(36f)).apply { setMargins(0,0,Ui.rpx(10f),0) } })
        catRow.addView(Ui.text(this, displayCat, 24f, Color.parseColor("#5f6368")))
        if (!c.placeholder) appCard.addView(catRow)
        // 跳转按钮：所有分类都能跳（APP按包名唤起，微信小程序按链接跳，支付宝/云闪付小程序唤起宿主APP）
        val (jumpLabel, jumpColor, jumpBg) = when (cat) {
            "微信小程序" -> Triple("复制口令或名称并打开微信 ›", "#09bb07", "#e7f6ec")
            "支付宝小程序" -> Triple("跳转支付宝 ›", "#1677ff", "#e8f0fe")
            "云闪付小程序" -> Triple("跳转云闪付 ›", "#E21836", "#fdecec")
            "支付宝" -> Triple("打开支付宝 ›", "#1677ff", "#e8f0fe")
            "云闪付" -> Triple("打开云闪付 ›", "#E21836", "#fdecec")
            "微信" -> Triple("打开微信 ›", "#09bb07", "#e7f6ec")
            else -> Triple("打开APP ›", "#1a73e8", "#e8f0fe")
        }
        if (c.placeholder || c.closed) appCard.addView(fieldLabel(if (c.closed) "暂停服务" else "暂未收录适用渠道"))
        else appCard.addView(Ui.text(this, jumpLabel, 24f, Color.parseColor(jumpColor)).apply {
            background = Ui.rounded(Color.parseColor(jumpBg), 12f)
            setPadding(Ui.rpx(20f), Ui.rpx(10f), Ui.rpx(20f), Ui.rpx(10f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.rpx(16f) }
            setOnClickListener { openAppChannel(c, cat) }
        })
        page.addView(appCard)

        // 支付方式卡片
        val payCard = card()
        payCard.addView(fieldLabel("支持支付方式"))
        val tags = engine.payTags(c)
        if (tags.isEmpty()) {
            payCard.addView(Ui.text(this, "未标注明确支付方式", 26f, Color.parseColor("#9aa0a6")))
        } else {
            val payRow = FlowLayout(this)
            tags.forEach { p ->
                val key = SearchEngine.PAY_KEYS.firstOrNull { SearchEngine.payLabel(it) == p } ?: "other"
                val id = resources.getIdentifier(when(key) { "digital" -> "pay_pay_digital"; "union" -> "pay_pay_union"; "alipay" -> "pay_pay_alipay"; "wechat" -> "pay_pay_wechat"; else -> "pay_pay_other" }, "drawable", packageName)
                val tag = Ui.linear(this, false).apply { gravity = Gravity.CENTER_VERTICAL; background = Ui.rounded(Color.parseColor("#f1f3f5"), 100f); setPadding(Ui.rpx(16f), Ui.rpx(8f), Ui.rpx(16f), Ui.rpx(8f)); layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0,0,Ui.rpx(12f),Ui.rpx(12f)) } }
                if (id != 0) tag.addView(ImageView(this).apply { setImageResource(id); layoutParams = LinearLayout.LayoutParams(Ui.rpx(28f), Ui.rpx(28f)).apply { setMargins(0,0,Ui.rpx(8f),0) } })
                tag.addView(Ui.text(this, p, 24f, Ui.TEXT2))
                payRow.addView(tag)
            }
            payCard.addView(payRow)
        }
        page.addView(payCard)

        // IIN 卡片
        val iinCard = card()
        iinCard.addView(fieldLabel("IIN（号段）"))
        iinCard.addView(Ui.text(this, c.iinRaw.ifBlank { "—" }, 28f, Color.parseColor("#3c4043")).apply {
            typeface = android.graphics.Typeface.MONOSPACE; setLineSpacing(0f, 1.7f)
        })
        page.addView(iinCard)

        // 续期卡片
        val renewCard = card()
        renewCard.addView(fieldLabel("续期情况"))
        val renewText = when (c.renew) { "〇" -> "续期情况见备注 (〇)"; "×" -> "不可续期 (×)"; else -> c.renew.ifBlank { "—" } }
        renewCard.addView(Ui.text(this, renewText, 27f, Color.parseColor("#5f6368")))
        page.addView(renewCard)

        // 备注卡片
        if (c.note.isNotBlank()) {
            val noteCard = card()
            noteCard.addView(fieldLabel("备注说明"))
            // 左黄竖条 + 正文（对齐小程序 note-card）
            val noteRow = Ui.linear(this, false)
            noteRow.addView(View(this).apply {
                setBackgroundColor(Color.parseColor("#f9a825"))
                layoutParams = LinearLayout.LayoutParams(Ui.rpx(6f), ViewGroup.LayoutParams.MATCH_PARENT).apply { setMargins(0, 0, Ui.rpx(16f), 0) }
            })
            noteRow.addView(Ui.text(this, c.note, 26f, Color.parseColor("#5f6368")).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setLineSpacing(0f, 1.5f)
            })
            noteCard.addView(noteRow)
            page.addView(noteCard)
        }

        // 反馈按钮
        val fbWrap = Ui.linear(this, false).apply { gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0, Ui.rpx(32f), 0, Ui.rpx(8f)) } }
        fbWrap.addView(Ui.text(this, "发现信息有误？\n反馈问题", 26f, Ui.BLUE).apply {
            background = Ui.rounded(Ui.LIGHTBLUE, 24f); gravity = Gravity.CENTER
            setPadding(Ui.rpx(44f), Ui.rpx(18f), Ui.rpx(44f), Ui.rpx(18f))
            setOnClickListener { IssueFeedback.show(this@MainActivity,FeedbackSource.RECHARGE_CHANNEL,"渠道：${c.city}\n入口：${c.app}\n支付：${engine.payTags(c).joinToString("、")}\n号段：${c.iinRaw}\n备注：${c.note}\n请补充具体问题：") }
        })
        page.addView(fbWrap)
        // 免责声明
        page.addView(Ui.text(this, "信息来自《交联充值指南》（数据版本 ${DataStore.version}），AOSP适用，截至2026年11月，仅供参考，请以各官方渠道实际信息为准。", 22f, Color.parseColor("#a0a6ad")).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0, Ui.rpx(28f), 0, 0) }
        })

        detailPage.addView(page, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        detailPage.scrollTo(0,0)
        showPage(3)
    }

    /** 统一跳转：所有分类一律先弹窗确认，一个弹窗内根据情况给按钮，Toast只弹一个 */
    private fun openAppChannel(c: SearchEngine.C, cat: String) {
        when (cat) {
            "微信小程序" -> {
                val name = Regex("^\\s*微信\\s*[|/]\\s*").replace(c.app, "").trim()
                confirmJump(c.app, "微信小程序") { jumpMini(name) }
            }
            "支付宝小程序" -> {
                val name = Regex("^\\s*支付宝\\s*\\|\\s*").replace(c.app, "").trim()
                val scheme = DataStore.alipayLinks[name]
                confirmJump(c.app, "支付宝小程序") {
                    if (!scheme.isNullOrBlank()) {
                        val ok = openScheme(scheme, "com.eg.android.AlipayGphone")
                        if (!ok) { launchPackage("com.eg.android.AlipayGphone"); copyAppName(c.app, cat) }
                    } else { launchPackage("com.eg.android.AlipayGphone"); copyAppName(c.app, cat) }
                }
            }
            "云闪付小程序" -> {
                val name = Regex("^\\s*云闪付\\s*\\|\\s*").replace(c.app, "").trim()
                val scheme = DataStore.uniLinks[name]
                confirmJump(c.app, "云闪付小程序") {
                    if (!scheme.isNullOrBlank() && openScheme(scheme, "com.unionpay")) return@confirmJump
                    launchPackage("com.unionpay"); copyAppName(c.app, cat)
                }
            }
            "支付宝", "云闪付", "微信" -> {
                val pkg = when (cat) { "支付宝" -> "com.eg.android.AlipayGphone"; "云闪付" -> "com.unionpay"; else -> "com.tencent.mm" }
                val installed = isInstalled(pkg)
                confirmJump(c.app, cat, installed) { launchPackage(pkg) }
            }
            else -> {
                val appName = appBaseName(c.app)
                val names = listOf(c.app.trim(), c.app.substringBefore('|').trim(), appName).distinct()
                val candidates = (names.mapNotNull { DataStore.sheetPackages[it] } +
                    names.mapNotNull { DataStore.appPackages[it] }).filter { it.isNotBlank() }.distinct()
                val pkg = candidates.firstOrNull { isInstalled(it) } ?: candidates.firstOrNull()
                val installed = !pkg.isNullOrBlank() && isInstalled(pkg)
                confirmJump(c.app, cat, installed) { if (!pkg.isNullOrBlank()) launchPackage(pkg) }
            }
        }
    }

    /** 统一确认弹窗：已安装/可执行→确定+取消；未安装→去下载+复制名称+取消（同一个窗） */
    private fun confirmJump(app: String, cat: String, installed: Boolean = true, action: () -> Unit) {
        val msg = if (cat == "微信小程序") "将复制「$app」的口令或名称，并打开微信供你搜索，是否继续？"
                  else if (installed) "将打开「$app」相关的$cat，是否继续？"
                  else "「$app」未安装或未收录，是否去应用市场搜索？"
        val b = android.app.AlertDialog.Builder(this).setTitle("跳转$cat").setMessage(msg)
        if (installed) {
            b.setPositiveButton("确定") { _, _ -> action() }.setNegativeButton("取消", null)
        } else {
            b.setPositiveButton("去下载") { _, _ ->
                val q = appBaseName(app)
                val uri = "market://search?q=" + java.net.URLEncoder.encode(q, "UTF-8")
                try { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(uri)).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }) }
                catch (e: Exception) { Toast.makeText(this, "没有应用市场", Toast.LENGTH_SHORT).show() }
            }
             .setNeutralButton("复制名称") { _, _ -> copyAppName(app, cat) }
             .setNegativeButton("取消", null)
        }
        b.show()
    }

    /** 打开scheme,成功true */
    private fun openScheme(scheme: String, pkg: String): Boolean {
        return try {
            val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(scheme)).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            intent.setPackage(pkg)
            startActivity(intent); true
        } catch (e: Exception) { false }
    }

    /** 判断是否安装 */
    private fun isInstalled(pkg: String): Boolean = try { packageManager.getPackageInfo(pkg, 0); true } catch (e: Exception) { false }

    /** 未安装时弹窗询问：去下载 / 复制名称 / 取消 */
    private fun askUninstalled(name: String, pkg: String?, app: String, cat: String) {
        val items = arrayOf("去下载", "复制名称")
        android.app.AlertDialog.Builder(this)
            .setTitle("未安装 $name")
            .setMessage(if (pkg != null) "该APP未安装，是否前往应用市场下载？" else "未收录该APP的包名，是否去应用市场搜索？")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> {
                        val uri = if (pkg != null) "market://details?id=$pkg"
                                  else "market://search?q=" + java.net.URLEncoder.encode(name, "UTF-8")
                        try {
                            val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(uri)).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                            startActivity(intent)
                        } catch (e: Exception) { Toast.makeText(this, "没有应用市场", Toast.LENGTH_SHORT).show() }
                    }
                    1 -> { copyAppName(app, cat) }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /** 按包名唤起APP，true=成功（直接startActivity，避免包可见性查询限制） */
    private fun launchPackage(pkg: String, showFail: Boolean = false): Boolean {
        try {
            var intent = packageManager.getLaunchIntentForPackage(pkg)
            if (intent == null) {
                // 直接用显式 Component 唤起（即使 getLaunchIntentForPackage 受限）
                intent = Intent(Intent.ACTION_MAIN).apply {
                    `package` = pkg
                    addCategory(Intent.CATEGORY_LAUNCHER)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
            return true
        } catch (e: Exception) {
            if (showFail) Toast.makeText(this, "未安装或无法打开：$pkg", Toast.LENGTH_LONG).show()
            return false
        }
    }

    /** 入口基础名（去前缀/竖线后段/横线后段），与 copyAppName 一致 */
    private fun appBaseName(app: String): String {
        var name = app.trim()
        val miniPrefix = Regex("^\\s*(微信|支付宝|云闪付)\\s*\\|\\s*").find(name)
        name = if (miniPrefix != null) name.substring(miniPrefix.range.last + 1)
               else { val bar = name.indexOf('|'); if (bar >= 0) name.substring(0, bar) else name }
        val dash = name.indexOf('-')
        if (dash >= 0) name = name.substring(0, dash)
        return name.trim()
    }

    /** 微信小程序跳转：有链接则用应用市场/浏览器打开，无链接复制名称 */
    private fun jumpMini(appName: String) {
        // 个人主体小程序无法从外部scheme直开（会显示"当前页面无法访问"）
        // 统一改为：复制口令/名称 + 打开微信 + 搜索框粘贴
        val link = DataStore.miniLinks[appName]
        val toCopy = if (!link.isNullOrBlank() && link.startsWith("#小程序://")) link
                     else { // appid型：按既定规则去前缀+去-NFC充值后缀
                             var n = appName.trim()
                             val dash = n.indexOf('-'); if (dash >= 0) n = n.substring(0, dash)
                             n.trim().ifBlank { appName } }
        copyText(toCopy)
        Toast.makeText(this, "已复制，请在微信顶部搜索框粘贴搜索", Toast.LENGTH_LONG).show()
        launchPackage("com.tencent.mm")
    }

    /** 一键复制入口名称（同小程序 onCopyApp 规则） */
    private fun copyAppName(app: String, cat: String) {
        var name = app.trim()
        val miniPrefix = Regex("^\\s*(微信|支付宝|云闪付)\\s*\\|\\s*").find(name)
        name = if (miniPrefix != null) name.substring(miniPrefix.range.last + 1)
               else { val bar = name.indexOf('|'); if (bar >= 0) name.substring(0, bar) else name }
        val dash = name.indexOf('-')
        if (dash >= 0) name = name.substring(0, dash)
        name = name.trim()
        copyText(name.ifBlank { app }, silent = true)
        val tip = when (cat) { "支付宝小程序" -> "名称已复制，请到支付宝搜索"; "云闪付小程序" -> "名称已复制，请到云闪付搜索"; else -> "入口名称已复制" }
        Toast.makeText(this, tip, Toast.LENGTH_SHORT).show()
    }

    private fun copyText(s: String, silent: Boolean = false) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("交联指南", s))
        if (!silent) Toast.makeText(this, "已复制", Toast.LENGTH_SHORT).show()
    }

    private fun buildAboutPage(): ScrollView {
        val scroll = ScrollView(this).apply { setBackgroundColor(Ui.BG); isVerticalScrollBarEnabled = false }
        aboutPageContent = Ui.linear(this, true).apply { setPadding(0, Ui.statusBarHeight, 0, Ui.rpx(24f)) }
        scroll.addView(aboutPageContent, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return scroll
    }

    /** 渲染静态页（按小程序 about-hero + section-card 结构） */
    private fun renderStaticPage(key: String, target:String?=null) {
        fun focusLog(view:View,version:String) {
            if(target.isNullOrBlank() || target.removePrefix("v")!=version.removePrefix("v"))return
            view.setBackgroundColor(Color.parseColor("#DAECFF"))
            view.post {
                if(view.isAttachedToWindow) {
                    val bounds=android.graphics.Rect()
                    view.getDrawingRect(bounds)
                    aboutPage.offsetDescendantRectToMyCoords(view,bounds)
                    aboutPage.scrollTo(0,(bounds.top-Ui.statusBarHeight-Ui.rpx(20)).coerceAtLeast(0))
                    view.postDelayed({view.background=null},2200)
                }
            }
        }
        aboutPageContent.removeAllViews()
        // about-hero：logo + 标题 + 版本
        val hero = Ui.linear(this, true).apply {
            background = Ui.rounded(Color.WHITE, 20f)
            setPadding(Ui.rpx(32f), Ui.rpx(36f), Ui.rpx(32f), Ui.rpx(36f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = Ui.rpx(20f) }
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val logoId = resources.getIdentifier("logo_about", "drawable", packageName)
        if (logoId != 0) hero.addView(ImageView(this).apply { setImageResource(logoId); layoutParams = LinearLayout.LayoutParams(Ui.rpx(120f), Ui.rpx(120f)) })
        hero.addView(Ui.text(this, "交联指南", 40f, Ui.TEXT, true).apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.rpx(16f) } })
        hero.addView(Ui.text(this, "数据版本 ${DataStore.version} · APP版本 ${packageManager.getPackageInfo(packageName,0).versionName}", 24f, Ui.MUTED).apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.rpx(12f) } })
        hero.addView(Ui.text(this, "AOSP适用，截至2026年11月 · 本地数据", 24f, Ui.MUTED).apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.rpx(6f) } })
        if (key == "privacy") hero.addView(Ui.text(this, "隐私政策版本 ${PrivacyStore.CONTENT_VERSION}", 24f, Ui.MUTED).apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.rpx(6f) } })
        hero.layoutParams = (hero.layoutParams as LinearLayout.LayoutParams).apply {
            setMargins(Ui.rpx(24), Ui.rpx(20), Ui.rpx(24), Ui.rpx(20))
        }
        aboutPageContent.addView(hero)

        // section-card：内容
        val card = Ui.linear(this, true).apply {
            background = Ui.rounded(Color.WHITE, 20f)
            setPadding(Ui.rpx(30f), Ui.rpx(28f), Ui.rpx(30f), Ui.rpx(28f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = Ui.rpx(20f) }
        }
        val titles = mapOf("feature" to "功能介绍", "about" to "关于", "thanks" to "特别鸣谢", "notice" to "使用须知", "privacy" to "隐私政策", "appLog" to "APP 更新日志", "dataLog" to "数据更新日志")
        card.addView(Ui.text(this, titles[key] ?: "交联指南", 30f, Ui.TEXT, true).apply { setPadding(0,0,0,Ui.rpx(20)) })
        if (key == "dataLog") {
            pagesContent?.getAsJsonArray("dataVersions")?.forEach { element ->
                val version = element.asJsonObject
                val name = version.get("version").asString
                val lines = version.getAsJsonArray("lines").joinToString("\n") { it.asString }
                val body = Ui.text(this, lines,25f,Ui.TEXT2).apply { visibility = View.GONE }
                card.addView(Ui.text(this, name + " ▾",27f,Ui.BLUE,true).apply {
                    setPadding(0,Ui.rpx(18),0,Ui.rpx(18))
                    setOnClickListener {
                        val show = body.visibility != View.VISIBLE
                        body.visibility = if (show) View.VISIBLE else View.GONE
                        text = name + (if(show) " ▴" else " ▾")
                    }
                    if(!target.isNullOrBlank() && name.removePrefix("v")==target.removePrefix("v")){
                        body.visibility=View.VISIBLE
                        text=name+" ▴"
                        focusLog(this,name)
                    }
                })
                card.addView(body)
            }
        }
        val content = (if (key == "dataLog") "" else aboutContent(key)).split("\n").filter { it.isNotBlank() }
        content.forEach { line ->
            val isHeading = key == "privacy" && Regex("^[一二三四五]、").containsMatchIn(line)
            card.addView(Ui.text(this, line, if (isHeading) 27f else 25f, if (isHeading) Ui.TEXT else Color.parseColor("#5f6368"), isHeading).apply {
                if(key=="appLog")focusLog(this,line.removePrefix("· ").takeWhile { it.isDigit() || it in "v." })
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 0, 0, Ui.rpx(if (isHeading) 14 else 10)) }
            })
        }
        // 隐私政策当前状态行（对齐小程序）
        if (key == "privacy") {
            val agreed = PrivacyStore.isAgreed(this)
            card.addView(Ui.text(this, if (agreed) "当前状态：已同意当前版本隐私政策" else "当前状态：未同意（下次进入首页将重新提示）", 23f, Color.parseColor("#5f6368")).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.rpx(16f) }
            })
        }
        if (key == "about" && BuildConfig.UPDATE_MANIFEST_URL.isNotBlank()) {
            card.addView(InnerUi.action(this,primary=true).apply {
                text = "检查更新"
                setOnClickListener { checkForUpdate(manual = true) }
            })
        }
        if (key == "about" && BuildConfig.UPDATE_CHANNEL == "test" && BuildConfig.UPDATE_MANIFEST_URL.isNotBlank()) {
            if (CnbUpdateTokenStore.supported()) card.addView(InnerUi.action(this,danger=true).apply {
                text = "清除下载授权"
                setOnClickListener {
                    AlertDialog.Builder(this@MainActivity).setTitle("清除本机下载授权？")
                        .setMessage("下次下载时需要重新输入。这不会注销 CNB 账号或吊销其他设备的令牌。")
                        .setNegativeButton("取消", null).setPositiveButton("清除") { _, _ ->
                            CnbUpdateTokenStore.clear(this@MainActivity)
                            Toast.makeText(this@MainActivity, "已清除下载授权", Toast.LENGTH_SHORT).show()
                        }.show()
                }
            })
        }
        if (key == "privacy" && BuildConfig.UPDATE_CHANNEL == "test") {
            card.addView(Ui.text(this, "测试版补充：你主动选择在 App 内下载并输入只读令牌时，令牌只发送到 CNB 授权接口。你可以选择由 Android 加密保存在本机供后续下载使用，也可在「关于」里清除。安装由 Android 确认。", 25f, Ui.TEXT2))
        }
        card.layoutParams = (card.layoutParams as LinearLayout.LayoutParams).apply {
            setMargins(Ui.rpx(24), 0, Ui.rpx(24), Ui.rpx(20))
        }
        aboutPageContent.addView(card)
        if (key == "privacy" && PrivacyStore.isAgreed(this)) {
            aboutPageContent.addView(Ui.text(this, "撤销同意并退出", 26f, Ui.RED).apply {
                background = Ui.rounded(Color.WHITE, 20f); gravity = Gravity.CENTER
                setPadding(Ui.rpx(30f), Ui.rpx(20f), Ui.rpx(30f), Ui.rpx(20f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = Ui.rpx(20f) }
                setOnClickListener {
                    AlertDialog.Builder(this@MainActivity).setTitle("撤销同意并退出？")
                        .setMessage("下次打开时需要重新阅读并同意隐私政策。")
                        .setNegativeButton("取消", null).setPositiveButton("撤销并退出") { _, _ ->
                            CnbUpdateTokenStore.clear(this@MainActivity); PrivacyStore.revoke(this@MainActivity); finish()
                        }.show()
                }
            })
        }
        aboutPageContent.addView(Ui.text(this, "数据仅供参考 · 欢迎反馈错漏", 21f, Ui.HINT).apply { gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.rpx(16f) } })
    }

    /** 微信小程序测试入口：弹窗确认→复制口令→搜索框粘贴→打开微信 */
    private fun tryOpenOwnMini() {
        val passwd = "#小程序://交联指南/I4CYWhbBJKzzqBF"
        android.app.AlertDialog.Builder(this)
            .setTitle("微信小程序")
            .setMessage("将复制交联指南小程序口令并打开微信。请在微信顶部搜索框粘贴搜索，点开小程序进入首页。")
            .setPositiveButton("确定") { _, _ ->
                copyText(passwd)
                Toast.makeText(this, "口令已复制，请在微信顶部搜索框粘贴搜索", Toast.LENGTH_LONG).show()
                launchPackage("com.tencent.mm")
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showAboutPage(key: String?, target:String?=null) {
        homeView.hideHistory()
        renderStaticPage(key ?: "about",target)
        aboutPage.scrollTo(0,0)
        showPage(4)
    }

    private fun aboutContent(key: String): String = when (key) {
        "about" -> "本APP依据《交联充值指南》表格制作，收录全国 ${DataStore.statsChannels} 条交通一卡通充值渠道，覆盖 ${DataStore.statsProvinces} 个省级行政区划。支持按行政区划、卡名、APP、号段、支付方式及起充金额快速检索，方便查找可用的充值入口。如发现信息有误或缺少新渠道，可在查询结果页或详情页打开「反馈问题」填写、预览并确认提交。"
        "feature" -> "「交联指南」是一款交通一卡通充值渠道信息查询工具，帮助你快速找到所在城市交通卡的可用充值入口。主要功能包括：\n1. 关键词搜索：支持按行政区划、卡名、APP名称、卡片号段（IIN）检索充值渠道；\n2. 按行政区划查找：依据民政部现行县级以上行政区划，通过省/地市/区县三级下拉联动选择行政区划，自动匹配当地可用充值渠道；\n3. 支付方式筛选：可按数字人民币、银联/云闪付、支付宝、微信及其他渠道筛选；\n4. 起充金额筛选：按表格原始起充金额值多选查找，可与行政区划、支付方式等条件叠加；\n5. 渠道分类筛选：按充值入口分为官方APP、其他APP、云闪付、云闪付小程序、支付宝、支付宝小程序、微信、微信小程序 八类，可多选；\n6. NFC 读卡：点击首页 NFC 按钮贴卡读取交通联合卡卡号与有效期，先用应用特征识别卡名，无法确定再用细分号段匹配渠道，并识别国际/双算法、单双标、双应用/电子钱包、人社卡、银行联名卡及八达通等卡种；\n7. 渠道详情与信息反馈：展示充值入口、支付方式、号段、续期情况及备注；发现信息有误可通过「反馈问题」预览并确认提交至公开的 CNB Issue。\n渠道信息内置在APP中，查询与读卡无需联网。配置更新地址后，启动时会联网检查更新；不涉及在线充值、支付、交易。"
        "notice" -> "· 未标明入口的渠道可直接贴卡唤起\n· 部分渠道可能存在无法充值或仅限部分卡片的情况\n· 表内信息仅供参考，请以各官方渠道实际信息为准\n· 数据来源：交联充值指南（数据版本 ${DataStore.version}）by 广野专线\n· 行政区划：民政部国家地名信息库 2025 年末县级以上区划代码(CC0)，另加 2026 年新增草湖市、岑岭县\n续期标记说明\n〇 续期情况见备注\n× 不可续期\n数字 可续期年数，如 5 表示续期 5 年"
        "privacy" -> "欢迎使用「交联指南」。我们重视你的隐私，请了解以下说明：\n一、不收集个人信息\n本APP不申请位置、通讯录、相册、摄像头、麦克风等权限，不收集、不上传个人信息，无注册登录功能，不含第三方统计与广告 SDK。\n二、用户数据仅本地保存\n所有用户数据均仅保存在你的设备本地，不会上传至任何服务器。包括：\n· NFC 读卡：仅在你主动点击后调用设备能力，读取交通联合卡和其他卡应用的信息，默认只读取、不保存、不上传；只有你主动添加到卡包，才会在本机保存当次读取到的卡片信息和交易记录，可在卡包中移除；\n· 搜索历史：普通查询保存在本机，可逐条删除或清空。本版本不将读卡结果或连续 8 位及以上数字的卡号查询写入历史。旧记录可在搜索框中清空。开发者主动复制的读卡日志可能含卡片信息，请妥善保管。\n· 其他筛选与查询操作：均在本机完成。\n三、第三方应用跳转\n你点击入口并确认后，APP 会尝试打开相关应用或应用市场。微信小程序会复制口令或名称再打开微信。无法直达时可能复制名称供你搜索。\n四、渠道数据说明\n查询所需的公开渠道信息内置在APP中，无需联网，整个过程不上传用户输入或个人信息。渠道信息仅供参考，请以各官方渠道公布为准。\n五、应用更新检查\n配置更新地址后，APP 在你同意隐私政策后启动时请求本版本所属渠道的更新清单。服务器可能收到网络请求所需的 IP 等连接信息；请求不发送卡号、读卡日志、设备标识或搜索历史。只有你主动选择下载后，应用才下载并校验安装包，由系统询问是否安装。正式版下载无需登录。测试版可选网页授权，应用不读取浏览器登录信息。\n六、信息采集与变更\n· 剪切板：为方便你复制APP/小程序名称前往搜索，我们会在你点击相关按钮时写入剪贴板；不会静默读取你的剪贴板内容。\n· 若采集的信息发生变更，我们将通过弹窗方式重新告知并征得你的同意。\n· 本APP仅展示公开充值渠道信息供参考，不提供在线充值、支付或交易功能。\n· 如需撤销同意，可在首页右上角菜单点击「隐私政策」进入后撤销。"
        "thanks" -> {
            val arr = pagesContent?.getAsJsonArray("thanks")
            (0 until (arr?.size() ?: 0)).joinToString("\n") { "· " + arr!![it].asString }
        }
        "appLog" -> {
            val arr = pagesContent?.getAsJsonArray("appChangelog")
            (0 until (arr?.size() ?: 0)).joinToString("\n") { "· " + arr!![it].asString }
        }
        else -> ""
    }

    /** 打开 NFC 读卡弹层（同小程序 onNfcTap） */
    private fun showMatches(rows: List<SearchEngine.C>, label: String) {
        scannedRows = rows
        resultView.setQuery(SearchEngine.SearchOpts(cardnoLabel=label), false)
        resultView.setResults(rows)
        showPage(1)
    }

    private fun openNfcDialog(keyword:String) {
        var first=true
        nfcDialog?.dismiss()
        currentSession = CardSession()
        nfcDialog = NfcDialog(this, container,
            onRead = {
                devMode=ReaderMode.begin(if(first) keyword else "")
                first=false
                beginScan()
            },
            onViewMatches = {
                showMatches(detailMatches, "本次读卡")
            },
            onMatchCardNo = { no ->
                val rows = engine.matchCardNo(no)
                if (rows.isEmpty()) Toast.makeText(this,"未匹配到对应渠道",Toast.LENGTH_SHORT).show()
                else showMatches(rows,"手输号段")
                rows.isNotEmpty()
            },
            onDismiss = {
                endScan()
                nfcDialog = null
                resetBackPreview()
                refreshBackCallback()
                detailMatches = emptyList()
                currentSession = CardSession()
                devMode = false
                applyBarColors(currentPage == 0)
                showPendingUpdate()
            },
            onSwitch = ::renderCardPage
        )
        nfcDialog!!.setOnShow {
            refreshBackCallback()
            applyBarColorsDimmed()
        }
        nfcDialog!!.show()
    }
    private fun cancelNfcTimeout() { nfcTimeout?.let { nfcUiHandler.removeCallbacks(it) }; nfcTimeout = null }

    private fun renderCardPage(page: CardPage) {
        when (page) {
            CardPage.TRANSIT -> renderTransitPage()
            CardPage.OCTOPUS -> renderOctopusPage()
            CardPage.CITY_UNION -> {
                val card = currentSession.cityUnion ?: return
                detailMatches = card.channelIin?.let { engine.matchCardNo(it) }.orEmpty()
                val dual=CardSignals.hasTransitApp(currentSession)
                val printed=CuFaceNumber.shanghaiDebitFace(card.cityCode,card.faceNumber,
                    !dual && card.cityCode=="2000" && CardSignals.shanghaiDebitOnly(currentSession))
                val numbers=card.numberUi(dual,printed)
                showDetail(NfcDialog.FoundInfo(
                    page = page, trips=card.trips, cardName = card.name, cardNo=numbers.serial, cityTitle=card.cityTitle,
                    transitCodes=listOf(card.issuerDisplay,"",card.regionDisplay),
                    faceNumber=numbers.face,faceNumberReason=numbers.reason,
                    ownDirectories=(if(card.hasMfDirectory) listOf("MF") else emptyList()) +
                        (if(CityUnionInfo.AID in currentSession.pseAids) listOf("PSE") else emptyList()),
                    cardType = card.typeText, balance = card.balanceText, remark = card.remark, printed=card.printed,
                    issueDate=card.issueDate, expiryDate=card.expiryDate, cardStatus=card.cardStatus,
                    interchange=card.interchangeId,algorithm=card.keyVersion,df69=card.algorithmMark,
                    issueDateConflict=card.issueDateConflict,expiryDateConflict=card.expiryDateConflict,
                    channelsUnlisted = card.channelsUnlisted,
                    numberLabel = "卡序列号"
                ))
            }
            CardPage.LINGNAN -> {
                val card = currentSession.lingnan ?: return
                detailMatches = engine.matchCardNo("31048703")
                showDetail(NfcDialog.FoundInfo(
                    page = page, trips=card.trips, cardName = card.name, cardType = card.typeText, cityTitle=lingnanCityTitle(card.place),
                    transitCodes=listOf("","",regionFromCityTitle(lingnanCityTitle(card.place))),
                    ownDirectories=if(currentSession.pseAids.any { it in setOf("5041592E41505059","5041592E5449434C") } &&
                        currentSession.apduLogs.any { row -> row.startsWith("APDU|羊城通|") && row.contains("|9000|") &&
                            currentSession.pseAids.any { row.contains("00A4040008"+it) } }) listOf("PSE") else emptyList(),
                    cardNo = card.number, balance = card.balanceText, printed=card.number.isNotBlank(), remark = "岭南通充值渠道同广州交联",
                    issueDate=card.issueDate,expiryDate=card.expiryDate
                ))
            }
            else -> {
                val card=currentSession.local.firstOrNull { it.id==page.id } ?: return
                detailMatches=card.iin?.let { engine.matchCardNo(it) }.orEmpty()
                val hasTransit=CardSignals.hasTransitApp(currentSession)
                val numbers=when {
                    card.id=="mac" -> macauNumberUi(card.number,hasTransit)
                    card.walletSerial.isNotEmpty() -> MacauNumberUi(card.walletSerial,
                        if(!hasTransit && card.printed) card.number else "",when {
                            hasTransit -> "有交通部应用的卡，不显示地方钱包卡面卡号。"
                            !card.printed -> "本次未读到可核对的卡面号码，保留钱包序列号。"
                            else -> ""
                        })
                    else -> null
                }
                showDetail(NfcDialog.FoundInfo(page=page,cardName=card.name,cardNo=numbers?.serial ?: card.number,cityTitle=card.cityTitle,
                    transitCodes=card.issuingCodes.ifEmpty { listOf("","",regionFromCityTitle(card.cityTitle)) },
                    faceNumber=numbers?.face.orEmpty(),faceNumberReason=numbers?.reason.orEmpty(),
                    ownDirectories=(if(card.hasMfDirectory) listOf("MF") else emptyList()) +
                        (if(card.aids.any { it in currentSession.pseAids }) listOf("PSE") else emptyList()),
                    trips=card.trips,printed=card.printed,cardType=card.type,balance=card.balance,remark=card.note,
                    issueDate=card.issueDate,expiryDate=card.expiryDate))
            }
        }
    }

    private var measuringCards: MutableList<NfcDialog.FoundInfo>?=null

    private fun showDetail(info: NfcDialog.FoundInfo) {
        val pages = listOfNotNull(
            CardPage.TRANSIT.takeIf { currentSession.hasTransit },
            CardPage.CITY_UNION.takeIf { currentSession.cityUnion != null },
            CardPage.LINGNAN.takeIf { currentSession.lingnan != null },
            CardPage.OCTOPUS.takeIf { currentSession.hasOctopus }
        ) + currentSession.local.map { CardPage(it.id,it.applicationName) }
        val labels=pages.map { it.label }.toMutableSet()
        if(currentSession.cityUnion!=null || currentSession.local.any { it.id in setOf("xm","metro","ru","cq") }) labels.add("住建部")
        val apps=appDisplayNames()
        val extra=apps.distinct().filterNot { it in labels ||
            (it=="其他住建部" && ("住建部" in labels || "住建部" in apps)) }.joinToString("、")
        val directory=CardSignals.directory(currentSession)
        if(info.page!=CardPage.TRANSIT) detailMatches=detailMatches.filterNot { it.placeholder }

        val remark=info.remark.ifBlank { "仅供参考" }
        val end=info.expiryDate.replace("-","")
        val today=java.text.SimpleDateFormat("yyyyMMdd",java.util.Locale.ROOT).format(java.util.Date())
        val makers=CardManufacturers.resolve(currentSession.resetInfo, manufacturerNames)
        val ppseAnomaly=info.page==CardPage.TRANSIT && directory.tone in setOf("error","missing","warn")
        val anomalies=info.problems+listOfNotNull(
            "省代码错误".takeIf { info.provinceError },
            "市代码错误".takeIf { info.cityError },
            "管理信息异常".takeIf { info.managementError },
            "PPSE异常".takeIf { ppseAnomaly })
        val prepared=info.copy(
            exportAnomaly=anomalies.takeIf { it.isNotEmpty() }?.let {
                TripCardAnomaly(it.sorted(),if(ppseAnomaly)CardSignals.ppseRawResponse(currentSession) else null,
                    if(ppseAnomaly)listOf(directory.log,directory.segments.joinToString("；") { segment -> segment.first })
                        .filter(String::isNotBlank).distinct().joinToString("\n") else null)
            },
            cardMaker=makers.card, chipMaker=makers.chip,
            ppse=if(info.page==CardPage.TRANSIT) directory.text else info.ownDirectories.joinToString("、").ifEmpty { "无" },
            ppseSegments=if(info.page==CardPage.TRANSIT) directory.segments +
                (if(NfcReader.TUNION_AID in currentSession.pseAids) listOf("PSE" to "") else emptyList()) else emptyList(),
            remark=remark, expired="到期日期异常" !in info.problems && Regex("(19|20|21)[0-9]{6}").matches(end) && end<today,
            alternatives = pages - info.page, otherApps=extra,
            matchCount = detailMatches.count { !it.placeholder && !it.closed },
            apduLog = if(measuringCards==null) debugLog() else info.apduLog, devMode = devMode
        )
        measuringCards?.let { it.add(prepared); return }
        val dialog=nfcDialog ?: return
        val layouts=mutableListOf<NfcDialog.FoundInfo>()
        if(dialog.needsResultMeasure && prepared.alternatives.isNotEmpty()) {
            val saved=detailMatches
            measuringCards=layouts
            try { prepared.alternatives.forEach(::renderCardPage) }
            finally { measuringCards=null; detailMatches=saved }
        }
        dialog.completeProgress()
        dialog.showFound(prepared,layouts)
    }

    /** 只渲染八达通页（从session取数，切换页面不改数据） */
    private fun renderOctopusPage() {
        val oct = currentSession.octopus ?: return
        detailMatches = engine.matchCardNo("31048500")
        // 系统码判断：8005+8008=互通行，仅8008=八达通
        val has8005 = oct.systemCodes.any { it.equals("8005", true) }
        val has8008 = oct.systemCodes.any { it.equals("8008", true) }
        val typeName = if (has8005 && has8008) "互通行" else oct.cardKind
        val cardName = if (has8005 && has8008) "八达通+深圳通" else "八达通"
        val info = NfcDialog.FoundInfo(
            cardName = cardName,
            cardType = "${oct.icCode}($typeName)",
            cardNo = oct.idm,
            page = CardPage.OCTOPUS,
            balance = "HK$${"%.1f".format(oct.spendable)}(透支额度${oct.overdraft})",
            remark = "八达通充值渠道同香港交联",
        )
        showDetail(info)
    }

    /** 读卡成功 → 弹层 found 态 */
    // 字段中文映射（同小程序 pages/index/index.js）
    private fun cardTypeText(v: String): String {
        if (v.isBlank()) return "—"
        if (v.length != 2) return swText(v)
        val name = mapOf("01" to "普通卡", "02" to "学生卡", "03" to "老人卡", "04" to "爱心卡", "05" to "军人卡", "96" to "巡检卡")[v]
        if (name != null) return "$v($name)"
        val n = v.toIntOrNull(16) ?: return "$v(未知卡)"
        return if (n in 0x97..0xC8) "$v(自定义)" else "$v(未知卡)"
    }
    private fun interchangeText(v: String) = when (v) { "0001" -> "$v(互通卡)"; "0000" -> "$v(非互通卡)"; else -> v.ifBlank { "—" } }
    private fun cardStatusText(v: String) = when (v) { "00" -> "$v(未启用)"; "01" -> "$v(已启用)"; else -> if (v.isBlank()) "—" else v }
    private fun swText(v: String): String {
        if (v.isBlank()) return "—"
        val d = mapOf("6A82" to "文件未找到", "6A86" to "参数错误", "6A80" to "数据错误", "6A88" to "数据未找到", "6A81" to "功能不支持", "6985" to "条件不满足", "6700" to "长度错误", "6D00" to "指令不支持", "6E00" to "类不支持", "ERR" to "读取失败")[v.uppercase()]
        return if (d != null) "$v($d)" else v
    }

    /** 6位区划码→名称（从areas.json省-市-县树查找，对齐小程序 areaDisplayByCode） */
    private fun areaNameByCode(code: String): String {
        if (code.length != 6) return ""
        try {
            val root = DataStore.areasJson ?: return ""
            val provinces = root.getAsJsonArray("provinces") ?: return ""
            for (p in provinces) {
                val po = p.asJsonObject
                if (po.get("code")?.asString == code) return po.get("short")?.asString ?: po.get("name").asString
                val cities = po.getAsJsonArray("cities") ?: continue
                for (c in cities) {
                    val co = c.asJsonObject
                    if (co.get("code")?.asString == code) return co.get("short")?.asString ?: co.get("name").asString
                    val counties = co.getAsJsonArray("counties") ?: continue
                    for (ct in counties) {
                        val cto = ct.asJsonObject
                        if (cto.get("code")?.asString == code) return (co.get("short")?.asString ?: co.get("name").asString) + (cto.get("short")?.asString ?: cto.get("name").asString)
                    }
                }
            }
        } catch (_: Exception) {}
        return ""
    }
    /** 构造读卡probe（人社+区划+housing+marks），传给matchCardNo/search（对齐小程序） */
    private fun debugLog() = if (devMode) (currentSession.apduLogs+CardSignals.directory(currentSession).log).joinToString("\n") else ""
    private fun cardProbe(): Map<String, Any?> {
        val ss = currentSession.ssse
        val area = ss?.issueAreaCode?.ifBlank { ss.initAreaCode }.orEmpty()
        return CardSignals.classify(currentSession,areaNameByCode(area),DataStore.bankBins)
    }

    private fun renderTransitPage() {
        val merged = currentSession.transit ?: return
        val probe=cardProbe()
        val matches = engine.matchCardNo(merged.cardNo, probe)
        detailMatches = matches
        val wd = currentSession.walletDetail
        val issueDate = wd?.issueDate.orEmpty().ifBlank { "—" }
        val expiryDate = wd?.expiryDate.orEmpty().ifBlank { "—" }
        // 备注说明（同小程序）：兜底/号段区划/仅供参考
        val fb = matches.firstOrNull()
        val remark = when {
            fb == null -> "仅供参考"
            fb.fallback -> "该卡无法判断具体卡名，\n请根据实际卡面确定"
            !fb.districtArea.isNullOrBlank() -> fb.tableIin+fb.tableSeg+" 对应 "+fb.districtArea
            else -> "仅供参考"
        }
        // 过期判断
        val expired = Regex("^[0-9]{4}-[0-9]{2}-[0-9]{2}$").matches(expiryDate) && expiryDate < java.text.SimpleDateFormat("yyyy-MM-dd",java.util.Locale.ROOT).format(java.util.Date())
        val directory=CardSignals.directory(currentSession)
        val table=engine.matchIinTable(merged.cardNo,probe)
        val codes=TransitCodes.decode(wd,engine.issuerName(wd?.issuer.orEmpty()),engine.transitAreas(merged.cardNo),engine.primaryTransitArea(merged.cardNo,table))
        val problems=wd?.problems.orEmpty().toMutableSet()
        if(table!=null && engine.knownIssuer(wd?.issuer.orEmpty()) && wd?.issuer!=table.card.issuer)
            problems.add("机构代码不一致")

        fun labels(key:String)=(probe[key] as? List<*>)?.filterIsInstance<String>().orEmpty()
        fun decorated(base:String)=TransitName.display(base,table?.card?.tags.orEmpty(),
            table?.isFallback==true,labels("marks"),labels("standards"),
            if(directory.missingDirectory) "missing" else directory.tone,wd,codes.mismatch,problems)
        val info = NfcDialog.FoundInfo(
            face = engine.faceName(merged.cardNo,probe),
            cardName = decorated(matches.firstOrNull()?.city.orEmpty()),
            networkStatus=table?.card?.status.orEmpty(), networkName=table?.card?.name.orEmpty(),
            problems=problems, provinceError=codes.provinceError, cityError=codes.cityError,
            transitCodes=codes.rows,
            algorithm = TransitName.keyVersion(wd?.algorithm.orEmpty()),
            df69 = TransitName.algorithmMark(wd?.df69.orEmpty()) ?: swText(wd?.df69.orEmpty()),
            cardNo = merged.cardNo.ifBlank { "—" },
            issueDate = issueDate, expiryDate = expiryDate,
            issueDateConflict=wd?.issueDateConflict.orEmpty(),expiryDateConflict=wd?.expiryDateConflict.orEmpty(),
            cardType = cardTypeText(wd?.cardType ?: ""),
            cardStatus = cardStatusText(wd?.cardStatus ?: ""),
            managementError=wd?.managementError==true,
            interchange = if(wd?.managementError==true) swText(wd.interchangeType) else interchangeText(wd?.interchangeType ?: ""),
            remark = remark, expired = expired,
            balance = wd?.balance ?: "—", trips=wd?.trips,
            tripIssuerName=engine.issuerName(wd?.issuer.orEmpty()).ifBlank {
                table?.takeUnless { it.isFallback }?.card?.issuerShort.orEmpty()
            },
        )
        showDetail(info)
    }

    private fun startIdleNfc() {
        if(!nfcForeground || scanning || idleNfcArmed) return
        val adapter=nfcAdapter?.takeIf { it.isEnabled } ?: return
        // Keep the foreground app as the NFC handler; idle discoveries are discarded.
        idleNfcArmed=runCatching {
            adapter.enableReaderMode(this, { _ -> }, NfcReader.IDLE_FLAGS, null)
        }.isSuccess
    }

    private fun endScan(restoreIdle:Boolean=true) {
        scanEpoch++
        scanning = false
        cancelNfcTimeout()
        if(restoreIdle) startIdleNfc()
    }

    private fun readAllowed(token:Long)=nfcForeground && token==scanEpoch

    // Each explicit read stage accepts one tag. Replace ReaderMode without disabling NFC dispatch.
    private fun armReader(
        adapter: NfcAdapter, flags: Int, timeoutMs: Long,
        onTimeout: () -> Unit, onTag: (Tag, Long) -> Unit
    ): Boolean {
        if(!nfcForeground) return false
        val token = scanEpoch
        val claimed = java.util.concurrent.atomic.AtomicBoolean()
        scanning = true
        try {
            adapter.enableReaderMode(this, { tag ->
                if (readAllowed(token) && claimed.compareAndSet(false, true)) onTag(tag, token)
            }, flags, null)
            idleNfcArmed=false
        } catch (_: Exception) {
            scanning=false
            return false
        }
        nfcTimeout = Runnable {
            if (token == scanEpoch && nfcDialog?.isShowing == true) onTimeout()
        }.also { nfcUiHandler.postDelayed(it, timeoutMs) }
        return true
    }

    private fun beginScan() {
        endScan(restoreIdle=false)
        detailMatches=emptyList()
        nfcDialog?.readingProgress(0)
        nfcDialog?.showScanHint("请将交通卡贴近手机背部\n已贴卡请移开后重贴")
        currentSession = CardSession()
        val adapter = nfcAdapter
        if (adapter == null || !adapter.isEnabled) {
            nfcDialog?.showError("可输入卡面 IIN 进行匹配", if(adapter==null) "此设备不支持 NFC" else "请先打开 NFC")
            return
        }
        val started = armReader(adapter, NfcReader.TRANSIT_FLAGS, 20000L, onTimeout = {
            endScan()
            nfcDialog?.showError("请将卡片贴近手机背部重试","读卡超时")
        }, onTag = ::readTag)
        if (!started) {
            endScan()
            nfcDialog?.showError("请检查 NFC 设置，或输入卡面 IIN")
        }
    }

    override fun onResume() {
        super.onResume()
        if (!::homeView.isInitialized) return
        nfcForeground=true
        checkForUpdateOnStartup()
        showPendingUpdate()
        if(nfcAdapter!=null && !nfcWatcherRegistered) {
            nfcWatcherRegistered=runCatching {
                androidx.core.content.ContextCompat.registerReceiver(
                    this,nfcWatcher,android.content.IntentFilter(NfcAdapter.ACTION_ADAPTER_STATE_CHANGED),
                    androidx.core.content.ContextCompat.RECEIVER_EXPORTED
                )
            }.isSuccess
        }
        startIdleNfc()
        if (nfcDialog?.isShowing == true) applyBarColorsDimmed() else applyBarColors(currentPage == 0)
    }
    override fun onPause() {
        nfcForeground=false
        val wasReading=scanning
        endScan(restoreIdle=false)
        idleNfcArmed=false
        runCatching { nfcAdapter?.disableReaderMode(this) }
        if(nfcWatcherRegistered) {
            runCatching { unregisterReceiver(nfcWatcher) }
            nfcWatcherRegistered=false
        }
        if(wasReading) nfcDialog?.showError("回到前台后，可点击重新读取","读卡已暂停")
        super.onPause()
    }
    override fun onDestroy() {
        nfcForeground=false
        updateDialog?.dismiss()
        nfcDialog?.dismiss()
        if(isFinishing) ReaderMode.exit()
        super.onDestroy()
    }
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && ::homeView.isInitialized) {
            if (nfcDialog?.isShowing == true) applyBarColorsDimmed() else applyBarColors(currentPage == 0)
        }
    }

    // ReaderMode 在后台线程回调。只在主线程接受当前弹窗的结果。
    private fun readTag(tag: Tag, token: Long) {
        if(!readAllowed(token)) return
        val reader = nfcReader ?: return
        fun progress(value: Int) = runOnUiThread {
            if (scanning && token == scanEpoch) nfcDialog?.readingProgress(value)
        }
        progress(5)
        val result = runCatching {
            val (no, logs, wallet, ssse, unionBins, lingnan, cityUnion, local, shenzhen, pseAids, resetInfo) = reader.readTransitOnly(tag, developerLog=devMode, progress=::progress, readAllowed={readAllowed(token)})
            val transit = if (no.isNotBlank() || engine.knownIssuer(wallet?.issuer.orEmpty())) CardReadResult(cardNo=no,logs=logs,walletDetail=wallet) else null
            progress(94)
            CardSession(transit = transit, walletDetail = wallet, ssse = ssse, apduLogs = logs, unionBins = unionBins,
                lingnan = lingnan, cityUnion = cityUnion, local=local, shenzhen=shenzhen, pseAids=pseAids, resetInfo=resetInfo)
        }
        runOnUiThread {
            if (token != scanEpoch || nfcDialog?.isShowing != true) return@runOnUiThread
            val session = result.getOrNull()
            if (session == null) {
                endScan()
                nfcDialog?.showError("请重新贴卡或输入卡面号段")
                return@runOnUiThread
            }
            val adapter = nfcAdapter
            if (adapter == null || !NfcReader.needsOctopus(session)) {
                finishScan(session)
                return@runOnUiThread
            }

            endScan(restoreIdle=false)
            val started = armReader(adapter, NfcReader.OCTOPUS_FLAGS, 5000L, onTimeout = {
                finishScan(session)
            }) { fTag, fToken ->
                val extra = runCatching { reader.readOctopusOnly(fTag) { readAllowed(fToken) } }.getOrNull()
                runOnUiThread finish@{
                    if (fToken != scanEpoch || nfcDialog?.isShowing != true) return@finish
                    finishScan(session.copy(octopus = extra?.first, apduLogs = session.apduLogs + extra?.second.orEmpty()))
                }
            }
            if (!started) finishScan(session)
        }
    }

    private fun finishScan(session: CardSession) {
        endScan()
        currentSession = session
        nfcDialog?.feedbackReadLog=FeedbackReadLog.of(session.apduLogs)
        nfcDialog?.setLog(debugLog(),devMode)
        when {
            session.hasOctopus -> renderCardPage(CardPage.OCTOPUS)
            session.hasTransit -> renderCardPage(CardPage.TRANSIT)
            session.lingnan != null -> renderCardPage(CardPage.LINGNAN)
            session.cityUnion != null -> renderCardPage(CardPage.CITY_UNION)
            session.local.isNotEmpty() -> session.local.first().let { renderCardPage(CardPage(it.id,it.applicationName)) }
            else -> nfcDialog?.showError(noUnionRemark())
        }
    }

    private fun appDisplayNames() = (cardProbe()["apps"] as? List<*>)?.filterIsInstance<String>()?.toMutableList() ?: mutableListOf()

    private fun noUnionRemark(): String {
        val names = appDisplayNames()
        if (currentSession.hasOctopus && !names.contains("八达通")) names.add("八达通")
        // 社保：SSSE命中显示"地区+社保卡"
        val ss = currentSession.ssse
        if (ss?.present == true) {
            val area = (ss.issueAreaCode.ifBlank { ss.initAreaCode }).let { areaNameByCode(it) }
            val n = area + "社保卡"
            if (!names.contains(n)) names.add(n)
        }
        val joined = when (names.size) {
            0 -> ""
            1 -> names[0]
            2 -> names[0] + "和" + names[1]
            else -> names.take(names.size - 1).joinToString("、") + "和" + names.last()
        }
        return if (names.isEmpty()) "该卡不存在交联应用。"
        else "该卡不存在交联应用，可能是" + joined + "。"
    }

    private fun showNfcError(msg: String) { nfcDialog?.showError(msg) }

}
