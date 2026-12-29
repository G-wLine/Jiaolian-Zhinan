package com.example.jiaolian

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.text.SpannableString
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.Window
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.activity.BackEventCompat
import androidx.activity.ComponentDialog
import androidx.activity.OnBackPressedCallback

/** Local, read-only transaction sheet. Switching tabs never sends another APDU. */
internal object TripDialog {
    data class CardField(val name:String,val value:CharSequence,val tint:Int?=null,
                         val marks:List<TripCardPack.Mark> = emptyList(),val key:String?=null)

    fun showApplications(ctx:Context,group:TripCardPack.Group,openCardInfo:Boolean=false,
                         savedKey:String?=null,startTab:Int?=null,
                         onAppSwitch:((CardPage)->Unit)?=null,
                         onAppNameToggle:((CardPage,Boolean)->Unit)?=null,
                         onAppNumberToggle:((CardPage,Boolean)->Unit)?=null, readLog:FeedbackReadLog?=null) {
        val app=group.active() ?: return
        val fields=app.fields.map { CardField(it.name,it.text(ctx),it.tint,it.marks.orEmpty(),it.key) }.toMutableList()
        if(app.page!=null && fields.none { it.key=="其他应用" || it.name=="其他应用" })
            fields.add(minOf(1,fields.size),CardField("其他应用",app.detectedOnly.orEmpty(),key="其他应用"))
        show(ctx,app.history,app.serial,app.issuerName,app.name,fields,app.officialName,openCardInfo=openCardInfo,
            nameChoice=app.names,group=group,savedKey=savedKey,startTab=startTab,
            onAppSwitch=onAppSwitch,onAppNameToggle=onAppNameToggle,onAppNumberToggle=onAppNumberToggle,readLog=readLog)
    }
    fun show(ctx:Context, history:TripHistory, cardNumber:String="", issuerName:String="",
             cardName:String="", cardFields:List<CardField> = emptyList(),
             officialCardName:String=cardName,openPack:Boolean=false,openCardInfo:Boolean=false,
             nameChoice:TripCardPack.Names?=null,group:TripCardPack.Group?=null,savedKey:String?=null,
             startTab:Int?=null,onAppSwitch:((CardPage)->Unit)?=null,
             onAppNameToggle:((CardPage,Boolean)->Unit)?=null,onAppNumberToggle:((CardPage,Boolean)->Unit)?=null, readLog:FeedbackReadLog?=null) {
        val dialog=ComponentDialog(ctx)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val ink=Color.parseColor("#142C47")
        val gray=Color.parseColor("#53677D")
        val blue=Color.parseColor("#175CCA")
        val green=Color.parseColor("#047765")
        fun dp(v:Int)=Ui.dp(v.toFloat())
        fun box(vertical:Boolean=false)=Ui.linear(ctx,vertical).apply {
            if(!vertical) gravity=Gravity.CENTER_VERTICAL
        }
        fun label(s:String,size:Int=13,color:Int=ink,bold:Boolean=false)=Ui.text(ctx,s,size*2f,color,bold).apply {
            setTextIsSelectable(true)
        }
        fun control(s:String,size:Int=13,color:Int=ink,bold:Boolean=false)=label(s,size,color,bold).apply {
            setTextIsSelectable(false)
        }
        fun View.pad(h:Int,v:Int)=setPadding(dp(h),dp(v),dp(h),dp(v))
        fun LinearLayout.flex(child:View)=addView(child,LinearLayout.LayoutParams(0,WRAP_CONTENT,1f))
        fun chip(s:String,bg:Int,fg:Int=Color.WHITE)=label(s,12,fg,true).apply {
            background=Ui.rounded(bg,12f)
            pad(8,4)
        }
        fun LinearLayout.space(v:Int)=addView(View(ctx),1,dp(v))
        val shell=box(true).apply {
            background=Ui.rounded(Color.parseColor("#F2F6FC"),38f)
            pad(15,12)
        }
        val pack=TripCardPack(ctx)
        val currentApp=group?.active()
        val packId=savedKey ?: pack.keyFor(group?.apps.orEmpty())
        val visibleCardName=cardName.ifBlank { if(openPack) "我的卡包" else issuerName.ifBlank { "交通卡" } }
        var names=nameChoice ?: TripCardPack.Names(visibleCardName,"")
        fun baseName()=names.value().ifBlank { visibleCardName }
        fun nickOrName()=pack.alias(packId).ifBlank(::baseName)
        var saveCard:()->Unit={}
        var numberView=currentApp?.number
        var selectedTab=startTab ?: if(openPack)0 else if(openCardInfo)2 else 1
        val initialTab=selectedTab
        val header=box()
        val headerName=label("",19,ink,true).apply {
            maxLines=2
            ellipsize=android.text.TextUtils.TruncateAt.END
        }
        val headerOriginal=label("",11,gray).apply {
            setSingleLine(true)
            ellipsize=android.text.TextUtils.TruncateAt.END
        }
        fun refreshTitle() {
            val original=baseName()
            val nickname=pack.alias(packId)
            headerName.text=nickname.ifBlank { original }
            val aliasShown=nickname.isNotEmpty() && nickname!=original
            headerOriginal.text=if(aliasShown)names.label()+"："+original else names.label()
            headerOriginal.visibility=if(!openPack && (aliasShown || names.sameValue())) View.VISIBLE else View.GONE
        }
        refreshTitle()
        header.flex(box(true).apply { addView(headerName); addView(headerOriginal) })
        fun editAlias(id:String,name:String,after:()->Unit) {
            if(id.isBlank())return
            val editor=android.widget.EditText(ctx).apply {
                hint="留空恢复原名"
                setSingleLine(true)
                filters=arrayOf(android.text.InputFilter.LengthFilter(40))
                setText(pack.alias(id))
                setSelection(length())
            }
            val form=box(true).apply { pad(20,0); addView(editor,MATCH_PARENT,WRAP_CONTENT) }
            android.app.AlertDialog.Builder(ctx).setTitle("修改卡片昵称").setMessage("原名称："+name)
                .setView(form).setNegativeButton("取消",null)
                .setPositiveButton("保存") { _,_->
                    if(pack.rename(id,editor.text.toString()))after()
                    else android.widget.Toast.makeText(ctx,"未能保存昵称",android.widget.Toast.LENGTH_SHORT).show()
                }.show()
        }
        fun toggleCardName() {
            names=names.copy(alternate=!names.alternate)
            currentApp?.page?.let { onAppNameToggle?.invoke(it,names.alternate) }
            refreshTitle()
        }
        val addCard=control("＋",20,blue,true).apply {
            contentDescription="添加到卡包"
            minimumWidth=dp(44)
            gravity=Gravity.CENTER
            pad(4,10)
            setOnClickListener {
                if(packId.isNotBlank() && group!=null && savedKey==null)saveCard()
            }
        }
        fun refreshAddCard() {
            val saved=pack.read().any { it.id==packId }
            addCard.text=if(saved)"↻" else "＋"
            addCard.contentDescription=if(saved)"更新卡包中的所有应用" else "添加到卡包"
            addCard.visibility=if(packId.isNotBlank() && group!=null && savedKey==null) View.VISIBLE else View.GONE
        }
        refreshAddCard()
        header.addView(addCard)
        val camera=android.widget.ImageView(ctx).apply {
            setImageResource(R.drawable.trip_screenshot)
            contentDescription="截图；长按选择记录"
            scaleType=android.widget.ImageView.ScaleType.CENTER
            visibility=View.GONE
        }
        header.addView(camera,dp(44),dp(44))
        val batch=android.widget.ImageView(ctx).apply {
            setImageResource(R.drawable.trip_tunionfans)
            contentDescription="交联面条站暂存列表"
            scaleType=android.widget.ImageView.ScaleType.FIT_CENTER
            pad(9,9)
            visibility=View.GONE
        }
        header.addView(batch,dp(44),dp(44))
        val compact=ctx.resources.configuration.screenWidthDp<380 || ctx.resources.configuration.fontScale>1.15f
        val backupAction=control(if(compact)"备份" else "备份与恢复",13,blue,true).apply {
            minimumHeight=dp(44)
            minimumWidth=dp(44)
            gravity=Gravity.CENTER
            contentDescription="备份与恢复"
            visibility=View.GONE
        }
        header.addView(backupAction)
        val feedback=control("反馈",13,blue,true).apply {
            gravity=Gravity.CENTER
            contentDescription="反馈"
            minimumHeight=dp(44)
            minimumWidth=dp(44)
        }
        header.addView(feedback)
        val more=control("⋯",19,blue,true).apply {
            gravity=Gravity.CENTER
            contentDescription="更多操作"
            visibility=View.GONE
        }
        header.addView(more,dp(44),dp(44))
        var endSelection:()->Boolean={false}
        header.addView(control("×",22,blue,true).apply {
            contentDescription="关闭记录页"
            minimumWidth=dp(44)
            gravity=Gravity.CENTER
            pad(4,10)
            setOnClickListener { if(!endSelection())dialog.dismiss() }
        })
        shell.addView(header)
        val tabs=box().apply {
            background=Ui.rounded(Color.parseColor("#E0E8F4"),21f)
            pad(3,3)
        }
        val buttons=listOf(control("我的卡包",13,blue,true),control("卡内记录",13,blue,true),
            control("卡片信息",13,blue,true),control("优惠信息",13,blue,true))
        buttons[1].contentDescription="卡内记录 "+history.count
        buttons.forEach { it.gravity=Gravity.CENTER; it.pad(3,10); tabs.flex(it) }
        shell.addView(tabs)
        shell.space(6)
        val list=box(true)
        val screenshotRows=mutableListOf<TripScreenshot.Row>()
        val feedbackRows=mutableMapOf<View,Triple<String,String,String>>()
        data class ScreenshotGroup(val all:List<TripScreenshot.Row>,val combined:TripScreenshot.Row)
        val screenshotGroups=mutableListOf<ScreenshotGroup>()
        data class ExportAction(val id:String,val title:String,val values:()->List<String>,val open:()->Unit)
        val exportActions=mutableMapOf<View,MutableList<ExportAction>>()
        val exportButtons=mutableListOf<View>()
        val selection=linkedSetOf<View>()
        var choosing=false
        fun resetBackPreview() {
            shell.translationX=0f
            shell.alpha=1f
            shell.scaleX=1f
            shell.scaleY=1f
        }
        val backCallback=object:OnBackPressedCallback(true) {
            override fun handleOnBackStarted(backEvent:BackEventCompat) = handleOnBackProgressed(backEvent)
            override fun handleOnBackProgressed(backEvent:BackEventCompat) {
                val progress=backEvent.progress.coerceIn(0f,1f)
                val edge=if(backEvent.swipeEdge==BackEventCompat.EDGE_RIGHT) -1f else 1f
                val factor=if(choosing) .25f else 1f
                shell.translationX=shell.width*.20f*progress*edge*factor
                shell.alpha=1f-.55f*progress*factor
                shell.scaleX=1f-.06f*progress*factor
                shell.scaleY=shell.scaleX
            }
            override fun handleOnBackCancelled() = resetBackPreview()
            override fun handleOnBackPressed() {
                resetBackPreview()
                if(choosing) endSelection() else dialog.dismiss()
            }
        }
        dialog.onBackPressedDispatcher.addCallback(dialog,backCallback)
        val selectedTint=Color.parseColor("#DFECFF")
        val selectionBackgrounds=mutableMapOf<View,android.graphics.drawable.Drawable?>()
        fun headerActions() {
            val records=selectedTab==1
            val overflow=records && compact && !choosing
            more.visibility=if(overflow)View.VISIBLE else View.GONE
            if(overflow || choosing)addCard.visibility=View.GONE
            camera.visibility=if(records && history.count>0)View.VISIBLE else View.GONE
            batch.visibility=if(records && !overflow)View.VISIBLE else View.GONE
            feedback.text=if(records)"" else "反馈"
            feedback.setCompoundDrawablesWithIntrinsicBounds(if(records)R.drawable.trip_feedback else 0,0,0,0)
            feedback.gravity=Gravity.CENTER
            feedback.pad(if(records)11 else 4,0)
        }
        more.setOnClickListener {
            val entries=mutableListOf<Pair<String,View>>()
            if(packId.isNotBlank() && group!=null && savedKey==null)
                entries.add(addCard.contentDescription.toString() to addCard)
            entries.add("面条站暂存列表" to batch)
            android.app.AlertDialog.Builder(ctx).setItems(entries.map { it.first }.toTypedArray()) { _,i->
                entries[i].second.performClick()
            }.show()
        }
        fun refreshSelection() {
            headerName.text="已选 "+selection.size+" 条"
            val canAct=selection.isNotEmpty()
            camera.isEnabled=canAct
            batch.isEnabled=canAct
            camera.alpha=if(canAct)1f else 0.45f
            batch.alpha=camera.alpha
        }
        fun showSelection(view:View,selected:Boolean) {
            if(selected) {
                selectionBackgrounds[view]=view.background
                view.background=Ui.rounded(selectedTint,20f)
            } else if(selectionBackgrounds.containsKey(view)) {
                view.background=selectionBackgrounds.remove(view)
            }
            view.scaleX=if(selected)0.98f else 1f
            view.scaleY=view.scaleX
            if(android.os.Build.VERSION.SDK_INT>=30) view.stateDescription=if(selected)"已选中" else null
        }
        fun toggleSelection(view:View) {
            if(!choosing)return
            val selected=if(selection.remove(view))false else selection.add(view)
            showSelection(view,selected)
            refreshSelection()
        }
        // Keep the record itself as the touch target during selection, including its labels and icons.
        class RecordBlock:LinearLayout(ctx) {
            var isRecord=false
            init { orientation=VERTICAL }
            override fun onInterceptTouchEvent(event:android.view.MotionEvent):Boolean =
                (isRecord && choosing) || super.onInterceptTouchEvent(event)
            override fun performClick():Boolean {
                if(isRecord && choosing) {
                    toggleSelection(this)
                    return true
                }
                return super.performClick()
            }
        }
        endSelection={
            val wasChoosing=choosing
            if(wasChoosing) {
                choosing=false
                selection.toList().forEach { showSelection(it,false) }
                selection.clear()
                exportButtons.forEach { it.isEnabled=true }
                camera.isEnabled=true
                batch.isEnabled=true
                camera.alpha=1f
                batch.alpha=1f
                camera.contentDescription="截图；长按选择记录"
                batch.contentDescription="交联面条站暂存列表"
                refreshTitle()
                refreshAddCard()
                headerActions()
            }
            wasChoosing
        }
        fun startSelection(initial:View?=null) {
            if(choosing || screenshotRows.isEmpty())return
            choosing=true
            headerActions()
            if(initial!=null) {
                selection.add(initial)
                showSelection(initial,true)
            }
            headerOriginal.visibility=View.GONE
            addCard.visibility=View.GONE
            camera.contentDescription="截图已选记录"
            batch.contentDescription="暂存已选记录到交联面条站"
            exportButtons.forEach { it.isEnabled=false }
            refreshSelection()
        }
        fun shot(view:RecordBlock,summary:String,date:String,time:String,stamp:String,feedbackLabel:String, feedbackRegion:String="", feedbackDate:String=date) {
            feedbackRows[view]=Triple(feedbackLabel,feedbackRegion,feedbackDate)
            screenshotRows.add(TripScreenshot.Row(view,listOf(date,time,summary).filter(String::isNotBlank).joinToString("  "),date,stamp))
            view.isRecord=true
            view.isClickable=true
            view.setOnLongClickListener {
                if(choosing) toggleSelection(view) else startSelection(view)
                true
            }
        }
        fun orderedShots()=screenshotRows.sortedByDescending { it.stamp }
        fun takeShot(rows:List<TripScreenshot.Row>) {
            val groups=screenshotGroups.filter { group->group.all.all { it in rows } }
            val grouped=groups.flatMap { it.all }.toSet()
            val output=(rows.filterNot { it in grouped }+groups.map { it.combined }).sortedByDescending { it.stamp }
            TripScreenshot.show(ctx,nickOrName(),list.width,output)
        }
        camera.setOnClickListener {
            val rows=orderedShots().filter { !choosing || it.view in selection }
            endSelection()
            // Capture the normal record styling, not the selection highlight.
            list.post { takeShot(rows) }
        }
        camera.setOnLongClickListener { startSelection(); true }
        feedback.setOnClickListener {
            val source=FeedbackSource.forCardTab(selectedTab)
            if(selectedTab!=1 || screenshotRows.isEmpty()) {
                IssueFeedback.show(ctx,source,readLog=readLog)
            } else if(choosing && selection.isNotEmpty()) {
                val picked=orderedShots().filter { it.view in selection }
                val reports=picked.mapNotNull { feedbackRows[it.view] }
                val details=buildList {
                    val single=reports.singleOrNull()
                    single?.second?.takeIf(String::isNotBlank)?.let { add("- 涉及地区／系统：$it") }
                    single?.third?.takeIf(String::isNotBlank)?.let { add("- 发生日期：$it") }
                    reports.forEach { add("- "+it.first) }
                }.joinToString("\n")
                IssueFeedback.show(ctx,source,details,readLog)
            } else if(!choosing) {
                android.app.AlertDialog.Builder(ctx).setTitle("选择反馈范围")
                    .setItems(arrayOf("不附记录","手动选择记录")) { _,which ->
                        if(which==0) IssueFeedback.show(ctx,source,readLog=readLog)
                        else {
                            startSelection()
                            android.widget.Toast.makeText(ctx,"点选要反馈的记录，再点「反馈」",android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }.show()
            } else {
                android.widget.Toast.makeText(ctx,"请选择要反馈的记录",android.widget.Toast.LENGTH_SHORT).show()
            }
        }
        batch.setOnClickListener {
            if(!choosing) TripExportDialog.showBatch(ctx)
            else {
                val selected=orderedShots().filter { it.view in selection }
                val exports=selected.flatMap { exportActions[it.view].orEmpty() }.distinctBy { it.id }
                val saved=exports.count { TripExportDialog.stage(ctx,it.id,it.values(),currentApp?.exportAnomaly,(history.wuhanVirtual || TripVirtualWalletCards.isPublishedVariant(cardNumber,officialCardName))) }
                val skipped=selected.count { it.view !in exportActions }
                val failed=exports.size-saved
                endSelection()
                val message=listOfNotNull("已暂存 $saved 条", if(skipped>0)"$skipped 条不支持导出" else null,
                    if(failed>0)"$failed 条暂存失败" else null).joinToString("，")
                android.widget.Toast.makeText(ctx,message,android.widget.Toast.LENGTH_SHORT).show()
                TripExportDialog.showBatch(ctx)
            }
        }
        val scroll=ScrollView(ctx).apply { addView(list); isVerticalScrollBarEnabled=false }
        shell.addView(scroll,LinearLayout.LayoutParams(MATCH_PARENT,0,1f))
        fun card(container:LinearLayout=list)=RecordBlock().apply {
            background=Ui.rounded(Color.WHITE,26f)
            pad(13,13)
            container.addView(this,MATCH_PARENT,WRAP_CONTENT)
            container.space(10)
        }
        fun railAcross(content:View,color:Int?):LinearLayout=box().apply {
            val rail=android.widget.FrameLayout(ctx)
            if(color!=null)rail.addView(View(ctx).apply { setBackgroundColor(color) },
                android.widget.FrameLayout.LayoutParams(dp(2),MATCH_PARENT,Gravity.CENTER_HORIZONTAL))
            addView(rail,dp(18),MATCH_PARENT)
            flex(content)
        }
        fun expand(block:LinearLayout,raw:String,trigger:View=block,
                   timelineAxis:Boolean=false,continuationColor:Int?=null,
                   cardSections:MutableList<() -> Boolean>?=null,onExpanded:((Boolean)->Unit)?=null) {
            if(raw.isBlank())return
            val detail=label(raw,13,gray).apply {
                setPadding(if(timelineAxis)dp(9) else 0,dp(10),0,0)
                setLineSpacing(dp(3).toFloat(),1f)
            }
            // Same axis width and center as the stop above. Its height follows the expanded text.
            val expansion:View=if(timelineAxis)railAcross(detail,continuationColor) else detail
            expansion.visibility=View.GONE
            block.addView(expansion,MATCH_PARENT,WRAP_CONTENT)
            fun setExpanded(open:Boolean) {
                expansion.visibility=if(open) View.VISIBLE else View.GONE
                trigger.isSelected=open
                onExpanded?.invoke(open)
            }
            cardSections?.add {
                val wasOpen=expansion.visibility==View.VISIBLE
                if(wasOpen)setExpanded(false)
                wasOpen
            }
            val toggle=View.OnClickListener {
                if(cardSections==null) setExpanded(expansion.visibility!=View.VISIBLE)
                else if(cardSections.map { close->close() }.none { it })setExpanded(true)
            }
            trigger.setOnClickListener(toggle)
            if(detail !== expansion)expansion.setOnClickListener(toggle)
        }
        val notePrefs=ctx.getSharedPreferences("trip_remarks_local_v1",Context.MODE_PRIVATE)
        val sessionNotes=mutableMapOf<String,String>()
        val cardIdentity=cardNumber.trim().uppercase(java.util.Locale.ROOT)
            .takeIf { it.matches(Regex("[0-9A-F]{8,32}")) && it.any { char->char!='0' } }.orEmpty()
        val exportCardKey=currentApp?.let { TripCardPack.scopedKey(it) } ?: cardIdentity.ifBlank { packId }
            .ifBlank { java.util.UUID.randomUUID().toString() }
        val exportPrefs=ctx.getSharedPreferences("trip_export_local_v1",Context.MODE_PRIVATE)
        fun meta(name:String)=cardFields.firstOrNull { it.name==name }?.value?.toString()
            ?.takeUnless { it in setOf("—","未知","未核实","无","未读到") }.orEmpty()
        fun exportAction(row:View,recordKey:String,system:String,place:String,fare:String,
                         city:String="",approvalEvidence:Boolean=false,terminal:String="",
                         transactionDate:String="",chargeAmount:String="",title:String="",note:()->String) {
            val id=TripExportBatch.stableId(exportCardKey,recordKey)
            exportActions.getOrPut(row) { mutableListOf() }.add(ExportAction(id,title,{
                TripExportDialog.seed(ctx,city,cardNumber,officialCardName,system,place,fare,note(),
                    meta("卡片厂商"),meta("芯片厂商"),exportPrefs,approvalEvidence,terminal,transactionDate,history.issuerCity,chargeAmount,
                    manufacturersLocked=(history.wuhanVirtual || TripVirtualWalletCards.isPublishedVariant(cardNumber,officialCardName)))
            },{
                TripExportDialog.show(ctx,city,cardNumber,officialCardName,system,place,fare,note(),
                    meta("卡片厂商"),meta("芯片厂商"),exportPrefs,approvalEvidence,terminal,transactionDate,history.issuerCity,chargeAmount,draftId=id,anomaly=currentApp?.exportAnomaly,
                    manufacturersLocked=(history.wuhanVirtual || TripVirtualWalletCards.isPublishedVariant(cardNumber,officialCardName)))
            }))
        }
        fun addExportButton(row:View,footer:LinearLayout) {
            val actions=exportActions[row].orEmpty()
            if(actions.isEmpty())return
            val shortcut=android.widget.ImageView(ctx).apply {
                contentDescription=if(actions.size==1)"打开交联面条站导出窗口" else "选择要复制的进出场记录"
                setImageResource(R.drawable.trip_tunionfans)
                scaleType=android.widget.ImageView.ScaleType.FIT_CENTER
                pad(9,9)
                setOnClickListener {
                    if(actions.size==1) actions.single().open()
                    else android.app.AlertDialog.Builder(ctx).setTitle("选择要复制的记录")
                        .setItems(actions.map { it.title }.toTypedArray()) { _,index->actions[index].open() }
                        .show()
                }
            }
            footer.addView(shortcut,dp(42),dp(42))
            exportButtons.add(shortcut)
        }
        fun addExport(row:View,recordKey:String,footer:LinearLayout,system:String,place:String,fare:String,
                      city:String="",approvalEvidence:Boolean=false,terminal:String="",
                      transactionDate:String="",chargeAmount:String="",note:()->String) {
            exportAction(row,recordKey,system,place,fare,city,approvalEvidence,terminal,transactionDate,chargeAmount,note=note)
            addExportButton(row,footer)
        }
        fun normalizedRaw(raw:String):String {
            val normalized=Regex("(?m)^SFI 0x1E [\\s\\S]*?(?=^SFI |\\z)").find(raw)?.value
                ?: raw.substringBefore("\nSFI ")
            return normalized.replace(Regex("(?m)^余额 .*$"),"")
                .replace(Regex("(?m)^(交易金额|出闸交易金额) .* \\(([0-9A-F]{8})\\)$")) {
                    it.groupValues[1]+" "+it.groupValues[2]
                }.replace(Regex("\\([^()]*\\)"),"").trim()
        }
        fun exportRecordKey(stamp:String,raw:String,terminal:String):String {
            val evidence=normalizedRaw(raw).lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .joinToString("\n")
            return listOf(stamp,terminal,evidence).joinToString("|")
        }
        var cancelActiveRemark:(()->Unit)?=null
        fun remarkEditor(footer:LinearLayout,tray:LinearLayout,stamp:String,code:String,raw:String,onNote:((()->String)->Unit)?=null):Boolean {
            if(raw.isBlank())return false
            val recordKey=normalizedRaw(raw)
            val fingerprint=listOf(cardIdentity,stamp,code,recordKey).joinToString("|")
            val key=java.security.MessageDigest.getInstance("SHA-256").digest(fingerprint.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it.toInt() and 255) }
            var note=if(cardIdentity.isEmpty())sessionNotes[key].orEmpty() else notePrefs.getString(key,"").orEmpty()
            onNote?.invoke { note }
            val remarkButton=control("🗒️",16,blue).apply {
                gravity=Gravity.CENTER
                contentDescription="编辑这条记录的备注"
            }
            footer.addView(remarkButton,dp(38),dp(40))
            val inputArea=tray.apply { setPadding(dp(2),0,0,0) }
            val editor=android.widget.EditText(ctx).apply {
                setSingleLine(true)
                hint="添加备注"
                contentDescription="交易备注"
                textSize=13f
                filters=arrayOf(android.text.InputFilter.LengthFilter(80))
                imeOptions=android.view.inputmethod.EditorInfo.IME_ACTION_DONE
            }
            val preview=label(note,12,ink).apply {
                maxLines=2
                ellipsize=android.text.TextUtils.TruncateAt.END
            }
            val save=control("保存",12,blue,true).apply { pad(4,6) }
            inputArea.flex(preview)
            inputArea.flex(editor)
            inputArea.addView(save)
            fun closed() {
                tray.visibility=if(note.isBlank())View.GONE else View.VISIBLE
                preview.text=note
                preview.visibility=if(note.isBlank()) View.GONE else View.VISIBLE
                editor.visibility=View.GONE
                save.visibility=View.GONE
                cancelActiveRemark=null
            }
            tray.visibility=if(note.isBlank())View.GONE else View.VISIBLE
            preview.visibility=if(note.isBlank())View.GONE else View.VISIBLE
            editor.visibility=View.GONE
            save.visibility=View.GONE
            fun done() {
                note=editor.text.toString().trim()
                if(cardIdentity.isEmpty()) {
                    if(note.isBlank())sessionNotes.remove(key) else sessionNotes[key]=note
                } else notePrefs.edit().apply {
                    if(note.isBlank())remove(key) else putString(key,note)
                }.apply()
                (ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)
                    ?.hideSoftInputFromWindow(editor.windowToken,0)
                closed()
            }
            save.setOnClickListener { done() }
            editor.setOnEditorActionListener { _,action,_ ->
                if(action==android.view.inputmethod.EditorInfo.IME_ACTION_DONE){done();true}else false
            }
            remarkButton.setOnClickListener {
                if(editor.visibility==View.VISIBLE)return@setOnClickListener
                cancelActiveRemark?.invoke()
                tray.visibility=View.VISIBLE
                cancelActiveRemark=::closed
                preview.visibility=View.GONE
                editor.visibility=View.VISIBLE
                save.visibility=View.VISIBLE
                editor.setText(note)
                editor.setSelection(editor.length())
                editor.requestFocus()
                editor.post {
                    (ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)
                        ?.showSoftInput(editor,android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
                }
            }
            return true
        }
        fun amount(text:String,credit:Boolean)=label(if(credit && text.startsWith("¥")) "+$text" else text,
            if(text=="未核实") 14 else 19,if(credit) green else ink,true)
        fun View.explainBadge(meaning:String) {
            contentDescription=meaning
            (this as? android.widget.TextView)?.setTextIsSelectable(false)
            setOnClickListener {
                android.app.AlertDialog.Builder(ctx)
                    .setTitle("标识说明").setMessage(meaning).setPositiveButton("确定",null).show()
            }
        }
        fun actionIcon(res:Int,color:Int,description:String)=android.widget.ImageView(ctx).apply {
            background=Ui.rounded(color,12f)
            setImageResource(res)
            setPadding(dp(5),dp(5),dp(5),dp(5))
            contentDescription=description
        }
        fun badgeStrip(items:List<TripBadges.Badge>)=box().apply {
            items.forEach { item ->
                addView(label(item.glyph,12,ink).apply {
                    pad(2,0)
                    explainBadge(item.meaning)
                })
            }
        }
        fun balanceCell(value:String)=box().apply {
            val displayBalance=value.takeIf { it.startsWith("¥") || it.startsWith("-¥") }
            if(displayBalance==null) {
                visibility=View.GONE
                return@apply
            }
            addView(label("💰",12,ink).apply {
                pad(3,0)
                explainBadge("交易后余额")
            })
            addView(label(displayBalance,13,gray).apply {
                contentDescription="交易后余额 "+displayBalance
                setSingleLine(true)
            })
        }
        // Status signs live on the record's existing second line, never on their own line.
        fun addInlineStatus(row:LinearLayout,badges:List<TripBadges.Badge>,compact:Boolean=false) {
            if(badges.isEmpty())return
            val status=badgeStrip(badges)
            row.addView(object:android.widget.HorizontalScrollView(ctx) {
                override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int) {
                    val available=View.MeasureSpec.getSize(widthMeasureSpec)
                    val cap=minOf(dp(if(compact)70 else 122),ctx.resources.displayMetrics.widthPixels/3)
                    val width=if(View.MeasureSpec.getMode(widthMeasureSpec)==View.MeasureSpec.UNSPECIFIED)cap else minOf(cap,available)
                    super.onMeasure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.AT_MOST),heightMeasureSpec)
                }
            }.apply {
                isHorizontalScrollBarEnabled=false
                addView(status,WRAP_CONTENT,WRAP_CONTENT)
            },WRAP_CONTENT,WRAP_CONTENT)
        }
        fun timeline(point:TripPoint,index:Int,count:Int,color:Int,headingCity:String,mode:Int,supplement:Boolean,
                     transferAction:String="",terminalLocation:String="",badges:List<TripBadges.Badge>?=null,
                     linkedAmount:String="",axisColor:Int=color):LinearLayout {
            val row=box()
            val axis=box(true).apply { gravity=Gravity.CENTER_HORIZONTAL }
            fun stem(enabled:Boolean)=axis.addView(View(ctx).apply { if(enabled) setBackgroundColor(axisColor) },
                LinearLayout.LayoutParams(dp(2),0,1f))
            stem(index>0)
            val gate=when(point.role) {
                "进站","上车"->R.drawable.trip_enter
                "出站","下车"->R.drawable.trip_exit
                else->null
            }
            val pictogram=TripModeIcon.forPoint(mode,point)
            when {
                transferAction.isNotBlank() -> {
                    val icon=when(transferAction) {"新卡发行"->R.drawable.trip_new_card; "其他"->0; else->R.drawable.trip_topup}
                    if(icon!=0)axis.addView(actionIcon(icon,if(transferAction=="新卡发行")blue else green,transferAction),dp(18),dp(18))
                    else axis.addView(chip("·",gray).apply { gravity=Gravity.CENTER; pad(0,0) },dp(18),dp(18))
                }
                supplement -> axis.addView(android.widget.ImageView(ctx).apply {
                    background=Ui.rounded(Color.parseColor("#BC2337"),6f)
                    setImageResource(R.drawable.trip_supplement)
                    setPadding(dp(2),dp(2),dp(2),dp(2))
                    explainBadge("补票")
                },dp(16),dp(16))
                point.wushiGate!=null -> axis.addView(label(WushiRail.GLYPH,12,ink).apply {
                    gravity=Gravity.CENTER
                    setSingleLine(true)
                    explainBadge("城际铁路")
                },dp(18),WRAP_CONTENT)
                pictogram.vending -> axis.addView(android.widget.ImageView(ctx).apply {
                    setImageResource(R.drawable.trip_vending)
                    setColorFilter(color)
                    contentDescription=pictogram.meaning
                    explainBadge(pictogram.meaning)
                },dp(18),dp(18))
                point.brt && !point.jinhuaBrt -> axis.addView(android.widget.ImageView(ctx).apply {
                    setImageResource(R.drawable.trip_brt)
                    setColorFilter(color)
                    contentDescription="BRT"
                },dp(16),dp(16))
                else -> axis.addView(label(pictogram.glyph,12,ink).apply {
                    gravity=Gravity.CENTER
                    setSingleLine(true)
                    explainBadge(pictogram.meaning)
                },dp(18),WRAP_CONTENT)
            }
            stem(index<count-1)
            row.addView(axis,dp(18),MATCH_PARENT)
            val stop=box(true).apply {
                pad(9,7)
                val place=box()
                val transferLabel=transferAction.takeIf(String::isNotBlank)?.let {
                    label(it,13,ink,true).apply { setPadding(0,0,dp(5),0) }
                }
                if(transferLabel!=null)place.addView(transferLabel)
                val stationName=point.station.ifBlank { terminalLocation }
                val routeInRow=!point.jinhuaBrt && point.route.isNotBlank()
                if(routeInRow) {
                    val lineColor=Transport.color(point.code,point.route,mode)?.let(Color::parseColor) ?: ink
                    place.addView(label(point.route,if(stationName.isBlank())16 else 13,lineColor,true).apply {
                        setSingleLine(true)
                        ellipsize=android.text.TextUtils.TruncateAt.END
                        if(stationName.isNotBlank())maxWidth=dp(115)
                        if(stationName.isNotBlank())setPadding(0,0,dp(6),0)
                    })
                }
                if(stationName.isNotBlank()) {
                    val station=label(stationName,16,ink,true).apply {
                        // Keep the dictionary value unchanged for lookup and export.
                        val (name,suffix)=TripExport.stationParts(stationName)
                        if(name.isNotBlank() && suffix.isNotEmpty()) {
                            text=SpannableString("$name $suffix").apply {
                                setSpan(RelativeSizeSpan(0.75f),name.length+1,length,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                            }
                        }
                        setSingleLine(true)
                        ellipsize=android.text.TextUtils.TruncateAt.END
                    }
                    place.addView(station)
                    if(gate!=null) {
                        place.addView(android.widget.ImageView(ctx).apply {
                            setImageResource(gate)
                            setPadding(dp(3),dp(2),dp(1),dp(2))
                            explainBadge(point.role)
                        },dp(16),dp(16))
                    }
                    val gateNumber=point.wushiGate?.let { label(it,12,gray).apply {
                        setSingleLine(true)
                        setPadding(dp(3),0,0,0)
                        place.addView(this)
                    } }
                    place.addOnLayoutChangeListener { _,left,_,right,_,_,_,_,_ ->
                        val lineWidth=(transferLabel?.measuredWidth ?: 0)+if(routeInRow)place.getChildAt(if(transferLabel==null)0 else 1).measuredWidth else 0
                        val available=(right-left-lineWidth-(if(gate!=null)dp(16) else 0)-(gateNumber?.measuredWidth ?: 0)).coerceAtLeast(1)
                        if(station.maxWidth!=available)station.maxWidth=available
                    }
                } else if(gate!=null) {
                    place.addView(android.widget.ImageView(ctx).apply {
                        setImageResource(gate)
                        explainBadge(point.role)
                    },dp(14),dp(14))
                }
                if(place.childCount>0)addView(place,MATCH_PARENT,WRAP_CONTENT)
                if(count>1 && point.city.isNotBlank() && point.city!=headingCity)addView(label(point.city,12,gray))
            }
            row.flex(stop)
            // Only the place column shrinks; the status strip cannot move the time off the right edge.
            if(linkedAmount.isNotBlank())row.addView(label(linkedAmount,11,ink,true).apply {
                setSingleLine(true)
                setPadding(dp(4),0,dp(4),0)
            },WRAP_CONTENT,WRAP_CONTENT)
            if(!badges.isNullOrEmpty())addInlineStatus(row,badges,compact=linkedAmount.isNotBlank())
            val timeLabel=label(point.time,13,gray).apply { setSingleLine(true) }
            if(!badges.isNullOrEmpty() && linkedAmount.isBlank())timeLabel.setPadding(dp(6),0,0,0)
            row.addView(timeLabel,WRAP_CONTENT,WRAP_CONTENT)
            return row
        }
        val issuerBrand=Transport.issuerBrand(issuerName)
        fun issuerHeading(row:LinearLayout) {
            val mark=issuerBrand?.let { runCatching {
                val bytes=android.util.Base64.decode(it.logo,android.util.Base64.DEFAULT)
                android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.size)
            }.getOrNull() }
            if(mark!=null) {
                row.addView(android.widget.ImageView(ctx).apply {
                    setImageBitmap(mark)
                    if(issuerName=="杭州市民卡") {
                        background=Ui.rounded(Color.WHITE,7f)
                        clipToOutline=true
                    }
                },LinearLayout.LayoutParams(dp(27),dp(27)).apply { marginEnd=dp(5) })
            }
            row.flex(label(issuerName.ifBlank { "发卡单位未核实" },15,
                issuerBrand?.let { Color.parseColor(it.color) } ?: ink,true).apply {
                setSingleLine(true)
                ellipsize=android.text.TextUtils.TruncateAt.END
            })
        }
        fun showJourney(item:Journey,group:LinearLayout?=null,axisOffset:Int=0,axisSize:Int=item.points.size,groupColor:Int?=null,groupTotal:String="",groupOverstay:Boolean=false,updateReason:TripRailUpdates.Reason?=null) {
            val color=when(item.mode) { 2 -> green; 1,10,13 -> blue; else -> Color.parseColor("#6442AF") }
            val point=item.points.first()
            val linked=group!=null
            val block=if(group==null)card() else RecordBlock().apply {
                setBackgroundColor(Color.WHITE)
                group.addView(this,MATCH_PARENT,WRAP_CONTENT)
            }
            shot(block,listOf(item.title,point.route,point.station,item.amount).filter(String::isNotBlank).joinToString(" "),point.date,point.time,item.stamp,listOf(item.title,point.city,point.route,point.station).filter(String::isNotBlank).joinToString(" · "),point.city,item.points.map { it.date }.distinct().singleOrNull().orEmpty())
            val cardSections=mutableListOf<() -> Boolean>()
            val detailHint=control("点击展开明细",12,gray).apply { setSingleLine(true) }
            val footer=box()
            val remarkTray=box().apply { visibility=View.GONE }
            detailHint.visibility=if(item.raw.isNotBlank() || item.processRaw.isNotBlank() || item.points.any { it.raw.isNotBlank() })View.VISIBLE else View.GONE
            if(detailHint.visibility==View.VISIBLE)footer.addView(detailHint)
            var currentNote:()->String={""}
            var firstDetail:View?=null
            fun updateHint(open:Boolean) {
                detailHint.text=if(open) "点击隐藏明细" else "点击展开明细"
            }
            val heading=box()
            val brand=Transport.brand(point,item.mode)
            val logo=brand?.let {
                val bytes=android.util.Base64.decode(it.logo,android.util.Base64.DEFAULT)
                android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.size)
            }
            val brandColor=brand?.let { Color.parseColor(it.color) } ?: color
            val axisColor=groupColor ?: brandColor
            val afterMember=axisColor.takeIf { linked && axisOffset+item.points.size<axisSize }
            val supplement=item.action=="补票"
            val issuerTerminal=Transport.issuerTerminalLocation(issuerName,item.walletTerminal)
            if(detailHint.visibility==View.VISIBLE && item.walletCode!="02" && item.action!="充值") {
                TripExport.journeyEndpoints(item).forEach { endpoint->
                    val p=endpoint.point
                    val terminal=endpoint.terminal
                    if(TripExport.ownTerminal(terminal) || Transport.issuerTerminalLocation(issuerName,terminal)!=null)
                        return@forEach
                    val brandName=Transport.brand(p,item.mode)?.label.orEmpty()
                    val system=TripExport.siteSystem(p.code,item.mode,p.brt || p.jinhuaBrt,endpoint.systemAction,brandName,p.route)
                    val place=TripExport.recordPlace(p.station,p.route,p.jinhuaBrt,terminal)
                    val title=listOf(endpoint.role,if(p.jinhuaBrt) p.station else place,p.time).filter(String::isNotBlank).joinToString("  ")
                    val key=exportRecordKey(endpoint.stamp,endpoint.raw,terminal)
                    exportAction(block,if(endpoint.linkedEntry)key+"|"+endpoint.role else key,
                        system,place,TripExport.fare(endpoint.amount,endpoint.role,endpoint.credit,endpoint.entryRecorded),
                        p.code,endpoint.approvalEvidence,terminal,
                        TripExport.testDate(p.date).ifBlank { endpoint.stamp },endpoint.amount,title) {
                        TripRailUpdates.withRemark(TripExport.recordRemark(p.station,currentNote(),p.jinhuaBrt),
                            updateReason.takeUnless { endpoint.linkedEntry })
                    }
                }
                addExportButton(block,footer)
            }
            remarkEditor(footer,remarkTray,item.stamp,"",item.raw,onNote={ currentNote=it })
            val transferAction=if(item.walletCode=="02" || item.action=="充值")when {
                item.badgeEvidence.newCard -> "新卡发行"
                item.walletOther -> "其他"
                else -> issuerTerminal ?: "圈存"
            } else ""
            val newCard=item.badgeEvidence.newCard
            val actionIconId=if(newCard)R.drawable.trip_new_card else if(supplement || item.walletOther)0 else TripBadges.actionIcon(item.action)
            if(transferAction.isNotEmpty() || issuerTerminal!=null) {
                issuerHeading(heading)
            } else if(actionIconId!=0) {
                heading.addView(actionIcon(actionIconId,if(newCard)blue else brandColor,if(newCard)"新卡发行" else item.action),dp(30),dp(30))
                heading.flex(label(if(newCard)"新卡发行" else brand?.label ?: item.title,14,if(newCard)ink else brandColor,true).apply {
                    pad(5,0)
                    setSingleLine(true)
                    ellipsize=android.text.TextUtils.TruncateAt.END
                })
            } else if(item.points.any { it.wushiGate!=null }) {
                heading.addView(android.widget.ImageView(ctx).apply {
                    setImageResource(R.drawable.trip_xincheng_express)
                    scaleType=android.widget.ImageView.ScaleType.FIT_CENTER
                    contentDescription="新城快线"
                },dp(112),dp(36))
                heading.flex(View(ctx))
            } else if(logo!=null && brand!=null) {
                val mark=if(brand.blendWhite) object:View(ctx) {
                    private val paint=android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG).apply {
                        // Multiply draws the source white as a no-op over the current card color.
                        if(android.os.Build.VERSION.SDK_INT>=29) blendMode=android.graphics.BlendMode.MULTIPLY
                        else xfermode=android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DARKEN)
                    }
                    private val bitmap:android.graphics.Bitmap=requireNotNull(logo)
                    private val bounds=android.graphics.RectF()
                    override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int) {
                        super.onSizeChanged(w,h,oldw,oldh)
                        val space=(w-dp(5)).coerceAtLeast(0)
                        val scale=minOf(space.toFloat()/bitmap.width,h.toFloat()/bitmap.height)
                        val markWidth=bitmap.width*scale
                        val markHeight=bitmap.height*scale
                        bounds.set((space-markWidth)/2,(h-markHeight)/2,(space+markWidth)/2,(h+markHeight)/2)
                    }
                    override fun onDraw(canvas:android.graphics.Canvas) {
                        canvas.drawBitmap(bitmap,null,bounds,paint)
                    }
                } else android.widget.ImageView(ctx).apply {
                    setImageBitmap(logo)
                    setPadding(0,0,dp(5),0)
                }
                heading.addView(mark,dp(32),dp(27))
                heading.flex(label(brand.label,14,brandColor,true).apply {
                    setSingleLine(true)
                    ellipsize=android.text.TextUtils.TruncateAt.END
                })
            } else {
                heading.addView(chip(when { point.jinhuaBrt -> TripExport.JINHUA_VENDING_SYSTEM; point.brt -> when(point.code) {"3930"->"厦门BRT"; "6110"->"南宁BRT"; "3610"->"合肥BRT"; else->"BRT"}; point.route.startsWith("松江有轨电车") -> "松江有轨电车";
                    point.route=="金山铁路" -> "金山铁路"; point.route=="机场联络线" -> "上海市域铁路";
                    point.route.contains("城际") -> point.route; else -> item.title },color).apply {
                    val icon=when { point.jinhuaBrt || point.brt -> R.drawable.trip_brt; item.mode==2 -> R.drawable.trip_bus; item.mode in listOf(1,10,13) -> R.drawable.trip_rail; else -> 0 }
                    if(icon!=0){
                        setCompoundDrawablesWithIntrinsicBounds(icon,0,0,0)
                        compoundDrawablePadding=dp(4)
                    } else {
                        val modeIcon=TripModeIcon.forPoint(item.mode,point)
                        text=modeIcon.glyph+" "+text
                    }
                })
                heading.flex(View(ctx))
            }
            heading.addView(label(point.city,13,ink,true).apply {
                setSingleLine(true)
                ellipsize=android.text.TextUtils.TruncateAt.END
                maxWidth=dp(100)
                pad(7,0)
            })
            if(!linked || axisOffset==0) {
                val headingMark=if(groupOverstay || (!linked && updateReason==TripRailUpdates.Reason.OVERSTAY))
                    TripRailUpdates.Reason.OVERSTAY.heading else ""
                if(headingMark.isNotBlank())heading.addView(label(headingMark,11,gray,true).apply {
                    setSingleLine(true)
                    setPadding(0,0,dp(5),0)
                })
                heading.addView(amount(
                    if(linked)groupTotal else item.amount,
                    !linked && item.credit && !item.walletOther && !item.badgeEvidence.newCard
                ).apply { setSingleLine(true) })
            }
            if(!linked || axisOffset==0) {
                block.addView(heading)
                block.space(8)
            }
            val badges=TripBadges.forRecord(item.stamp,history.issuerCity,point.code,item.badgeEvidence)
                .filterNot { newCard && it.meaning=="新卡发行" }
            item.points.forEachIndexed { index,stop ->
                val section=box(true)
                val row=timeline(stop,axisOffset+index,axisSize,brandColor,point.city,item.mode,supplement && index==0,
                    transferAction=transferAction.takeIf { index==0 }.orEmpty(),
                    terminalLocation=issuerTerminal.orEmpty().takeIf { index==0 && transferAction.isEmpty() }.orEmpty(),
                    badges=badges.takeIf { index==0 },
                    linkedAmount=if(supplement && index==0)
                        TripRailUpdates.rowAmountLabel(updateReason,item.amount,linked)
                    else "",axisColor=axisColor)
                section.addView(row,MATCH_PARENT,WRAP_CONTENT)
                if(stop.raw.isNotBlank()) {
                    row.contentDescription=listOf(updateReason?.label ?: stop.role,stop.station,stop.wushiGate.orEmpty(),stop.time,"查看明细").filter(String::isNotBlank).joinToString(" ")
                    if(firstDetail==null)firstDetail=row
                    expand(section,TripDetailsDisplay.journey(item,stop,stop.raw),row,
                        timelineAxis=linked || stop.station.isNotEmpty() || item.points.size>1 || stop.role in listOf("进站","出站","上车","下车") || ((supplement || transferAction.isNotBlank()) && index==0),
                        continuationColor=axisColor.takeIf { axisOffset+index<axisSize-1 },cardSections=cardSections,onExpanded=::updateHint)
                }
                block.addView(section,MATCH_PARENT,WRAP_CONTENT)
            }
            val footerPanel=if(linked)box(true) else block
            footerPanel.addView(View(ctx).apply { setBackgroundColor(Ui.BORDER) },MATCH_PARENT,1)
            footerPanel.space(if(linked)4 else 9)
            footer.flex(View(ctx))
            footer.addView(balanceCell(item.balance))
            footerPanel.addView(footer,MATCH_PARENT,WRAP_CONTENT)
            footerPanel.addView(remarkTray,MATCH_PARENT,WRAP_CONTENT)
            if(linked)block.addView(railAcross(footerPanel,afterMember),MATCH_PARENT,WRAP_CONTENT)
            if(item.processRaw.isNotBlank()) {
                val section=box(true)
                val row=box()
                row.flex(label("行程过程记录（1A）",12,gray,true).apply { pad(0,6) })
                section.addView(if(linked)railAcross(row,afterMember) else row,MATCH_PARENT,WRAP_CONTENT)
                if(firstDetail==null)firstDetail=row
                expand(section,TripDetailsDisplay.journey(item,null,item.processRaw),row,
                    timelineAxis=linked,continuationColor=afterMember,cardSections=cardSections,onExpanded=::updateHint)
                block.addView(section)
            }
            if(cardSections.isEmpty()) expand(block,TripDetailsDisplay.journey(item,null,item.raw),
                timelineAxis=linked,continuationColor=afterMember,onExpanded=::updateHint)
            else block.setOnClickListener {
                if(cardSections.map { close->close() }.none { it })firstDetail?.performClick()
            }
            detailHint.setOnClickListener { block.performClick() }
        }
        fun showJourneyGroup(items:List<Journey>,reasons:Map<Journey,TripRailUpdates.Reason>) {
            val newest=items.first()
            if(items.size==1) {
                showJourney(newest,updateReason=reasons[newest])
                return
            }
            val point=newest.points.first()
            val railColor=Transport.brand(point,newest.mode)?.let { Color.parseColor(it.color) } ?: blue
            val group=card()
            val shotStart=screenshotRows.size
            val pointCount=items.sumOf { it.points.size }
            val total=TripRecords.linkedDisplayTotal(items)
            val overstay=items.any { reasons[it]==TripRailUpdates.Reason.OVERSTAY }
            var index=0
            for(item in items) {
                showJourney(item,group,index,pointCount,railColor,total,overstay,reasons[item])
                index+=item.points.size
            }
            val views=screenshotRows.drop(shotStart)
            val title=listOf(point.date,point.time,newest.title,items.joinToString(" · ") { it.action })
                .filter(String::isNotBlank).joinToString("  ")
            screenshotGroups.add(ScreenshotGroup(views,TripScreenshot.Row(group,title,point.date,newest.stamp)))
        }
        fun showWallet(item:WalletEntry) {
            val color=if(item.credit && !item.walletOther && !item.badgeEvidence.newCard) green else blue
            val issuerTerminal=Transport.issuerTerminalLocation(issuerName,item.terminal)
            val walletTitle=when {
                issuerTerminal==null -> item.displayTitle
                item.badgeEvidence.newCard || item.walletOther -> item.displayTitle+" · "+issuerTerminal
                else -> issuerTerminal
            }
            val line=box()
            val walletIcon=if(item.badgeEvidence.newCard)R.drawable.trip_new_card else if(item.walletOther)0 else TripBadges.walletIcon(item.code,item.title,item.credit)
            val circle=issuerTerminal!=null || item.code=="02" || item.code=="03" || walletIcon==R.drawable.trip_topup || walletIcon==R.drawable.trip_unload
            if(circle) {
                issuerHeading(line)
            } else {
                if(walletIcon!=0)line.addView(actionIcon(walletIcon,color,walletTitle),dp(30),dp(30))
                else line.addView(chip(if(item.walletOther) "·" else if(item.credit) "↙" else "↗",color))
                line.flex(label(walletTitle,15,ink,true).apply { pad(9,0) })
            }
            val badges=TripBadges.forRecord(item.stamp,evidence=item.badgeEvidence)
                .filterNot { item.badgeEvidence.newCard && it.meaning=="新卡发行" }
            line.addView(amount(item.amount,item.credit && !item.walletOther && !item.badgeEvidence.newCard))
            card().apply {
                shot(this,listOf(walletTitle,item.amount).filter(String::isNotBlank).joinToString(" "),item.date,item.time,item.stamp,walletTitle)
                addView(line)
                addView(box().apply {
                    pad(0,5)
                    if(circle) {
                        if(walletIcon!=0)addView(actionIcon(walletIcon,color,item.displayTitle),dp(18),dp(18))
                        else addView(chip(if(item.walletOther) "·" else if(item.credit) "↙" else "↗",color).apply {
                            gravity=Gravity.CENTER; pad(0,0)
                            contentDescription=item.displayTitle
                        },dp(18),dp(18))
                        flex(label(walletTitle,13,ink,true).apply {
                            pad(5,0)
                            setSingleLine(true)
                            ellipsize=android.text.TextUtils.TruncateAt.END
                        })
                    } else flex(View(ctx))
                    addInlineStatus(this,badges)
                    addView(label(item.time,13,gray).apply { setSingleLine(true) })
                },MATCH_PARENT,WRAP_CONTENT)
                addView(View(ctx).apply { setBackgroundColor(Ui.BORDER) },MATCH_PARENT,1)
                space(9)
                val footer=box()
                val remarkTray=box().apply { visibility=View.GONE }
                val hint=control("点击展开明细",12,gray).apply { setSingleLine(true) }
                if(item.raw.isNotBlank())footer.addView(hint)
                var currentNote:()->String={""}
                if(item.raw.isNotBlank() && !circle && issuerTerminal==null && !TripExport.ownTerminal(item.terminal))
                    addExport(this,exportRecordKey(item.stamp,item.raw,item.terminal),footer,"","",TripExport.fare(item.amount,when(item.code) { "06"->"消费"; "09"->"复合消费"; else->item.displayTitle.substringBefore(" · ") },item.credit),
                        terminal=item.terminal,transactionDate=item.stamp.ifBlank { item.date },chargeAmount=item.amount) { currentNote() }
                remarkEditor(footer,remarkTray,item.stamp,item.code,item.raw,onNote={ currentNote=it })
                footer.flex(View(ctx))
                footer.addView(balanceCell(item.balance.orEmpty()))
                addView(footer,MATCH_PARENT,WRAP_CONTENT)
                addView(remarkTray,MATCH_PARENT,WRAP_CONTENT)
                expand(this,TripDetailsDisplay.wallet(item),onExpanded={ hint.text=if(it)"点击隐藏明细" else "点击展开明细" })
                hint.setOnClickListener { performClick() }
            }
        }
        fun activeGroup():TripCardPack.Group?=group?.let { collection ->
            collection.copy(apps=collection.apps.map { app ->
                if(app===currentApp)app.copy(names=names,number=numberView) else app
            })
        }
        fun switchApp(target:TripCardPack.Snapshot) {
            val page=target.page ?: return
            val next=activeGroup()?.copy(preferredPage=page.id) ?: return
            if(page==currentApp?.page)return
            onAppSwitch?.invoke(page)
            dialog.dismiss()
            showApplications(ctx,next,savedKey=savedKey,startTab=selectedTab,onAppSwitch=onAppSwitch,
                onAppNameToggle=onAppNameToggle,onAppNumberToggle=onAppNumberToggle,readLog=readLog)
        }
        fun standardBadges(apps:List<TripCardPack.Snapshot>):View {
            val bar=box().apply { pad(0,3) }
            apps.mapNotNull { it.page }.map(CardStandards::forPage).distinctBy { it.name }.forEach { standard ->
                val pill=box().apply { pad(5,4) }
                if(standard.logo!=0)pill.addView(android.widget.ImageView(ctx).apply {
                    setImageResource(standard.logo)
                    scaleType=android.widget.ImageView.ScaleType.FIT_CENTER
                    importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },dp(24),dp(17))
                pill.addView(label(standard.name,11,ink))
                bar.addView(pill,WRAP_CONTENT,WRAP_CONTENT)
            }
            return android.widget.HorizontalScrollView(ctx).apply {
                isHorizontalScrollBarEnabled=false
                addView(bar,WRAP_CONTENT,WRAP_CONTENT)
            }
        }
        fun applicationChooser(includeCurrent:Boolean):View {
            val bar=box()
            for(app in group?.apps.orEmpty()) {
                val page=app.page ?: continue
                val active=page==currentApp?.page
                if(active && !includeCurrent)continue
                val logo=CardStandards.forApplication(page)
                bar.addView(control(page.label,12,if(active)ink else blue,active).apply {
                    pad(7,6)
                    if(!active) {
                        contentDescription="切换到"+page.label+"应用"
                        setOnClickListener { switchApp(app) }
                    }
                    if(logo!=0) {
                        val icon=ctx.getDrawable(logo)?.apply {
                            val factor=minOf(dp(19).toFloat()/intrinsicWidth.coerceAtLeast(1),
                                dp(15).toFloat()/intrinsicHeight.coerceAtLeast(1))
                            setBounds(0,0,(intrinsicWidth*factor).toInt().coerceAtLeast(1),
                                (intrinsicHeight*factor).toInt().coerceAtLeast(1))
                        }
                        setCompoundDrawablesRelative(icon,null,null,null)
                        compoundDrawablePadding=dp(3)
                    }
                },WRAP_CONTENT,WRAP_CONTENT)
            }
            return android.widget.HorizontalScrollView(ctx).apply {
                isHorizontalScrollBarEnabled=false
                addView(bar,WRAP_CONTENT,WRAP_CONTENT)
            }
        }
        fun fareFeedback(row:LinearLayout, context:String, city:String="") {
            row.addView(control("反馈",12,blue,true).apply {
                gravity=Gravity.CENTER
                minimumHeight=dp(44)
                minimumWidth=dp(44)
                pad(4,4)
                setOnClickListener { IssueFeedback.show(ctx,FeedbackSource.FARE_INFO,if(city.isBlank()) context else "- 涉及地区／系统：$city\n$context",readLog) }
            })
        }
        fun select(tab:Int) {
            endSelection()
            selectedTab=tab
            refreshAddCard()
            cancelActiveRemark?.invoke()
            buttons.forEachIndexed { i,b ->
                b.background=if(tab==i) Ui.rounded(Color.WHITE,17f) else null
                b.setTextColor(if(tab==i) blue else gray)
                b.isSelected=tab==i
            }
            screenshotRows.clear()
            feedbackRows.clear()
            screenshotGroups.clear()
            exportActions.clear()
            exportButtons.clear()
            headerActions()
            backupAction.visibility=if(tab==0 && TripCardBackupUi.from(ctx)!=null)View.VISIBLE else View.GONE
            list.removeAllViews()
            if(tab==1 && (group?.apps?.size ?: 0)>1)list.addView(applicationChooser(true))
            var lastDate=""
            fun date(s:String) {
                if(lastDate==s) return
                lastDate=s
                list.addView(label(s,13,gray,true).apply { pad(3,9) })
            }
            if(tab==1) {
                val rows=mutableListOf<Pair<String,()->Unit>>()
                val railReasons=TripRailUpdates.reasons(history)
                history.displayGroups().forEach { group->
                    val newest=group.first()
                    rows.add(newest.stamp to { date(newest.points.first().date);showJourneyGroup(group,railReasons) })
                }
                history.wallet.filterNot { it.matched }.forEach { item->rows.add(item.stamp to {date(item.date);showWallet(item)}) }
                fun processCard(item:ProcessRecord,container:LinearLayout=list) {
                    card(container).apply {
                        shot(this,item.title,item.date,item.time,item.stamp,item.title)
                        val heading=box()
                        heading.flex(label(item.title,13,ink,true))
                        if(item.stamp.isNotEmpty())heading.addView(label(item.time,12,gray).apply { pad(6,0) })
                        addView(heading)
                        addView(label("未与卡内记录关联",12,gray))
                        val footer=box()
                        val remarkTray=box().apply { visibility=View.GONE }
                        val hint=control("点击展开明细",12,gray).apply { setSingleLine(true) }
                        footer.addView(hint)
                        var currentNote:()->String={""}
                        val terminal=TripExport.terminal(item.raw)
                        if(!TripExport.ownTerminal(terminal))addExport(this,exportRecordKey(item.stamp,item.raw,terminal),footer,"","","",terminal=terminal,
                            transactionDate=item.stamp.ifBlank { item.date }) { currentNote() }
                        remarkEditor(footer,remarkTray,item.stamp,"",item.raw,onNote={ currentNote=it })
                        addView(footer,MATCH_PARENT,WRAP_CONTENT)
                        addView(remarkTray,MATCH_PARENT,WRAP_CONTENT)
                        expand(this,item.raw,onExpanded={ hint.text=if(it)"点击隐藏明细" else "点击展开明细" })
                        hint.setOnClickListener { performClick() }
                    }
                }
                val (primary,other)=history.processRecords.partition { it.shownByDefault }
                primary.forEach { item->rows.add(item.stamp to {date(item.date);processCard(item)}) }
                rows.sortedByDescending { it.first.takeIf { stamp->Regex("[0-9]{14}").matches(stamp) }.orEmpty() }.forEach { it.second() }
                if(other.isNotEmpty()){
                    val extra=box(true).apply { visibility=View.GONE }
                    other.sortedByDescending { it.stamp }.forEach { item->
                        if(item.stamp.isNotEmpty())extra.addView(label(item.date,12,gray))
                        processCard(item,extra)
                    }
                    val show=control("显示更多（"+other.size+" 条 1A 过程记录）",13,blue,true).apply {
                        pad(8,12)
                        gravity=Gravity.CENTER
                        contentDescription=text
                        setOnClickListener {
                            val open=extra.visibility!=View.VISIBLE
                            extra.visibility=if(open) View.VISIBLE else View.GONE
                            text=if(open)"隐藏更多" else "显示更多（"+other.size+" 条 1A 过程记录）"
                            contentDescription=text
                        }
                    }
                    list.addView(show,MATCH_PARENT,WRAP_CONTENT)
                    list.addView(extra,MATCH_PARENT,WRAP_CONTENT)
                }
            } else if(tab==3) {
                if((group?.apps?.size ?: 0)>1)list.addView(applicationChooser(true))
                val fareGroups=TripFarePolicies.fromHistory(history,currentApp?.page,
                    cardFields.firstOrNull { (it.key ?: it.name)=="发卡地区" }?.value?.toString().orEmpty(),
                    cardFields.firstOrNull { (it.key ?: it.name)=="卡种类型" }?.value?.toString().orEmpty(),
                    currentApp?.fareCityTitle.orEmpty(),cardNumber,
                    cardFields.firstOrNull { (it.key ?: it.name)=="发卡机构" }?.value?.toString().orEmpty())
                fareGroups.filterNot { it.title=="适用优惠说明" }.forEach { group->
                    card().apply {
                        addView(label(group.title+group.city.takeIf(String::isNotBlank)?.let { " · "+it }.orEmpty(),15,ink,true))
                        space(4)
                        group.rows.forEach { row->
                            addView(box().apply {
                                flex(label(row.scope,13,ink,true).apply { pad(0,6) })
                                fareFeedback(this,listOf(group.title,group.city,row.scope,row.text).filter(String::isNotBlank).joinToString(" · "),group.city)
                            })
                            addView(label(row.text,13,gray))
                        }
                        if(group.note.isNotBlank())addView(box().apply {
                            flex(label(group.note,12,gray).apply { pad(0,5) })
                            fareFeedback(this,listOf(group.title,group.city,group.note).filter(String::isNotBlank).joinToString(" · "),group.city)
                        })
                    }
                }
                date("卡内优惠与套餐")
                val actual=history.offers.filterNot { it.raw.isBlank() && it.title.endsWith(" · 月度累计优惠") }
                if(actual.isNotEmpty())date("卡内实读")
                if(actual.isEmpty())list.addView(label("未读到卡内月度优惠、月卡或次卡数据",13,gray).apply { pad(8,8) })
                actual.forEach { offer->
                    card().apply {
                        addView(box().apply {
                            flex(label(offer.title,15,ink,true))
                            fareFeedback(this,"卡内优惠与套餐 · "+offer.title)
                        })
                        space(7)
                        val expired=offer.pass?.status(TripFarePolicies.today())=="已过期"
                        addView(label(offer.pass?.display() ?: offer.body,14,if(expired) Color.parseColor("#C5221F") else gray))
                        expand(this,offer.raw)
                    }
                }
                val applicable=fareGroups.firstOrNull { it.title=="适用优惠说明" }?.rows.orEmpty()
                if(applicable.isNotEmpty())date("适用优惠说明")
                applicable.forEach { row->
                    card().apply {
                        addView(box().apply {
                            flex(label(row.scope,15,ink,true))
                            fareFeedback(this,row.scope+" · "+row.text)
                        })
                        addView(label(row.text,14,gray))
                    }
                }
            } else if(tab==2) {
                card().apply {
                    val fields=cardFields.ifEmpty { listOf(CardField("卡片名称",baseName()),CardField("卡序列号",cardNumber)) }
                    fields.forEachIndexed { index,f->
                        val row=box()
                        val key=f.key ?: f.name
                        val nameField=key in listOf("卡片名称","卡面名称")
                        val numberField=key=="钱包序列号" || key=="卡序列号"
                        val fieldTitle=label(if(nameField)names.label() else f.name,13,gray).apply { minWidth=dp(76) }
                        row.addView(fieldTitle)
                        val fieldValue=label("",13,f.tint ?: ink,true)
                        fun refreshValue() {
                            val number=numberView
                            fieldTitle.text=when {
                                nameField -> names.label()
                                numberField && number!=null -> if(number.faceSelected)"卡面卡号" else number.label
                                else -> f.name
                            }
                            fieldValue.text=when {
                                nameField -> baseName()
                                numberField && number!=null -> (if(number.faceSelected)number.face else number.serial).ifBlank { f.value }
                                else -> f.value.ifBlank { "未读取" }
                            }
                        }
                        refreshValue()
                        if(key=="其他应用" && currentApp?.page!=null) {
                            row.flex(box(true).apply {
                                if((group?.apps?.size ?: 0)>1)addView(applicationChooser(false),MATCH_PARENT,WRAP_CONTENT)
                                if(f.value.isNotBlank() || (group?.apps?.size ?: 0)<=1)addView(fieldValue)
                            })
                        } else row.flex(fieldValue)
                        if(f.marks.any { it.help!=null })fieldValue.movementMethod=android.text.method.LinkMovementMethod.getInstance()
                        fun action(symbol:String,description:String,run:()->Unit)=control(symbol,16,blue,true).apply {
                            gravity=Gravity.CENTER
                            contentDescription=description
                            setOnClickListener { run() }
                        }
                        if(nameField) {
                            currentApp?.titleStatus?.let { status ->
                                if(status.expired)row.addView(control("已过期",11,Color.parseColor("#d93025"),true))
                                if(status.network.isNotBlank())row.addView(action(status.network+"ⓘ",status.network) {
                                    android.app.AlertDialog.Builder(ctx).setMessage("备注："+status.networkReason)
                                        .setPositiveButton("知道了",null).show()
                                },WRAP_CONTENT,dp(36))
                            }
                            row.addView(action("⇄","切换卡片名称与卡面名称") {
                                toggleCardName()
                                refreshValue()
                            },dp(30),dp(36))
                        }
                        if(numberField)numberView?.let { number ->
                            if(number.face.isNotBlank() && number.reason.isBlank()) {
                                row.addView(action("⇄","切换卡面卡号和${number.label}") {
                                    val old=numberView ?: return@action
                                    numberView=old.copy(faceSelected=!old.faceSelected)
                                    currentApp?.page?.let { onAppNumberToggle?.invoke(it,!old.faceSelected) }
                                    refreshValue()
                                },dp(30),dp(36))
                            } else if(number.reason.isNotBlank())row.addView(action("ⓘ","查看卡号切换原因") {
                                android.app.AlertDialog.Builder(ctx).setTitle("卡号切换说明").setMessage(number.reason)
                                    .setPositiveButton("知道了",null).show()
                            },dp(30),dp(36))
                        }
                        if(index>0)addView(View(ctx).apply { setBackgroundColor(Color.parseColor("#ECEFF1")) },MATCH_PARENT,1)
                        row.pad(0,5)
                        addView(row)
                    }
                }
            } else {
                for(saved in pack.read()) card().apply {
                    val openSaved=View.OnClickListener {
                        val savedGroup=pack.group(saved.id)
                        if(savedGroup==null) android.widget.Toast.makeText(ctx,"旧卡包只保存了卡片摘要，可重新读卡后再添加",android.widget.Toast.LENGTH_SHORT).show()
                        else {
                            dialog.dismiss()
                            showApplications(ctx,savedGroup,savedKey=saved.id)
                        }
                    }
                    setOnClickListener(openSaved)
                    val row=box()
                    val savedDisplayName=pack.alias(saved.id).ifBlank { saved.name }
                    row.addView(control(savedDisplayName,15,ink,true).apply {
                        maxLines=2
                        maxWidth=(ctx.resources.displayMetrics.widthPixels*0.47).toInt()
                        ellipsize=android.text.TextUtils.TruncateAt.END
                        setOnClickListener(openSaved)
                    },WRAP_CONTENT,WRAP_CONTENT)
                    row.addView(control("🖊",15,blue,true).apply {
                        gravity=Gravity.CENTER
                        contentDescription="编辑"+savedDisplayName+"的昵称"
                        setOnClickListener { editAlias(saved.id,saved.name) { refreshTitle(); select(0) } }
                    },dp(36),dp(40))
                    row.flex(View(ctx))
                    row.addView(control("移除",13,blue).apply {
                        pad(8,6)
                        setOnClickListener {
                            android.app.AlertDialog.Builder(ctx).setTitle("移除 "+savedDisplayName+"？")
                                .setNegativeButton("取消",null)
                                .setPositiveButton("移除") { _,_->
                                    if(pack.remove(saved.id)){refreshAddCard();refreshTitle();select(0)}
                                    else android.widget.Toast.makeText(ctx,"移除失败",android.widget.Toast.LENGTH_SHORT).show()
                                }.show()
                        }
                    })
                    addView(row)
                    val applications=pack.group(saved.id)?.apps.orEmpty()
                    if(applications.any { it.page!=null })addView(standardBadges(applications),MATCH_PARENT,WRAP_CONTENT)
                    else if(applications.isNotEmpty())addView(label("旧记录未保存应用标准，可重新读卡更新",11,gray))
                    listOf("尾号 "+saved.last4,saved.issuer,saved.area,saved.validity).filter(String::isNotBlank)
                        .forEach { addView(label(it,13,gray)) }
                }
            }
            val emptyMessage=when(tab) {
                1 -> "暂无卡内记录"
                2 -> "未读到卡片信息"
                3 -> "没有可用的优惠信息"
                else -> if(addCard.visibility==View.VISIBLE) "卡包为空，点右上角＋添加当前卡片"
                    else "卡包为空。请返回首页，点「NFC」读卡后再添加。"
            }
            val selectorOnly=tab==1 && (group?.apps?.size ?: 0)>1 && list.childCount==1
            if(list.childCount==0 || selectorOnly) list.addView(label(emptyMessage,15,gray).apply {
                gravity=Gravity.CENTER;pad(0,32)
            })
            if(tab==1)history.notes.filterNot { it.startsWith("电子现金余额 ") }.forEach { list.addView(label(it,12,gray)) }
            scroll.scrollTo(0,0)
        }
        saveCard = {
            val existed=pack.read().any { it.id==packId }
            val snapshot=activeGroup()
            val msg=if(packId.isBlank() || snapshot==null)"没有读到有效卡号，不能加入卡包"
            else if(pack.save(snapshot)){
                refreshAddCard()
                select(0)
                if(existed)"已更新此卡及其应用" else "已将此卡的所有已读应用加入卡包"
            } else "未能保存卡片"
            android.widget.Toast.makeText(ctx,msg,android.widget.Toast.LENGTH_SHORT).show()
        }
        buttons.forEachIndexed { i,button -> button.setOnClickListener { if(!openPack || i==0)select(i) } }
        backupAction.setOnClickListener {
            TripCardBackupUi.from(ctx)?.menu(ctx) {
                if(dialog.isShowing && selectedTab==0) { refreshTitle(); select(0) }
            }
        }
        select(initialTab)
        dialog.setContentView(shell)
        dialog.setCanceledOnTouchOutside(true)
        dialog.show()
        val metrics=ctx.resources.displayMetrics
        dialog.window?.apply {
            setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(minOf(dp(520),(metrics.widthPixels*0.94).toInt()),(metrics.heightPixels*0.81).toInt())
        }
    }
}
