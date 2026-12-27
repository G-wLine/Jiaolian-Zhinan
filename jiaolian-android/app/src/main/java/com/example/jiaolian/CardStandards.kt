package com.example.jiaolian

/** Standards are identified by the reader's application, not by an operator/payment logo. */
internal object CardStandards {
    data class Badge(val name:String,val logo:Int=0)
    fun forPage(page:CardPage):Badge=when(page.id) {
        "transit" -> Badge("交通联合",R.drawable.card_standard_tunion)
        "cityUnion", "xm", "metro", "ru", "cq" -> Badge("住建部",R.drawable.card_standard_city_union)
        "lingnan" -> Badge("岭南通",R.drawable.card_standard_lingnan)
        "octopus" -> Badge("八达通",R.drawable.card_standard_octopus)
        "mac" -> Badge("澳门通",R.drawable.card_standard_macau)
        else -> Badge(page.label,localApplicationLogo(page.id).takeUnless { it==0 } ?: forDetectedName(page.label))
    }

    // A local app can carry a distinct brand without changing its standard badge.
    fun forApplication(page:CardPage):Int =
        localApplicationLogo(page.id).takeUnless { it==0 } ?: forPage(page).logo

    private fun localApplicationLogo(id:String):Int=when(id) {
        "xm" -> R.drawable.card_standard_etong
        "cd", "my" -> R.drawable.card_standard_tianfu
        "cz" -> R.drawable.card_standard_longcheng
        "cq" -> R.drawable.card_standard_chongqing
        "yz" -> R.drawable.card_standard_yangzhou
        "wh" -> R.drawable.card_standard_wuhan
        "ru" -> R.drawable.card_standard_yitongxing
        "szsu" -> R.drawable.card_standard_suzhou
        "bj" -> R.drawable.card_standard_beijing
        "nj" -> R.drawable.card_standard_nanjing
        "etc" -> R.drawable.card_standard_etc
        "ali" -> R.drawable.pay_pay_alipay
        else -> 0
    }
    fun forDetectedName(name:String):Int=when(name) {
        "住建部", "其他住建部" -> R.drawable.card_standard_city_union
        "羊城通" -> R.drawable.card_standard_yangcheng
        "深圳通" -> R.drawable.card_standard_shenzhen
        "数字人民币" -> R.drawable.pay_pay_digital
        "龙城通" -> R.drawable.card_standard_longcheng
        "宜居畅通卡" -> R.drawable.card_standard_chongqing
        "扬州市民卡" -> R.drawable.card_standard_yangzhou
        "武汉通" -> R.drawable.card_standard_wuhan
        "亿通行" -> R.drawable.card_standard_yitongxing
        "苏州通" -> R.drawable.card_standard_suzhou
        "北京市政交通一卡通" -> R.drawable.card_standard_beijing
        "金陵通" -> R.drawable.card_standard_nanjing
        "ETC用户卡" -> R.drawable.card_standard_etc
        "澳门通" -> R.drawable.card_standard_macau
        else -> 0
    }
}
