package com.example.jiaolian

import android.app.AlertDialog
import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONException

internal object TripExportDialog {
    private const val USER_ID_HISTORY = "user_id_history_v2"

    private fun storedHistory(prefs:SharedPreferences,key:String):List<String> {
        val stored = try {
            JSONArray(prefs.getString(key, null) ?: "[]")
        } catch (_: JSONException) {
            JSONArray()
        }
        val ids = (0 until stored.length()).mapNotNull { stored.opt(it) as? String }
        return TripPlaceChoices.merge(ids,emptyList())
    }
    private fun userIds(prefs:SharedPreferences)=
        TripPlaceChoices.merge(storedHistory(prefs,USER_ID_HISTORY),listOf(prefs.getString("user_id","").orEmpty()))

    private fun putUserIds(editor:SharedPreferences.Editor,history:List<String>):SharedPreferences.Editor {
        if(history.isEmpty())editor.remove("user_id") else editor.putString("user_id",history.first())
        return editor.putString(USER_ID_HISTORY,JSONArray(history).toString())
    }

    private fun prefs(ctx:Context)=ctx.getSharedPreferences("trip_export_local_v1",Context.MODE_PRIVATE)
    private fun toast(ctx:Context,text:String)=Toast.makeText(ctx,text,Toast.LENGTH_SHORT).show()

    private const val UNVERIFIED="（待核实）"
    private fun pendingFare(value:String)=value.endsWith(UNVERIFIED) || " 或 " in value
    private fun fareDefault(city:String,issuerCity:String,system:String,place:String,fare:String,
                            approvalEvidence:Boolean,amount:String,cardNumber:String,stamp:String):String {
        val match=TripFarePrefill.suggest(city,issuerCity,system,place,fare,amount,cardNumber,
            tripStamp=stamp,approvalEvidence=approvalEvidence)
        return if(match.ambiguous && " 或 " !in match.value) match.value+UNVERIFIED else match.value
    }
    private fun shanghai(city:String,system:String)=
        ShanghaiBusTerminals.matches(city.ifBlank { "2900" },system)
    private fun model(city:String,system:String,line:String)=
        if(shanghai(city,system))ShanghaiBusTerminals.defaultModel(line) else ""

    fun seed(ctx:Context,city:String,cardNumber:String,officialCardName:String,system:String,place:String,
             fare:String,note:String,cardMaker:String,chipMaker:String,prefs:SharedPreferences,
             approvalEvidence:Boolean=false,terminal:String="",transactionDate:String="",issuerCity:String="",
             chargeAmount:String=""):List<String> {
        // Processing details and existing transaction notes already enter through note.
        // Field hints are not defaults: no synthetic plate prefix or error text.
        return listOf(TripExport.card(officialCardName),system,place,
            fareDefault(city,issuerCity,system,place,fare,approvalEvidence,chargeAmount,cardNumber,transactionDate),
            userIds(prefs).firstOrNull().orEmpty(),note,model(city,system,place),
            CardManufacturers.codeFromDisplay(cardMaker),CardManufacturers.codeFromDisplay(chipMaker),
            TripExport.terminalNumber(terminal),"",TripExport.testDate(transactionDate))
    }

    // Re-selecting a record must not overwrite fields already reviewed in the batch.
    fun stage(ctx:Context,id:String,values:List<String>,anomaly:TripCardAnomaly?=null):Boolean {
        val storage=prefs(ctx)
        return TripExportBatch.load(storage).any { it.id==id } || TripExportBatch.save(storage,id,
            TripExportEdits.merge(values,activeEdits(ctx,storage,id)),anomaly=anomaly)
    }

    private fun activeEdits(ctx:Context,prefs:SharedPreferences,id:String)=
        runCatching { TripManualBackupDb.current(ctx,id)?.applied() }.getOrNull() ?: TripExportEdits.load(prefs,id)

    fun show(ctx:Context,city:String,cardNumber:String,officialCardName:String,system:String,place:String,
             fare:String,note:String,cardMaker:String,chipMaker:String,prefs:SharedPreferences,
             approvalEvidence:Boolean=false,terminal:String="",transactionDate:String="",issuerCity:String="",chargeAmount:String="",
             draftId:String="",editingDraft:TripExportBatch.Draft?=null,onBatchChanged:(()->Unit)?=null,anomaly:TripCardAnomaly?=null) {
        val key=editingDraft?.id ?: draftId.ifBlank { java.util.UUID.randomUUID().toString() }
        val dialog=Dialog(ctx)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val ink=Color.parseColor("#142C47")
        val gray=Color.parseColor("#53677D")
        val blue=Color.parseColor("#175CCA")
        fun dp(n:Int)=Ui.dp(n.toFloat())
        val landscape=ctx.resources.configuration.orientation==android.content.res.Configuration.ORIENTATION_LANDSCAPE
        var fareKey:Pair<String,String>?=null
        var fareText=""
        fun suggestedFare(system:String,chosenPlace:String=place):String {
            val lookup=system to chosenPlace
            if(fareKey!=lookup) {
                fareText=fareDefault(city,issuerCity,system,chosenPlace,fare,approvalEvidence,chargeAmount,cardNumber,transactionDate)
                fareKey=lookup
            }
            return fareText
        }
        val retainedDraft=editingDraft ?: TripExportBatch.load(prefs).firstOrNull { it.id==key }
        val retainedEdits=activeEdits(ctx,prefs,key)
        val evidence=anomaly ?: retainedDraft?.anomaly
        val initial=TripExportEdits.merge(retainedDraft?.fields
            ?: seed(ctx,city,cardNumber,officialCardName,system,place,fare,note,cardMaker,chipMaker,prefs,
                approvalEvidence,terminal,transactionDate,issuerCity,chargeAmount),retainedEdits)
        val hideDate=editingDraft==null && TripExport.isSameTestDate(initial[11])
        val rowHeight=if(landscape)34 else 32
        fun label(s:String,size:Int=13,color:Int=ink,bold:Boolean=false)=Ui.text(ctx,s,size*2f,color,bold)
        fun row()=Ui.linear(ctx,false).apply { gravity=Gravity.CENTER_VERTICAL }
        fun View.pad(x:Int,y:Int)=setPadding(dp(x),dp(y),dp(x),dp(y))
        val panel=Ui.linear(ctx,true).apply {
            background=Ui.rounded(Color.parseColor("#F2F6FC"),38f)
            pad(12,8)
            isFocusableInTouchMode=true
        }
        val header=row()
        val brand=row().apply {
            minimumHeight=dp(38)
            contentDescription="交联面条站，打开数据首页"
            addView(ImageView(ctx).apply {
                setImageResource(R.drawable.trip_tunionfans_header)
                scaleType=ImageView.ScaleType.FIT_CENTER
                importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
            },dp(116),dp(28))
            addView(label("打开数据首页 ↗",12,blue).apply {
                setPadding(dp(6),0,0,0)
                importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
            },LinearLayout.LayoutParams(0,WRAP_CONTENT,1f))
            setOnClickListener {
                try {
                    ctx.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(TripExport.HOME))
                        .addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_:ActivityNotFoundException) {
                    Toast.makeText(ctx,"没有可打开数据首页的浏览器",Toast.LENGTH_SHORT).show()
                }
            }
        }
        header.addView(brand,LinearLayout.LayoutParams(0,WRAP_CONTENT,1f))
        val alternatives=runCatching { TripManualBackupDb.alternatives(ctx,prefs,key) }.getOrDefault(emptyList())
        if(alternatives.isNotEmpty())header.addView(label("历史组合",12,blue,true).apply {
            gravity=Gravity.CENTER
            setOnClickListener {
                if(TripExportBatch.load(prefs).any { it.id==key }) {
                    toast(ctx,"请先处理这条暂存，再切换历史组合")
                    return@setOnClickListener
                }
                val summaries=alternatives.map { item->
                    val kind=when {
                        item.complete -> "全字段"
                        item.anomaly!=null -> "卡片异常"
                        else -> "手动字段"
                    }
                    val fields=item.values.entries.sortedBy { it.key }.joinToString("；") { (i,v)->
                        val display=if(i==5)TripRemarkParts.decode(v,item.values[3].orEmpty())
                            .values().filter(String::isNotBlank).joinToString(",") else v
                        TripExport.fields[i]+"："+display.ifEmpty { "（清空）" }
                    }
                    kind+" · "+fields
                }
                AlertDialog.Builder(ctx).setTitle("选择历史组合").setItems(summaries.toTypedArray()) { _,i->
                    AlertDialog.Builder(ctx).setTitle("使用这个组合？")
                        .setMessage("当前表单中尚未保存的修改会丢弃。本机原有组合仍会保留。")
                        .setNegativeButton("取消",null)
                        .setPositiveButton("使用") { _,_->
                            if(runCatching { TripManualBackupDb.activate(ctx,prefs,key,alternatives[i]) }.isSuccess) {
                                dialog.dismiss()
                                onBatchChanged?.invoke()
                                toast(ctx,"已切换组合，重新打开可查看")
                            } else toast(ctx,"未能切换组合，请重试")
                        }.show()
                }.setNegativeButton("取消",null).show()
            }
        },dp(67),dp(36))
        header.addView(label("×",21,blue,true).apply {
            gravity=Gravity.CENTER
            contentDescription="关闭"
            setOnClickListener { dialog.dismiss() }
        },dp(36),dp(36))
        panel.addView(header)
        val body=Ui.linear(ctx,true)
        val visibleCount=if(hideDate)11 else 12
        val split=(visibleCount+1)/2
        val columns=if(landscape)List(2) { Ui.linear(ctx,true) } else listOf(body)
        if(landscape)body.addView(row().apply {
            gravity=Gravity.TOP
            columns.forEachIndexed { idx,column ->
                addView(column,LinearLayout.LayoutParams(0,WRAP_CONTENT,1f).apply { if(idx==0)marginEnd=dp(8) })
            }
        },MATCH_PARENT,WRAP_CONTENT)
        panel.addView(body,MATCH_PARENT,WRAP_CONTENT)
        val manufacturerNames by lazy {
            runCatching { ctx.assets.open("card-manufacturers.tsv").bufferedReader(Charsets.UTF_8).use {
                CardManufacturers.table(it.lineSequence())
            } }.getOrDefault(emptyMap())
        }
        val dropdowns=mapOf(0 to TripExport.cardOptions(cardNumber),1 to TripExport.siteOptions(city))
        var selectedSystem=initial[1]
        val places=mutableMapOf<String,List<String>>()
        val sortedShanghai by lazy { TripExportPicker.ordered(emptyList(),ShanghaiBusTerminals.lines()) }
        val sortedManufacturers by lazy {
            TripExportPicker.ordered(emptyList(),manufacturerNames.map { (code,name)->code.lowercase()+" "+name })
        }
        fun builtInPlaces(active:String)=if(shanghai(city,active))sortedShanghai else
            places.getOrPut(active.trim()) { TripPlaceChoices.dictionary(city,active) }
        val deletedIds=mutableSetOf<String>()
        val deletedPlaces=mutableSetOf<Pair<String,String>>()
        fun historyFor(i:Int,active:String)=when(i) {
            2 -> storedHistory(prefs,TripPlaceChoices.key(city,active))
            4 -> userIds(prefs)
            else -> emptyList()
        }
        fun manageHistory(i:Int,name:String,active:String) {
            val key=TripPlaceChoices.key(city,active)
            val saved=historyFor(i,active)
            if(saved.isEmpty())return
            AlertDialog.Builder(ctx).setTitle("删除已保存的"+name)
                .setItems(saved.toTypedArray()) { _,index ->
                    val chosen=saved[index]
                    AlertDialog.Builder(ctx).setTitle("删除这条填写历史？").setMessage(chosen)
                        .setNegativeButton("取消",null).setPositiveButton("删除") { _,_->
                            val editor=prefs.edit()
                            if(i==4) {
                                deletedIds.add(chosen)
                                putUserIds(editor,TripPlaceChoices.remove(userIds(prefs),chosen))
                            } else {
                                deletedPlaces.add(key to chosen)
                                editor.putString(key,JSONArray(TripPlaceChoices.remove(storedHistory(prefs,key),chosen)).toString())
                            }
                            editor.apply()
                        }.show()
                }.setNegativeButton("返回",null).show()
        }
        val rows=mutableListOf<View>()
        val remarkExtraRows=mutableListOf<View>()
        val remarkExtraFields=mutableListOf<EditText>()
        val originalRemark=TripRemarkParts.decode(initial[5],initial[3])
        val fields=TripExport.fields.mapIndexed { i,name ->
            val line=row().apply {
                minimumHeight=dp(rowHeight)
                if(i==11 && hideDate)visibility=View.GONE
            }
            line.addView(label((if(i==5)"备注 1" else name)+(if(i<5) " *" else ""),11).apply {
                gravity=Gravity.END or Gravity.CENTER_VERTICAL
                setPadding(0,0,dp(6),0)
                maxLines=2
            },dp(76),WRAP_CONTENT)
            val makerField=i==7 || i==8
            val field=EditText(ctx).apply {
                id=View.generateViewId()
                textSize=13f
                setTextColor(ink)
                setHintTextColor(gray)
                if(i==11)hint="YYYY-MM-DD"
                background=Ui.rounded(Color.WHITE,12f)
                pad(7,2)
                minHeight=dp(rowHeight-4)
                setSingleLine(true)
                imeOptions=android.view.inputmethod.EditorInfo.IME_ACTION_NEXT
                if(makerField){
                    inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                    typeface=Typeface.MONOSPACE
                    setEms(4)
                    gravity=Gravity.CENTER
                    pad(5,2)
                    filters=arrayOf(InputFilter.LengthFilter(60))
                }
                contentDescription=name+(if(i<5)"，必填" else "")
                setText(if(i==5)originalRemark.first else initial[i])
            }
            if(!makerField) line.addView(field,LinearLayout.LayoutParams(0,WRAP_CONTENT,1f))
            else {
                line.addView(field,LinearLayout.LayoutParams(WRAP_CONTENT,WRAP_CONTENT))
                val translation=label("",12,gray).apply {
                    // A plain sibling, not part of the editable four-character white field.
                    setBackgroundColor(Color.TRANSPARENT)
                    pad(7,0)
                    contentDescription=name+"名称"
                    accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE
                }
                line.addView(translation,LinearLayout.LayoutParams(0,WRAP_CONTENT,1f))
                fun mirror(value:String) {
                    translation.text=when(value.length) {
                        0->""
                        4->CardManufacturers.nameForCode(value,manufacturerNames).ifBlank { "未收录" }
                        else->""
                    }
                }
                mirror(field.text.toString())
                field.addTextChangedListener(object:TextWatcher {
                    override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int) {}
                    override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int) { mirror(s?.toString().orEmpty()) }
                    override fun afterTextChanged(s:Editable?) {}
                })
            }
            rows.add(line)
            val column=columns[if(landscape && i>=split)1 else 0]
            column.addView(line,MATCH_PARENT,WRAP_CONTENT)
            if(i==5)listOf(originalRemark.second,originalRemark.error).forEachIndexed { extra,initialText->
                val extraRow=row().apply { minimumHeight=dp(rowHeight) }
                val title="备注 "+(extra+2)
                extraRow.addView(label(title,11).apply {
                    gravity=Gravity.END or Gravity.CENTER_VERTICAL
                    setPadding(0,0,dp(6),0)
                },dp(76),WRAP_CONTENT)
                val extraField=EditText(ctx).apply {
                    id=View.generateViewId()
                    textSize=13f
                    setTextColor(ink)
                    setHintTextColor(gray)
                    background=Ui.rounded(Color.WHITE,12f)
                    pad(7,2)
                    minHeight=dp(rowHeight-4)
                    setSingleLine(true)
                    imeOptions=android.view.inputmethod.EditorInfo.IME_ACTION_NEXT
                    contentDescription=title
                    setText(initialText)
                }
                extraRow.addView(extraField,LinearLayout.LayoutParams(0,WRAP_CONTENT,1f))
                column.addView(extraRow,MATCH_PARENT,WRAP_CONTENT)
                remarkExtraFields.add(extraField)
                remarkExtraRows.add(extraRow)
            }
            field
        }
        val allFields=fields+remarkExtraFields
        val allRows=rows+remarkExtraRows
        val remarkIndices=listOf(5,12,13)
        fun fieldTitle(index:Int)=when(index) { 5 -> "备注 1";12 -> "备注 2";13 -> "备注 3";else -> TripExport.fields[index] }
        fun remarkInputs()=TripRemarkParts.Parts(fields[5].text.toString(),allFields[12].text.toString(),allFields[13].text.toString())
        fun refreshRemarks() {
            val fare=fields[3].text.toString()
            val required=TripRemarkParts.required(selectedSystem,fare,remarkInputs())
            TripRemarkParts.hints(selectedSystem,fare).forEachIndexed { i,hint->
                val index=remarkIndices[i]
                allFields[index].hint=hint
                allFields[index].contentDescription=fieldTitle(index)+hint.takeIf(String::isNotBlank)?.let { "，"+it }.orEmpty()
                val mandatory=TripRemarkParts.needsPlate(selectedSystem) && i==0 ||
                    required?.row==2 && i==2
                ((allRows[index] as LinearLayout).getChildAt(0) as TextView).text=fieldTitle(index)+if(mandatory)" *" else ""
            }
            allRows[13].visibility=if(TripRemarkParts.unavailable(fare)) View.VISIBLE else View.GONE
            val order=fields.take(6)+listOf(allFields[12])+listOfNotNull(allFields[13].takeIf {
                allRows[13].visibility==View.VISIBLE
            })+fields.subList(6,visibleCount)
            order.forEachIndexed { i,field ->
                field.nextFocusForwardId=order.getOrNull(i+1)?.id ?: View.NO_ID
                field.imeOptions=if(i+1<order.size)android.view.inputmethod.EditorInfo.IME_ACTION_NEXT
                    else android.view.inputmethod.EditorInfo.IME_ACTION_DONE
            }
        }
        val changed=mutableSetOf<Int>()
        var seeding=false
        var selecting=false
        var activePopup:android.widget.PopupWindow?=null
        var popupIndex=-1
        fun dismissOptions() {
            activePopup?.dismiss()
            activePopup=null
            popupIndex=-1
        }
        fun setDefault(index:Int,value:String) {
            if(fields[index].text.toString()==value)return
            seeding=true
            try { fields[index].setText(value) } finally { seeding=false }
        }
        fun ownValue(index:Int)=retainedDraft!=null || index in retainedEdits || index in changed
        fun refreshDefaultFare() {
            if(!ownValue(3))setDefault(3,suggestedFare(selectedSystem,fields[2].text.toString()))
        }
        fun refreshDefaultModel() {
            if(!ownValue(6))setDefault(6,model(city,selectedSystem,fields[2].text.toString()))
        }
        val reviewColor=Color.parseColor("#B3261E")
        fun paintFare()=fields[3].setTextColor(if(pendingFare(fields[3].text.toString()))reviewColor else ink)
        fun entriesFor(index:Int,query:String):List<TripExportPicker.Entry> {
            val history=historyFor(index,selectedSystem)
            val sample=initial.getOrNull(index).orEmpty()
            val choices=when(index) {
                5,12,13 -> TripRemarkParts.candidates(selectedSystem,fields[3].text.toString(),remarkIndices.indexOf(index))
                2 -> if(shanghai(city,selectedSystem))sortedShanghai else TripExportPicker.ordered(history,builtInPlaces(selectedSystem))
                3 -> {
                    val suggestion=suggestedFare(selectedSystem,fields[2].text.toString())
                    val preferred=if(pendingFare(suggestion))"" else suggestion
                    val alternatives=suggestion.removeSuffix(UNVERIFIED).split(" 或 ").filter(String::isNotBlank)
                    val quick=alternatives.takeIf { pendingFare(suggestion) }.orEmpty()
                    val groups=TripExport.fareGroups(preferred,selectedSystem,city)
                    val entries=groups.flatMap { group->
                        val values=when(group.label) {
                            "表内默认值","原价与折扣" -> group.values
                            else -> TripExportPicker.ordered(group.values.filter { it==preferred },group.values)
                        }.filterNot { pendingFare(it) || it in quick }
                        if(values.isEmpty())emptyList() else listOf(TripExportPicker.Entry(group.label,true))+
                            values.map { TripExportPicker.Entry(it) }
                    }
                    val review=if(quick.isEmpty())emptyList() else listOf(TripExportPicker.Entry("待核实候选",true))+
                        quick.map { TripExportPicker.Entry(it) }
                    return TripExportPicker.search(review+entries,if(pendingFare(query))"" else query)
                }
                4 -> history
                6 -> if(shanghai(city,selectedSystem))return ShanghaiBusTerminals
                    .suggestions(fields[2].text.toString(),query).map { TripExportPicker.Entry(it) }
                    else listOf(sample)
                7,8 -> sortedManufacturers
                else -> dropdowns[index].orEmpty().ifEmpty { listOf(sample) }
            }
            return TripExportPicker.search(choices.filter(String::isNotBlank)
                .map { TripExportPicker.Entry(it) },query)
        }
        var adapter:android.widget.BaseAdapter?=null
        var candidateList:android.widget.ListView?=null
        fun pickerHeight(count:Int)=dp(minOf(7,count.coerceAtLeast(3))*29)
        var visibleEntries=emptyList<TripExportPicker.Entry>()
        fun showOptions(index:Int,query:String) {
            if(!allFields[index].hasFocus() || !allRows[index].isAttachedToWindow || allRows[index].width<=0)return
            visibleEntries=entriesFor(index,query)
            if(visibleEntries.isEmpty()) { dismissOptions();return }
            if(popupIndex==index && activePopup?.isShowing==true) {
                candidateList?.apply {
                    layoutParams=layoutParams.apply { height=pickerHeight(visibleEntries.size) }
                    setSelection(0)
                }
                adapter?.notifyDataSetChanged()
                activePopup?.update(-1,-2)
                return
            }
            dismissOptions()
            val surface=SearchHistoryStyle.panel(ctx)
            val popup=SearchHistoryStyle.popup(surface,false)
            val history=historyFor(index,selectedSystem)
            val action=if(history.isEmpty())null else "管理历史"
            surface.addView(SearchHistoryStyle.header(ctx,fieldTitle(index),action,
                if(action==null)null else { { dismissOptions();manageHistory(index,fieldTitle(index),selectedSystem) } }))
            val list=android.widget.ListView(ctx).apply {
                divider=null
                isFocusable=false
                isFocusableInTouchMode=false
                overScrollMode=View.OVER_SCROLL_IF_CONTENT_SCROLLS
                setOnItemClickListener { _,_,position,_->
                    val item=visibleEntries.getOrNull(position)?.takeUnless { it.heading } ?: return@setOnItemClickListener
                    val field=allFields[index]
                    val value=if(index in 7..8)CardManufacturers.codeFromDisplay(item.text) else item.text
                    selecting=true
                    try { field.setText(value);field.setSelection(field.length()) } finally { selecting=false }
                    dismissOptions()
                }
            }
            val binding=object:android.widget.BaseAdapter() {
                override fun getCount()=visibleEntries.size
                override fun getItem(position:Int)=visibleEntries[position]
                override fun getItemId(position:Int)=position.toLong()
                override fun areAllItemsEnabled()=false
                override fun isEnabled(position:Int)=!getItem(position).heading
                override fun getView(position:Int,reusable:View?,parent:android.view.ViewGroup):View {
                    val item=getItem(position)
                    val view=(reusable as? TextView) ?: label("",13).apply {
                        pad(10,4)
                        minHeight=dp(28)
                        gravity=Gravity.CENTER_VERTICAL
                        maxLines=2
                    }
                    view.text=item.text
                    view.setTextColor(when {
                        item.heading -> gray
                        index==3 && item.text in suggestedFare(selectedSystem,fields[2].text.toString())
                            .takeIf(::pendingFare).orEmpty().removeSuffix(UNVERIFIED).split(" 或 ") -> reviewColor
                        else -> ink
                    })
                    view.background=if(item.heading)null else Ui.rounded(Color.parseColor("#f1f3f5"),12f)
                    return view
                }
            }
            list.adapter=binding
            adapter=binding
            candidateList=list
            surface.addView(list,MATCH_PARENT,pickerHeight(visibleEntries.size))
            popup.width=allRows[index].width
            activePopup=popup
            popupIndex=index
            popup.showAsDropDown(allRows[index],0,Ui.rpx(4))
        }
        allFields.forEachIndexed { index,field ->
            field.setOnFocusChangeListener { _,focused->
                if(focused)field.post { if(field.hasFocus())showOptions(index,"") }
                else if(popupIndex==index)dismissOptions()
            }
            field.setOnClickListener { if(popupIndex!=index)showOptions(index,field.text.toString()) }
            field.addTextChangedListener(object:TextWatcher {
                override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int) {}
                override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int) {
                    if(!seeding) {
                        changed.add(if(index in remarkIndices)5 else index)
                        if(index==1)selectedSystem=s?.toString().orEmpty()
                        if(index==1 || index==2) { refreshDefaultFare();refreshDefaultModel() }
                        if(!selecting && field.hasFocus())showOptions(index,s?.toString().orEmpty())
                    }
                    if(index==3)paintFare()
                    if(index in remarkIndices || index==1 || index==3)refreshRemarks()
                }
                override fun afterTextChanged(s:Editable?) {}
            })
        }
        paintFare()
        refreshRemarks()
        fun readValues():MutableList<String> = fields.map { it.text.toString() }.toMutableList().apply {
            val parts=remarkInputs()
            // Preserve old/manual values when no remark row was actually edited.
            this[5]=if(parts==originalRemark)initial[5] else TripRemarkParts.encode(parts)
        }
        dialog.setOnDismissListener { dismissOptions() }
        fun saveManual(values:List<String>)=runCatching {
            TripManualBackupDb.save(ctx,prefs,key,values,TripExportEdits.manualChanges(initial,values,changed).filterNot { it.key==3 && pendingFare(it.value) },evidence)
        }.isSuccess
        var pendingConfirmation:AlertDialog?=null
        fun confirmCopy(values:List<String>) {
            dismissOptions()
            val payload=TripExport.formatFields(values)
            val userId=values[4].trim()
            val chosenSystem=values[1]
            val chosenPlace=values[2]
            if(pendingConfirmation?.isShowing==true)return
            (ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
                ?.hideSoftInputFromWindow(panel.windowToken,0)
            val content=Ui.linear(ctx,true).apply { pad(20,4) }
            val previewScroll=object:ScrollView(ctx) {
                override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int) {
                    val limit=minOf(dp(240),ctx.resources.displayMetrics.heightPixels/3)
                    val supplied=View.MeasureSpec.getSize(heightMeasureSpec)
                    val cap=if(View.MeasureSpec.getMode(heightMeasureSpec)==View.MeasureSpec.UNSPECIFIED)limit else minOf(limit,supplied)
                    super.onMeasure(widthMeasureSpec,View.MeasureSpec.makeMeasureSpec(cap,View.MeasureSpec.AT_MOST))
                }
            }
            previewScroll.addView(label(payload,14,ink).apply {
                // Plain TextView wraps as needed; it never truncates or changes the payload.
                pad(8,8)
                setLineSpacing(dp(2).toFloat(),1f)
            },MATCH_PARENT,WRAP_CONTENT)
            content.addView(previewScroll,MATCH_PARENT,WRAP_CONTENT)
            content.addView(label("请确认是否准确",13,gray).apply { pad(0,10) },MATCH_PARENT,WRAP_CONTENT)
            val confirmation=AlertDialog.Builder(ctx).setTitle(if(editingDraft==null)"确认复制" else "核对这条记录")
                .setView(content).setNegativeButton("取消并修改",null)
                .setPositiveButton(if(editingDraft==null)"确认并复制" else "确认这条",null).create()
            pendingConfirmation=confirmation
            confirmation.setOnDismissListener {
                if(pendingConfirmation===confirmation)pendingConfirmation=null
            }
            confirmation.show()
            val proceed=confirmation.getButton(android.content.DialogInterface.BUTTON_POSITIVE)
            proceed.setOnClickListener {
                proceed.isEnabled=false
                if(!saveManual(values)) {
                    proceed.isEnabled=true
                    toast(ctx,"未能保存手动修改，请重试")
                    return@setOnClickListener
                }
                val copied=if(editingDraft!=null)TripExportBatch.save(prefs,key,values,confirmed=true) else runCatching {
                    val clipboard=checkNotNull(ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
                    clipboard.setPrimaryClip(ClipData.newPlainText("交联面条站记录",payload))
                }.isSuccess
                if(!copied) {
                    proceed.isEnabled=true
                    toast(ctx,if(editingDraft==null)"未能复制，请重试" else "未能保存，请检查填写内容后重试")
                    return@setOnClickListener
                }
                val history=if(userId in deletedIds)userIds(prefs)
                    else TripPlaceChoices.merge(listOf(userId),userIds(prefs))
                val editor=putUserIds(prefs.edit(),history)
                val placeKey=TripPlaceChoices.key(city,chosenSystem)
                val savedPlaces=storedHistory(prefs,placeKey)
                val placesToKeep=TripPlaceChoices.remember(savedPlaces,chosenPlace,initial[2],builtInPlaces(chosenSystem))
                if(city.isNotBlank() && (placeKey to chosenPlace.trim()) !in deletedPlaces && placesToKeep!=savedPlaces)
                    editor.putString(placeKey,JSONArray(placesToKeep).toString())
                editor.apply()
                confirmation.dismiss()
                val removed=editingDraft!=null || retainedDraft==null ||
                    TripExportBatch.removeExported(prefs,listOf(retainedDraft))
                toast(ctx,when {
                    editingDraft!=null -> "该记录已确认"
                    removed -> "已复制交联面条站记录"
                    else -> "已复制，但未能移除暂存记录"
                })
                dialog.dismiss()
                onBatchChanged?.invoke()
            }
        }
        val footer=row().apply { gravity=Gravity.END or Gravity.CENTER_VERTICAL; pad(0,4) }
        footer.addView(label("取消",14,blue,true).apply {
            gravity=Gravity.CENTER
            setOnClickListener { dialog.dismiss() }
        },dp(72),dp(38))
        footer.addView(label(if(editingDraft==null)"暂存至列表" else "暂存修改",14,blue,true).apply {
            gravity=Gravity.CENTER
            setOnClickListener {
                val values=readValues()
                if(!saveManual(values))toast(ctx,"未能保存手动修改，请重试")
                else if(TripExportBatch.save(prefs,key,values,anomaly=evidence)) {
                    toast(ctx,"已暂存到面条站列表")
                    dialog.dismiss()
                    onBatchChanged?.invoke()
                } else toast(ctx,"暂存失败，请重试")
            }
        },dp(94),dp(38))
        footer.addView(label(if(editingDraft==null)"确认" else "确认这条",14,Color.WHITE,true).apply {
            gravity=Gravity.CENTER
            background=Ui.rounded(blue,16f)
            setOnClickListener {
                val values=readValues()
                if(pendingFare(values[3])) {
                    fields[3].requestFocus()
                    fields[3].error="请核实使用情况并选定一项"
                    return@setOnClickListener
                }
                val issue=TripRemarkParts.required(values[1],values[3],remarkInputs())
                if(issue!=null) {
                    val target=allFields[remarkIndices[issue.row]]
                    target.requestFocus()
                    target.error=issue.message
                    (ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                        .showSoftInput(target,InputMethodManager.SHOW_IMPLICIT)
                    return@setOnClickListener
                }
                val invalid=TripExport.missing(values)
                if(invalid!=null) {
                    fields[invalid].requestFocus()
                    fields[invalid].error="请填写"+TripExport.fields[invalid]
                    (ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                        .showSoftInput(fields[invalid],InputMethodManager.SHOW_IMPLICIT)
                    return@setOnClickListener
                }
                val incomplete=(7..8).firstOrNull { values[it].isNotBlank() &&
                    CardManufacturers.normalizedCode(values[it]).isEmpty() }
                if(incomplete!=null) {
                    fields[incomplete].requestFocus()
                    fields[incomplete].error="请输入4位十六进制代码"
                    return@setOnClickListener
                }
                if(values[11].isNotBlank()) {
                    val date=if(values[11].trim().length in setOf(8,10))TripExport.testDate(values[11]) else ""
                    if(date.isEmpty()) {
                        fields[11].requestFocus()
                        fields[11].error="请输入有效日期（YYYY-MM-DD）"
                        return@setOnClickListener
                    }
                    values[11]=date
                }
                confirmCopy(values)
            }
        },dp(78),dp(38))
        panel.addView(footer)
        panel.requestFocus()
        dialog.setContentView(panel)
        dialog.show()
        val metrics=ctx.resources.displayMetrics
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            // Keep the compact form stationary normally. Android pans to the focused field only while the keyboard is open.
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN or WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
            setLayout(minOf(dp(if(landscape)680 else 520),(metrics.widthPixels*.92).toInt()),WRAP_CONTENT)
        }
    }

    private fun activity(ctx:Context):MainActivity? = when(ctx) {
        is MainActivity -> ctx
        is ContextWrapper -> if(ctx.baseContext===ctx)null else activity(ctx.baseContext)
        else -> null
    }

    fun showBatch(ctx:Context) {
        val storage=prefs(ctx)
        val dialog=Dialog(ctx)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val blue=Color.parseColor("#175CCA")
        val ink=Color.parseColor("#142C47")
        val gray=Color.parseColor("#53677D")
        fun dp(n:Int)=Ui.dp(n.toFloat())
        fun label(text:String,size:Float,color:Int=ink,bold:Boolean=false)=Ui.text(ctx,text,size*2,color,bold)
        val layout=Ui.linear(ctx,true).apply {
            setPadding(dp(14),dp(10),dp(14),dp(10))
            background=Ui.rounded(Color.parseColor("#F2F6FC"),38f)
        }
        val header=Ui.linear(ctx,false).apply { gravity=Gravity.CENTER_VERTICAL }
        header.addView(label("面条站暂存列表",18f,ink,true),LinearLayout.LayoutParams(0,WRAP_CONTENT,1f))
        header.addView(label("×",21f,blue,true).apply {
            gravity=Gravity.CENTER
            contentDescription="关闭暂存列表"
            setOnClickListener { dialog.dismiss() }
        },dp(36),dp(36))
        layout.addView(header,MATCH_PARENT,WRAP_CONTENT)
        val count=label("",12f,gray).apply { setPadding(0,dp(4),0,dp(8)) }
        layout.addView(count,MATCH_PARENT,WRAP_CONTENT)
        val rows=Ui.linear(ctx,true)
        val scroll=ScrollView(ctx).apply { addView(rows,MATCH_PARENT,WRAP_CONTENT) }
        val listHeight=(ctx.resources.displayMetrics.heightPixels*.54f).toInt().coerceAtLeast(dp(120))
        layout.addView(scroll,MATCH_PARENT,listHeight)
        val footer=Ui.linear(ctx,false).apply { gravity=Gravity.END or Gravity.CENTER_VERTICAL }
        fun action(text:String,click:()->Unit)=label(text,13f,blue,true).apply {
            gravity=Gravity.CENTER; minimumHeight=dp(44); setOnClickListener { click() }
        }
        fun confirmBatch(forCsv:Boolean,refreshRows:()->Unit) {
            val drafts=TripExportBatch.load(storage)
            if(!TripExportBatch.canExport(drafts)) { toast(ctx,"请先确认列表中的每条记录");return }
            val text=if(forCsv)TripExportBatch.csv(drafts) else TripExportBatch.clipboard(drafts)
            val preview=ScrollView(ctx)
            preview.addView(label(text.removePrefix("\uFEFF"),13f).apply {
                setPadding(dp(16),dp(6),dp(16),dp(6));setTextIsSelectable(true)
            },MATCH_PARENT,WRAP_CONTENT)
            val capped=android.widget.FrameLayout(ctx).apply {
                addView(preview,MATCH_PARENT,minOf(dp(335),listHeight))
            }
            AlertDialog.Builder(ctx).setTitle(
                if(forCsv)"确认导出 CSV · ${drafts.size} 条" else "确认复制 · ${drafts.size} 条"
            ).setView(capped).setNegativeButton("返回核对",null)
                .setPositiveButton(if(forCsv)"导出 CSV" else "统一复制") { _,_->
                    if(forCsv) {
                        val a=activity(ctx)
                        if(a!=null)a.saveTripCsvDocument(drafts,refreshRows)
                        else toast(ctx,"无法打开保存窗口")
                    } else {
                        val ok=runCatching {
                            val c=checkNotNull(ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
                            c.setPrimaryClip(ClipData.newPlainText("交联面条站记录",text))
                        }.isSuccess
                        val message=when {
                            !ok -> "未能复制，请重试"
                            !TripExportBatch.removeExported(storage,drafts) -> "已复制，但未能移除暂存记录"
                            else -> "已复制 ${drafts.size} 条记录"
                        }
                        if(ok)refreshRows()
                        toast(ctx,message)
                    }
                }.show()
        }
        lateinit var refreshRows:()->Unit
        activity(ctx)?.tripExportEditsBackup?.let { files ->
            val backupMenu=label("备份与恢复",12f,blue,true).apply {
                gravity=Gravity.CENTER
                minimumHeight=dp(44)
                setOnClickListener {
                    AlertDialog.Builder(ctx).setTitle("面条站手动修改")
                        .setItems(arrayOf("备份手动修改","恢复手动修改")) { _, index ->
                            if(index==0)files.backup(ctx) else files.pickRestore(refreshRows)
                        }.setNegativeButton("取消",null).show()
                }
            }
            header.addView(backupMenu,1,LinearLayout.LayoutParams(dp(78),dp(44)))
        }
        val copy=action("统一复制"){confirmBatch(false,refreshRows)}
        val csv=action("导出 CSV"){confirmBatch(true,refreshRows)}
        footer.addView(copy,dp(90),dp(44));footer.addView(csv,dp(94),dp(44))
        layout.addView(footer,MATCH_PARENT,WRAP_CONTENT)
        fun render() {
            val drafts=TripExportBatch.load(storage)
            val confirmed=drafts.count { it.confirmed }
            count.text="共 ${drafts.size} 条 · 已确认 $confirmed · 待确认 ${drafts.size-confirmed}"
            val ready=TripExportBatch.canExport(drafts)
            listOf(copy,csv).forEach { it.isEnabled=ready; it.alpha=if(ready)1f else .38f }
            rows.removeAllViews()
            if(drafts.isEmpty())rows.addView(label("暂无暂存记录。可在单条表单中暂存，也可以在记录页多选后暂存。",13f,gray).apply {
                setPadding(dp(12),dp(22),dp(12),dp(10))
            },MATCH_PARENT,WRAP_CONTENT)
            drafts.forEach { d ->
                val f=d.fields
                val block=Ui.linear(ctx,false).apply {
                    gravity=Gravity.CENTER_VERTICAL
                    background=Ui.rounded(Color.WHITE,20f)
                    setPadding(dp(10),dp(4),dp(4),dp(4))
                }
                val details=Ui.linear(ctx,true).apply {
                    minimumHeight=dp(54);gravity=Gravity.CENTER_VERTICAL
                    addView(label(f[0].ifBlank { "未填写卡名" },14f,ink,true))
                    addView(label(listOf(if(d.confirmed)"已确认" else "待确认",f[1],f[2],f[11])
                        .filter(String::isNotBlank).joinToString(" · "),12f,gray))
                    contentDescription=(if(d.confirmed)"已确认" else "待确认")+"，点击查看或编辑"
                    setOnClickListener {
                        show(ctx,"","",f[0],f[1],f[2],f[3],f[5],f[7],f[8],storage,
                            editingDraft=d,onBatchChanged={ render() })
                    }
                }
                block.addView(details,LinearLayout.LayoutParams(0,WRAP_CONTENT,1f))
                block.addView(action("删除"){
                    AlertDialog.Builder(ctx).setTitle("删除这条暂存记录？")
                        .setMessage(listOf(f[0],f[1],f[2]).filter(String::isNotBlank).joinToString(" · "))
                        .setNegativeButton("取消",null).setPositiveButton("删除"){_,_->
                            if(TripExportBatch.remove(storage,d.id))render() else toast(ctx,"删除失败，请重试")
                        }.show()
                }.apply { contentDescription="删除 ${f[0]} 的暂存记录" },dp(55),dp(44))
                rows.addView(block,LinearLayout.LayoutParams(MATCH_PARENT,WRAP_CONTENT).apply { bottomMargin=dp(6) })
            }
        }
        refreshRows={ if(dialog.isShowing)render() }
        render()
        dialog.setContentView(layout)
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(minOf(dp(520),(ctx.resources.displayMetrics.widthPixels*.93).toInt()),WRAP_CONTENT)
        }
    }

}
