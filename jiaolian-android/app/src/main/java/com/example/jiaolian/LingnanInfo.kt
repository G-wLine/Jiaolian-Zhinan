package com.example.jiaolian

/** 非空即已成功选择至少一个岭南通应用。基本资料和余额允许分别缺失。 */
data class LingnanInfo(
    val number: String = "",
    val place: String = "",
    val category: String = "",
    val cents: Long? = null,
    val issueDate:String="", val expiryDate:String="",val trips:TripHistory?=null
) {
    val name get() = brands[place]?.let { "岭南通·$it" } ?: "岭南通"
    val typeText get() = if (category.isEmpty()) "—" else "$category(${categories[category] ?: "未知卡种"})"
    val balanceText get() = cents?.let { "¥${it / 100}.${(it % 100).toString().padStart(2, '0')}" } ?: "—"

    companion object {
        private val brands = mapOf(
            "01" to "羊城通",
            "11" to "广佛通",
            "25" to "珠海通",
            "30" to "红海通",
            "35" to "五邑通",
            "40" to "肇庆通",
            "42" to "中山通",
            "48" to "惠州通",
            "50" to "湛江通",
            "51" to "汕头",
            "52" to "韶州通",
            "53" to "河源粤支付",
            "54" to "漠江通",
            "55" to "清远市民卡",
            "56" to "茂城通",
            "57" to "嘉应通",
            "59" to "榕江通",
            "60" to "岭云通",
            "61" to "潮州通"
        )
        private val categories = mapOf("0300" to "普通卡", "5600" to "学生卡", "5900" to "旅游日票")
    }

    // PAY.APPY 文件 15，偏移从 0 起，不含尾部状态字。保留卡面号前导零。
    fun withInfo(data: String): LingnanInfo {
        if (data.length < 62 || (!data.startsWith("FFFFFFFFFFFFFFFF") && !data.part(8,16).all { it.isDigit() })) return this
        val no = data.substring(22, 32)
        if (!no.matches(Regex("[0-9]{10}")) || no == "0000000000") return this
        val dates=walletDates(data,23,27)
        return copy(number = no, issueDate=dates.issue, expiryDate=dates.expiry, place = if (data.length >= 100) data.substring(98, 100) else "",
            category = if (data.length >= 120) data.substring(116, 120) else "")
    }

    fun withBalance(data: String): LingnanInfo {
        if (data.length != 8 || data == "FFFFFFFF") return this
        return copy(cents = data.toLongOrNull(16))
    }
}
