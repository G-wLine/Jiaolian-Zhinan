package com.example.jiaolian

/** Review markers belong to suggestions, never to submitted text. */
internal object TripExportReview {
    const val SUFFIX="（待核实）"
    private const val LEGACY_SUFFIX="（未核实）"

    private fun marked(value:String)=value.endsWith(SUFFIX) || value.endsWith(LEGACY_SUFFIX)
    fun strip(value:String)=value.trim().removeSuffix(SUFFIX).removeSuffix(LEGACY_SUFFIX).trim()
    fun pending(index:Int,value:String):Boolean = when(index) {
        3 -> marked(value.trim()) || " 或 " in value
        6 -> marked(value.trim())
        else -> false
    }

    fun display(index:Int,value:String):String = if(pending(index,value))strip(value)+SUFFIX else value

    fun clearOnSingleDeletion(index:Int,value:String,removed:Int,inserted:Int):Boolean =
        removed==1 && inserted==0 && pending(index,value)
}
