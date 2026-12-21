package com.example.jiaolian

internal object PseDirectory {
    const val SELECT="00A404000E315041592E5359532E444446303100"
    private const val NAME="315041592E5359532E4444463031"
    private fun fields(hex:String)=CardSignals.directFields(hex)
    private val aidPattern=Regex("(?:[0-9A-F]{2}){5,16}")
    fun sfi(response:String):Int {
        val fci=fields(response.body()).firstOrNull { it.first=="6F" }?.second ?: return 0
        val tags=fields(fci)
        if(tags.none { it.first=="84" && it.second==NAME }) return 0
        val a5=tags.firstOrNull { it.first=="A5" }?.second ?: return 0
        val value=fields(a5).firstOrNull { it.first=="88" }?.second ?: return 0
        return value.takeIf { it.length==2 }?.toIntOrNull(16)?.takeIf { it in 1..30 } ?: 0
    }
    fun recordAids(response:String):List<String> {
        val container=fields(response.body()).firstOrNull { it.first=="70" }?.second ?: return emptyList()
        return fields(container).filter { it.first=="61" }.flatMap { e ->
            fields(e.second).filter { it.first=="4F" && aidPattern.matches(it.second) }.map { it.second }
        }
    }
    fun recordCommand(record:Int,sfi:Int)="00B2%02X%02X00".format(record,(sfi shl 3) or 4)
}
