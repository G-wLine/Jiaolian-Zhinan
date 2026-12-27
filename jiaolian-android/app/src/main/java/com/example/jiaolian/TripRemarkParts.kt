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
        RAIL_TRANSFER("系统车站"), ROPEWAY("2元"), PROCESS("处理内容"), OTHER("")
    }
    data class Parts(val first:String="",val second:String="",val error:String="") {
        fun values()=listOf(first,second,error)
    }
    data class Required(val row:Int,val message:String)
    fun kind(system:String):Kind {
        val name=system.trim()
        val upper=name.uppercase(java.util.Locale.ROOT)
        return when {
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
        val failure=unavailable(fare)
        fun hint(text:String)=if(!failure)text else if(text.isEmpty())failureLabel else text+"或"+failureLabel
        return listOf(hint(kind.first),hint(kind.second),if(failure)failureLabel else "")
    }
    fun candidates(system:String,fare:String,row:Int):List<String> {
        val kind=kind(system)
        val defaults=when {
            row==0 && kind==Kind.BRT -> listOf("路东","路南","路西","路北","方向")
            row==1 && kind in setOf(Kind.BUS_PLATE,Kind.TRAM) -> listOf("车载","手持","前门","中门","后门")
            else -> emptyList()
        }
        return defaults+if(unavailable(fare))listOf("无响应") else emptyList()
    }

    private fun explicitError(value:String):Boolean {
        val v=value.trim()
        return v=="无响应" || v.startsWith("报错：") || v.startsWith("报错:") || v.startsWith("报错提示：")
    }

    fun decode(value:String,fare:String=""):Parts {
        if(value.startsWith(marker))runCatching {
            val a=JsonParser.parseString(value.removePrefix(marker)).asJsonArray
            require(a.size()==3 && a.all { it.isJsonPrimitive && it.asJsonPrimitive.isString })
            return Parts(a[0].asString,a[1].asString,a[2].asString)
        }
        // Older remarks can contain their own commas, so never split legacy text on commas.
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

    fun required(system:String,fare:String,parts:Parts):Required? {
        val type=kind(system)
        val failure=unavailable(fare)
        if(needsPlate(system) && (parts.first.isBlank() || (failure && explicitError(parts.first))))
            return Required(0,"请填写车牌号")
        if(!failure || parts.error.isNotBlank())return null
        // An explicit error can be placed in either earlier row. When a row has a normal
        // purpose, arbitrary free text would not establish that it is an error description.
        if(listOf(parts.first,parts.second).any { text->text.split(',','，').any(::explicitError) } ||
            (type.first.isBlank() && parts.first.isNotBlank()) ||
            (type.second.isBlank() && parts.second.isNotBlank()))return null
        return Required(2,"请填写报错信息")
    }
}
