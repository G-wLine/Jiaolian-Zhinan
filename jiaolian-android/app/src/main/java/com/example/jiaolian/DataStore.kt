package com.example.jiaolian

import android.content.Context
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.reflect.TypeToken

// 渠道数据模型
data class Channel(
    val id: Int = 0,
    val province: String = "",
    val city: String = "",
    val iinRaw: String = "",
    val iin: List<String> = emptyList(),
    val app: String = "",
    val min: String = "",
    val digital: Boolean = false,
    val union: Boolean = false,
    val alipay: Boolean = false,
    val wechat: Boolean = false,
    val other: String = "",
    val renew: String = "",
    val note: String = ""
)

// 单例数据仓库
object DataStore {
    private val gson = Gson()
    var version: String = ""
        private set
    var channels: List<Channel> = emptyList()
        private set
    var areasJson: JsonObject? = null
        private set
    var miniLinks: Map<String, String> = emptyMap()
        private set
    var bankBins: Map<String, String> = emptyMap()
        private set
    var sheetPackages: Map<String,String> = emptyMap()
    var appPackages: Map<String, String> = emptyMap()
        private set
    var uniLinks: Map<String, String> = emptyMap()
        private set
    var alipayLinks: Map<String, String> = emptyMap()
        private set
    var updateLogJson: JsonObject? = null
        private set
    var loaded = false
        private set
    var statsProvinces = 0
    var statsChannels = 0       // 按 app 去重的入口数
    var statsPayMethods = 0     // 支付方式总数

    fun load(ctx: Context) {
        if (loaded) return
        attachContext(ctx)
        try {
            val chJson = readAsset(ctx, "channels.json")
            val chObj = gson.fromJson(chJson, JsonObject::class.java)
            version = chObj?.get("version")?.asString ?: ""
            channels = gson.fromJson<List<Channel>>(
                chObj?.getAsJsonArray("channels"), object : TypeToken<List<Channel>>() {}.type
            ) ?: emptyList()

            areasJson = gson.fromJson(readAsset(ctx, "areas.json"), JsonObject::class.java)

            // mini-links: 值可能是字符串 or {shortLink/appid} 对象
            val mlObj = gson.fromJson(readAsset(ctx, "mini-links.json"), JsonObject::class.java)
            val mlMap = mutableMapOf<String, String>()
            mlObj?.entrySet()?.forEach { (k, v) ->
                mlMap[k] = when {
                    v.isJsonPrimitive -> v.asString
                    v.isJsonObject -> {
                        val o = v.asJsonObject
                        when {
                            o.has("shortLink") -> o.get("shortLink").asString
                            o.has("appid") -> o.get("appid").asString
                            else -> ""
                        }
                    }
                    else -> ""
                }
            }
            miniLinks = mlMap

            // 包名表必须先加载（bank-bins 结构特殊，解析异常会中断后续加载）
            sheetPackages = gson.fromJson<Map<String, String>>(
                readAsset(ctx, "sheet-packages.json"), object : TypeToken<Map<String, String>>() {}.type
            ) ?: emptyMap()
            appPackages = gson.fromJson<Map<String, String>>(
                readAsset(ctx, "app-packages.json"), object : TypeToken<Map<String, String>>() {}.type
            ) ?: emptyMap()

            // 支付宝小程序直达scheme（按名称映射）
            try {
                alipayLinks = gson.fromJson<Map<String, String>>(
                    readAsset(ctx, "alipay-links.json"), object : TypeToken<Map<String, String>>() {}.type
                ) ?: emptyMap()
            } catch (e: Exception) { alipayLinks = emptyMap() }

            // 云闪付小程序链接（按名称映射）
            try {
                uniLinks = gson.fromJson<Map<String, String>>(
                    readAsset(ctx, "uni-links.json"), object : TypeToken<Map<String, String>>() {}.type
                ) ?: emptyMap()
            } catch (e: Exception) { uniLinks = emptyMap() }

            // bank-bins.json 结构是 {BANK_BINS:{银行->[BIN列表]}, UNKNOWN_BANKS:[...]}
            try {
                val bbObj = gson.fromJson(readAsset(ctx, "bank-bins.json"), JsonObject::class.java)
                val bins = mutableMapOf<String, String>()
                // 待核前缀保留发行方原始记录，但不作为已识别银行用于显示。
                val unconfirmed = bbObj?.getAsJsonArray("UNCONFIRMED_BINS")?.map { it.asString }?.toSet().orEmpty()
                bbObj?.getAsJsonObject("BANK_BINS")?.entrySet()?.forEach { (bank, arr) ->
                    if (arr.isJsonArray) arr.asJsonArray.forEach { bin ->
                        val prefix = bin.asString
                        if (!bins.containsKey(prefix)) bins[prefix] = if (prefix in unconfirmed) "" else bank
                    }
                }
                bankBins = bins
            } catch (e: Exception) { bankBins = emptyMap() }

            updateLogJson = gson.fromJson(readAsset(ctx, "update-log.json"), JsonObject::class.java)
            computeStats()
            loaded = true
        } catch (e: Exception) {
            android.util.Log.e("JIAOLIAN_DATA", "load失败: ${e.message}", e)
            loaded = false
        }
    }

    private fun computeStats() {
        try {
            val active = gson.fromJson(assetText("rules.json"), JsonObject::class.java).getAsJsonObject("meta")
            statsProvinces = channels.filter { active.has(it.id.toString()) }.map { it.province }.distinct().size
            statsChannels = active.entrySet().map { it.value.asJsonObject.get("app").asString }.distinct().size
            val pays = mutableSetOf("数字人民币", "银联/云闪付", "支付宝", "微信")
            channels.filter { active.has(it.id.toString()) }.forEach { c ->
                if (c.other.isNotBlank()) {
                    val segs = c.other.split('\n', '\r', '、', '，', ',', '/', '|')
                    segs.forEach { seg -> seg.trim().split(Regex("\\s+")).forEach { n -> if (n.isNotBlank()) pays.add(n) } }
                }
            }
            statsPayMethods = pays.size
            android.util.Log.d("JIAOLIAN_DATA", "统计: 渠道=$statsChannels 支付=$statsPayMethods channels=${active.size()}")
        } catch (e: Exception) {
            android.util.Log.e("JIAOLIAN_DATA", "统计失败: ${e.message}", e)
        }
    }

    private fun readAsset(ctx: Context, name: String): String =
        ctx.assets.open(name).bufferedReader().use { it.readText() }

    /** 供 SearchEngine 读取 assets（classLoader 读不到 assets 目录） */
    internal var testAssets:((String)->String)?=null
    private var appCtx: Context? = null
    fun attachContext(ctx: Context) { appCtx = ctx.applicationContext }
    fun assetText(name: String): String = appCtx?.let { readAsset(it, name) }
        ?: testAssets?.invoke(name)
        ?: throw IllegalStateException("DataStore 未初始化，请先 load(ctx)")
}
