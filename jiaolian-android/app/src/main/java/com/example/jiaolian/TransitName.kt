package com.example.jiaolian

/** Display only. Does not modify matching, BIN or channels. */
internal object TransitName {
    private val keys=mapOf("00" to "国际","01" to "国密","02" to "双算法")
    private val byte=Regex("[0-9A-F]{2}")
    fun keyVersion(raw:String):String =
        if(byte.matches(raw)) "$raw(${keys[raw] ?: "未知"})" else raw.takeUnless { it.isBlank() || it=="未读到" || it=="—" } ?: "未读到(国际)"

    fun algorithmMark(raw:String):String? =
        if(byte.matches(raw)) raw+(if(raw=="00") "(正常)" else "(异常)") else null

    fun display(name:String, tags:List<String>, fallback:Boolean, marks:List<String>, standards:List<String>,
                ppseTone:String, wd:WalletInfo?, regionMismatch:Boolean=false, problems:Set<String> = emptySet()):String {
        var base=name.trim().ifBlank { "未知" }.replace('（','(').replace('）',')')
        val suffix=linkedSetOf<String>()
        fun addTag(tag:String,text:String) {
            if(tag in tags || (!fallback && "($tag)" in base)) return
            if(fallback) base=base.replaceFirst("($tag)","")
            suffix.add(text)
        }
        val mark=marks.firstOrNull { it=="双标" || it=="三标" }
        if(mark!=null && standards.isNotEmpty()) addTag(mark,mark+standards.joinToString("+"))
        if(ppseTone in setOf("error","missing")) suffix.add(if(ppseTone=="missing") "PPSE未找到" else "PPSE异常")
        wd?.let {
            if(it.trips?.wuhanVirtual==true) addTag("虚拟卡","虚拟卡")
            if(byte.matches(it.algorithm) && it.algorithm!="00") {
                val label=keys[it.algorithm]
                if(label!=null) addTag(label,label) else suffix.add("密钥版本"+it.algorithm)
            }
            if(byte.matches(it.df69) && it.df69!="00") suffix.add("算法标识"+it.df69)
            if(byte.matches(it.cardStatus) && it.cardStatus!="01") suffix.add(if(it.cardStatus=="00") "启用00" else "启用其他")
            if(it.issueDateConflict.isNotEmpty() || it.expiryDateConflict.isNotEmpty()) suffix.add("有效期不一致")
            if(regionMismatch) suffix.add("省市代码错误")
            if(!it.managementError) {
                if(it.interchangeType=="0000") suffix.add("非互通")
                if(it.cardType=="00") suffix.add("卡类"+it.cardType)
            }
        }
        suffix.addAll(problems.filterNot { "日期不一致" in it && "有效期不一致" in suffix })
        return (listOf(base)+suffix).joinToString("-")
    }
}
