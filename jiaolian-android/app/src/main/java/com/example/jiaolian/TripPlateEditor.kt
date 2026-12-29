package com.example.jiaolian

import android.content.Context
import android.graphics.Color
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout

/** Four real editors; typing/pasting advances between fields without an intermediate picker. */
internal class TripPlateEditor(
    context:Context, private val ink:Int, private val gray:Int, private val height:Int
):LinearLayout(context) {
    private fun dp(n:Int)=Ui.dp(n.toFloat())
    private var rendering=false
    private var shown=TripPlateFields.Plate()
    var onEdit:()->Unit={}
    val inputs=listOf("省份","城市","号码","后缀").mapIndexed { index,hint ->
        EditText(context).apply {
            id=View.generateViewId()
            textSize=13f
            setTextColor(ink)
            setHintTextColor(gray)
            setSingleLine(true)
            inputType=InputType.TYPE_CLASS_TEXT or
                (if(index==1 || index==2) InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS else 0)
            this.hint=hint
            gravity=Gravity.CENTER
            contentDescription=listOf("车牌号省份简称","车牌号城市字母","车牌号号码主体","车牌号特殊后缀，可留空")[index]
            background=Ui.rounded(Color.WHITE,12f)
            minHeight=dp(height)
            setPadding(dp(2),dp(2),dp(2),dp(2))
            imeOptions=EditorInfo.IME_ACTION_NEXT
            addView(this,LayoutParams(0,LayoutParams.WRAP_CONTENT,listOf(.9f,.9f,1.8f,.9f)[index]).apply {
                if(index>0) marginStart=dp(3)
            })
        }
    }
    init {
        orientation=HORIZONTAL
        gravity=Gravity.CENTER_VERTICAL
        visibility=View.GONE
        inputs.forEachIndexed { i,input ->
            input.addTextChangedListener(object:TextWatcher {
                override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int) {}
                override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int) {}
                override fun afterTextChanged(value:Editable?) {
                    if(rendering || !input.hasFocus())return
                    val result=TripPlateFields.entry(shown,i,value.toString())
                    render(result.plate)
                    result.next?.let { next->
                        if(next!=i && input.hasFocus()) {
                            inputs[next].requestFocus()
                            inputs[next].setSelection(inputs[next].length())
                        }
                    }
                    onEdit()
                }
            })
        }
    }
    fun value()=shown
    fun render(plate:TripPlateFields.Plate) {
        shown=plate
        rendering=true
        try {
            plate.cells().forEachIndexed { i,text->
                val field=inputs[i]
                if(field.text.toString()!=text) {
                    field.setText(text)
                    field.setSelection(field.length())
                }
            }
        } finally { rendering=false }
    }
}
