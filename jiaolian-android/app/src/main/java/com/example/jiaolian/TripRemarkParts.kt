package com.example.jiaolian

import com.google.gson.JsonArray
import com.google.gson.JsonParser

/** The three editor rows stay separate in local drafts/backups, but the site's export remains one field. */
internal object TripRemarkParts {
    private const val marker="\u001eJLR3:"
    private const val failureLabel="报错提示"
    enum class Kind(val first:String,val second:String="") {
        BUS_PLATE("车牌号","POS机方位/形式"), PLATE("车牌号"), TRAM("车辆编号","POS机方位/形式"),
        BUS_STOP("线路"), FERRY("航线","票种"), BRT("站点方位或方向"), DEVICE("设备编号"),
        JINHUA_VENDING("站名","方位"), RAIL_TRANSFER("系统车站"), ROPEWAY("2元"), PROCESS("处理内容"), OTHER("")
    }
    data class Parts(val first:String="",val second:String="",val error:String="") {
        fun values()=listOf(first,second,error)
    }
    data class Required(val row:Int,val message:String)
    fun kind(system:String):Kind {
        val name=system.trim()
        val upper=name.uppercase(java.util.Locale.ROOT)
        return when {
            name==TripExport.JINHUA_VENDING_SYSTEM -> Kind.JINHUA_VENDING
            "BOM" in upper || "STM" in upper -> Kind.PROCESS
            ("港珠澳" in name && "穿梭巴士" in name) || "TVM" in upper -> Kind.DEVICE
            "重庆长江索道" in name -> Kind.ROPEWAY
            "铁路换乘" in name || "铁路" in name && "换乘" in name -> Kind.RAIL_TRANSFER
            "BRT" in upper || "快速公交" in name || "智轨" in name -> Kind.BRT
            listOf("水上巴士","轮渡","客轮","渡轮","轮船","渡").any(name::contains) || name.endsWith("轮") -> Kind.FERRY
            listOf("公交站","公交场站").any(name::contains) -> Kind.BUS_STOP
            "电车" in name -> Kind.TRAM
            "公交" in name -> Kind.BUS_PLATE
            listOf("客运","巴士","便民车","楼巴").any(name::contains) -> Kind.PLATE
            else -> Kind.OTHER
        }
    }
    fun needsPlate(system:String)=kind(system) in setOf(Kind.BUS_PLATE,Kind.PLATE)
    fun unavailable(fare:String)=fare.trim().startsWith("不可") && " 或 " !in fare
    fun hints(system:String,fare:String):List<String> {
        val kind=kind(system)
        return listOf(kind.first,kind.second,if(unavailable(fare))failureLabel else "")
    }
    /** Storage indexes remain stable; the error field's visible number follows the actual data rows. */
    fun visibleRows(system:String,fare:String,parts:Parts):List<Int> {
        val kind=kind(system)
        val failure=unavailable(fare)
        val inline=failure && inlineError(kind,parts)
        return buildList {
            if(kind.first.isNotBlank() || !failure || parts.first.isNotBlank())add(0)
            if(kind.second.isNotBlank() || inline && parts.second.isNotBlank())add(1)
            if(failure && (!inline || parts.error.isNotBlank()))add(2)
        }
    }
    private fun inlineError(kind:Kind,parts:Parts):Boolean =
        kind!=Kind.JINHUA_VENDING && listOf(parts.first,parts.second).any { text->
            text.split(',','，').any(::explicitError)
        }

    fun candidates(system:String,fare:String,row:Int):List<String> {
        val kind=kind(system)
        val defaults=when {
            (row==0 && kind==Kind.BRT || row==1 && kind==Kind.JINHUA_VENDING) -> listOf("路东","路南","路西","路北","方向")
            row==1 && kind in setOf(Kind.BUS_PLATE,Kind.TRAM) -> listOf("车载","手持","前门","中门","后门")
            else -> emptyList()
        }
        return defaults+if(unavailable(fare) && row==2)listOf("无响应") else emptyList()
    }

    private fun explicitError(value:String):Boolean {
        val v=value.trim()
        return v=="无响应" || v.startsWith("报错：") || v.startsWith("报错:") || v.startsWith("报错提示：")
    }

    fun decode(value:String,fare:String="",system:String=""):Parts {
        if(value.startsWith(marker))runCatching {
            val a=JsonParser.parseString(value.removePrefix(marker)).asJsonArray
            require(a.size()==3 && a.all { it.isJsonPrimitive && it.asJsonPrimitive.isString })
            return Parts(a[0].asString,a[1].asString,a[2].asString)
        }
        // This system previously seeded remarks in the fixed “站名,方位” format.
        // Split only the first delimiter; preserve any remaining free text.
        if(kind(system)==Kind.JINHUA_VENDING && ',' in value && !value.startsWith(marker))
            return Parts(value.substringBefore(',').trim(),value.substringAfter(',').trim())
        // Remarks from other systems can contain their own commas.
        return if(unavailable(fare) && explicitError(value))Parts(error=value) else Parts(first=value)
    }

    fun encode(parts:Parts):String {
        if(parts.values().all(String::isEmpty))return ""
        return marker+JsonArray().apply { parts.values().forEach { add(it) } }.toString()
    }

    fun exported(value:String,fare:String):String {
        val row=decode(value,fare)
        if(!value.startsWith(marker) && row.error.isEmpty())return value
        return if(unavailable(fare))row.values().filter(String::isNotBlank).joinToString(",")
        else listOf(row.first,row.second).filter(String::isNotBlank).joinToString(",")
    }

    fun required(system:String,fare:String,parts:Parts, plateBodyPresent:Boolean?=null):Required? {
        val type=kind(system)
        val failure=unavailable(fare)
        if(type==Kind.JINHUA_VENDING) {
            if(parts.first.isBlank() || explicitError(parts.first))return Required(0,"请填写站名")
            if(parts.second.isBlank() || explicitError(parts.second))return Required(1,"请填写方位")
            if(failure && parts.error.isBlank())return Required(2,"请填写报错信息")
            return null
        }
        if(needsPlate(system) && (parts.first.isBlank() || TripPlateFields.prefixOnly(parts.first) ||
                plateBodyPresent==false || (failure && explicitError(parts.first))))
            return Required(0,"请填写车牌号")
        if(!failure || parts.error.isNotBlank())return null
        // Honor existing drafts that stored explicit errors in an earlier remark row.
        if(inlineError(type,parts))return null
        return Required(2,"请填写报错信息")
    }
}
