package com.example.jiaolian

import android.app.AlertDialog
import android.content.Context
import android.widget.CheckBox
import android.widget.EditText
import android.widget.TextView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import android.os.Handler
import android.os.Looper
import java.util.UUID

/** Nothing leaves the app until the user reviews and submits the report. */
internal object IssueFeedback {
    private fun openCnbIssue(ctx:Context,number:Int) {
        if(number<=0)return
        val intent=android.content.Intent(android.content.Intent.ACTION_VIEW,
            android.net.Uri.parse("https://cnb.cool/G-wLine/Jiaolian-Zhinan/-/issues/$number"))
        if(!runCatching { ctx.startActivity(intent) }.isSuccess)
            Toast.makeText(ctx,"无法打开浏览器，CNB Issue #$number",Toast.LENGTH_LONG).show()
    }

    private fun showPending(ctx:Context,receipt:PendingFeedbackReceipt,id:String,continueAfterDiscard:()->Unit) {
        val message=TextView(ctx).apply {
            text="上次反馈没有收到可核对的提交结果。请先在 CNB 按以下原反馈编号核查；本机没有保留正文、联系方式或附件副本用于重试。\n\n$id"
            setTextIsSelectable(true)
            setTextColor(Ui.TEXT2)
            setPadding(0,Ui.dp(12f),0,0)
        }
        val content=InnerUi.section(ctx,"反馈编号").apply { addView(message) }
        val check=InnerUi.action(ctx,primary=true).apply { text="查询原反馈状态" }
        val browse=InnerUi.action(ctx).apply { text="打开 CNB Issue 列表" }
        content.addView(check)
        content.addView(browse)
        val dialog=AlertDialog.Builder(ctx).setTitle("上次反馈待核实").setView(InnerUi.scroll(ctx,InnerUi.body(ctx).apply { addView(content) }))
            .setNegativeButton("先保留",null).setPositiveButton("不再保留",null).show()
        browse.setOnClickListener {
            val intent=android.content.Intent(android.content.Intent.ACTION_VIEW,
                android.net.Uri.parse("https://cnb.cool/G-wLine/Jiaolian-Zhinan/-/issues"))
            if(!runCatching { ctx.startActivity(intent) }.isSuccess) {
                Toast.makeText(ctx,"无法打开浏览器；可选中复制反馈编号。",Toast.LENGTH_LONG).show()
            }
        }
        check.setOnClickListener {
            check.isEnabled=false
            Thread {
                val status=IssueFeedbackApi.status(BuildConfig.FEEDBACK_ENDPOINT,id)
                val definitive=status?.state=="created" || status?.state=="rejected"
                if(definitive)receipt.discard(id)
                Handler(Looper.getMainLooper()).post {
                    if(!dialog.isShowing)return@post
                    check.isEnabled=true
                    val text=when(status?.state) {
                        "created" -> "已创建 CNB Issue #${status?.number}。"
                        "rejected" -> "服务确认未创建 Issue。"
                        "pending" -> "反馈仍在处理中。"
                        else -> "暂时无法核实。本机保留原反馈编号，没有重新提交。"
                    }
                    if(definitive)dialog.dismiss()
                    val detail=AlertDialog.Builder(ctx).setTitle("反馈状态").setMessage("$text\n\n$id")
                        .setPositiveButton("知道了",null)
                    status?.takeIf { it.state=="created" }?.number?.let { number ->
                        detail.setNeutralButton("查看 Issue") { _,_->openCnbIssue(ctx,number) }
                    }
                    detail.show()
                }
            }.start()
        }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            AlertDialog.Builder(ctx).setTitle("确认不再保留这条编号？")
                .setMessage("如果原反馈已经创建，再次提交会产生重复 Issue。请先核实或确认愿意承担重复提交的风险。")
                .setNegativeButton("保留",null).setPositiveButton("我已知悉，清除") { _,_->
                    if(receipt.discard(id)) { dialog.dismiss();continueAfterDiscard() }
                    else Toast.makeText(ctx,"反馈仍在提交或状态已变化，请稍后重新打开反馈。",Toast.LENGTH_LONG).show()
                }.show()
        }
    }

    fun show(ctx:Context, source:FeedbackSource, details:String="",readLog:FeedbackReadLog?=null) {
        val receipt=PendingFeedbackReceipt(ctx)
        val pending=receipt.read()
        if(pending!=null) {
            showPending(ctx,receipt,pending) { show(ctx,source,details,readLog) }
            return
        }
        val version=runCatching { ctx.packageManager.getPackageInfo(ctx.packageName,0).versionName }.getOrNull().orEmpty()
        val title=EditText(ctx).apply { hint="问题标题（必填）"; setSingleLine(true) }
        val publicId=EditText(ctx).apply { hint="你的 ID（必填，将公开）"; setSingleLine(true) }
        val platforms=listOf("微信","QQ","邮箱","手机号","Telegram","Signal","WhatsApp","企业微信","钉钉")
        fun platformInput()=android.widget.AutoCompleteTextView(ctx).apply {
            InnerUi.field(this)
            hint="联系平台 · 点击选择或自行输入"
            setSingleLine(true)
            threshold=1
            filters=arrayOf(android.text.InputFilter.LengthFilter(40))
            setDropDownBackgroundDrawable(Ui.rounded(Ui.WHITE,16f,2,Ui.BORDER))
            fun allPlatforms()=android.widget.ArrayAdapter(
                android.view.ContextThemeWrapper(ctx,android.R.style.Theme_Material_Light),
                android.R.layout.simple_dropdown_item_1line, platforms)
            setAdapter(allPlatforms())
            fun openMenu() {
                if (!isAttachedToWindow || !hasFocus()) return
                // A prior custom entry may have left the adapter filtered to zero rows.
                setAdapter(allPlatforms())
                showDropDown()
            }
            setOnClickListener { openMenu() }
            setOnFocusChangeListener { _,focused -> if(focused) post { openMenu() } else dismissDropDown() }
            setOnItemClickListener { _,_,_,_ -> dismissDropDown() }
        }
        fun accountInput()=EditText(ctx).apply {
            InnerUi.field(this)
            hint="联系账号（选填，不公开）"; setSingleLine(true)
            filters=arrayOf(android.text.InputFilter.LengthFilter(200))
        }
        val contactPlatform=platformInput()
        val contact=accountInput()
        val contactExtras=mutableListOf<Pair<EditText,EditText>>()
        val extraArea=LinearLayout(ctx).apply { orientation=LinearLayout.VERTICAL }
        val addContact=InnerUi.action(ctx).apply {
            text="添加一条联系方式"
            setOnClickListener {
                val platform=platformInput()
                val account=accountInput()
                val fields:Pair<EditText,EditText> = platform to account
                val row=Ui.linear(ctx).apply {
                    setPadding(0,Ui.rpx(18),0,0)
                }
                val remove=InnerUi.action(ctx,danger=true).apply {
                    text="删除这条联系方式"
                    setOnClickListener {
                        contactExtras.remove(fields)
                        extraArea.removeView(row)
                    }
                }
                row.addView(platform)
                row.addView(account)
                row.addView(remove)
                contactExtras.add(fields)
                extraArea.addView(row)
                platform.requestFocus()
            }
        }
        val editor=EditText(ctx).apply {
            gravity=android.view.Gravity.TOP
            minLines=7
            setText("### 问题描述\n\n- 是否有替代办法：\n\n### 预期结果\n\n### 环境\n- 页面：${source.section}\n- App 版本：$version\n- 数据版本：${DataStore.version}\n"+
                if(details.isBlank()) "" else "\n### 反馈范围\n$details\n")
        }
        val sections=readLog?.sections.orEmpty()
        val selected=BooleanArray(sections.size){true}
        val include=CheckBox(ctx).apply { text="附带本次读卡日志"; isChecked=sections.isNotEmpty() }
        val choose=InnerUi.action(ctx)
        val viewLog=InnerUi.action(ctx).apply { text="查看所选日志全文" }
        fun chosen()=if(include.isChecked) sections.filterIndexed { i,_->selected[i] } else emptyList()
        fun refreshChoice() {
            choose.text="预览／选段（${selected.count { it }}/${sections.size}）"
            choose.isEnabled=include.isChecked
            viewLog.isEnabled=chosen().isNotEmpty()
        }
        refreshChoice()
        include.setOnCheckedChangeListener { _,_->refreshChoice() }
        choose.setOnClickListener {
            val pending=selected.copyOf()
            val descriptions=sections.map { it.content.take(220) }.toTypedArray()
            AlertDialog.Builder(ctx).setTitle("选择要附带的读卡日志段落")
                .setMultiChoiceItems(descriptions,pending) { _,index,checked->pending[index]=checked }
                .setNegativeButton("取消",null)
                .setPositiveButton("确定") { _,_->pending.copyInto(selected); refreshChoice() }.show()
        }
        viewLog.setOnClickListener {
            val textView=TextView(ctx).apply {
                text=chosen().joinToString("\n\n") { it.content }
                setPadding(Ui.dp(16f),Ui.dp(10f),Ui.dp(16f),Ui.dp(10f))
            }
            AlertDialog.Builder(ctx).setTitle("将附带的读卡日志")
                .setView(ScrollView(ctx).apply { addView(textView) })
                .setPositiveButton("返回",null).show()
        }
        val media=mutableListOf<FeedbackMedia>()
        val mediaRows=LinearLayout(ctx).apply { orientation=LinearLayout.VERTICAL }
        val addMedia=InnerUi.action(ctx).apply { text="添加图片或 MP4 录屏" }
        val review=InnerUi.action(ctx,primary=true).apply { text="预览公开内容" }
        var picking=false
        var closed=false
        fun activity(context:Context):MainActivity? = when(context) {
            is MainActivity -> context
            is android.content.ContextWrapper -> activity(context.baseContext)
            else -> null
        }
        fun refreshMedia() {
            addMedia.isEnabled=!picking && media.size<FeedbackMedia.MAX_COUNT
            review.isEnabled=!picking
            mediaRows.removeAllViews()
            for(item in media) {
                mediaRows.addView(LinearLayout(ctx).apply {
                    orientation=LinearLayout.HORIZONTAL
                    gravity=android.view.Gravity.CENTER_VERTICAL
                    setPadding(0,Ui.rpx(14),0,0)
                    addView(InnerUi.action(ctx).apply {
                        text="预览 ${media.indexOf(item)+1}：${item.displayName}（${item.sizeLabel}）"
                        setOnClickListener { item.preview(ctx) }
                    },LinearLayout.LayoutParams(0,-2,1f))
                    addView(InnerUi.action(ctx,danger=true).apply {
                        layoutParams=LinearLayout.LayoutParams(-2,-2).apply { marginStart=Ui.rpx(12) }
                        text="移除"
                        setOnClickListener {
                            media.remove(item)
                            item.file.delete()
                            refreshMedia()
                        }
                    })
                })
            }
        }
        addMedia.setOnClickListener {
            if(picking || media.size>=FeedbackMedia.MAX_COUNT)return@setOnClickListener
            picking=true
            refreshMedia()
            val launched=activity(ctx)?.pickFeedbackMedia { uri ->
                if(uri==null || closed) {
                    picking=false
                    if(!closed)refreshMedia()
                } else Thread {
                    val item=FeedbackMedia.read(ctx.applicationContext,uri)
                    Handler(Looper.getMainLooper()).post {
                        picking=false
                        if(closed)item?.file?.delete()
                        else {
                            if(item!=null)media.add(item)
                            else Toast.makeText(ctx,"无法读取附件或超过大小限制。图片 ≤ 8 MiB，MP4 ≤ 20 MiB。",Toast.LENGTH_LONG).show()
                            refreshMedia()
                        }
                    }
                }.start()
            } == true
            if(!launched) {
                picking=false
                refreshMedia()
                Toast.makeText(ctx,"无法打开系统文件选择器",Toast.LENGTH_SHORT).show()
            }
        }
        listOf(title,editor,publicId).forEach(InnerUi::field)
        editor.minLines=5
        val preview=InnerUi.scroll(ctx,InnerUi.body(ctx).apply {
            addView(InnerUi.section(ctx,"公开反馈","标题、正文和 ID 将在 CNB 公开。ID 由你填写，未经验证。请勿填写真实姓名、证件号码或联系方式。").apply {
                addView(title)
                addView(editor)
                addView(publicId)
            })
            if(sections.isNotEmpty()) addView(InnerUi.section(ctx,"读卡日志","选中的段落将随反馈公开。").apply {
                addView(include)
                addView(choose)
                addView(viewLog)
                if(sections.any { it.content.contains("占位") })
                    addView(InnerUi.note(ctx,"日志中的身份字段已换成占位值，并逐段注明。你可以保留或取消这些段落。"))
            })
            addView(InnerUi.section(ctx,"公开附件（选填）","最多 4 个。JPEG、PNG、WebP、GIF 每张不超过 8 MiB，MP4 每段不超过 20 MiB。原文件会公开，请先遮挡个人信息并检查录屏声音。").apply {
                addView(addMedia)
                addView(mediaRows)
            })
            addView(InnerUi.section(ctx,"私密联系方式（选填）","仅供反馈处理人员联系你，不会写入公开 Issue。").apply {
                addView(contactPlatform)
                addView(contact)
                addView(extraArea)
                addView(addContact)
            })
            addView(review)
        })
        val dialog=AlertDialog.Builder(ctx).setTitle("反馈问题")
            .setView(preview).setNegativeButton("取消",null).show()
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        dialog.setOnDismissListener {
            closed=true
            media.forEach { it.file.delete() }
            media.clear()
        }
        review.setOnClickListener {
            val report=IssueReport(title.text.toString().trim(),buildString {
                append(editor.text.toString().trim())
                val wanted=chosen()
                if(wanted.isNotEmpty()) {
                    append("\n\n### 读卡日志（所选段落）\n")
                    wanted.forEach { item -> item.content.lineSequence().forEach { append("    ").append(it).append('\n') } }
                }
            },publicId.text.toString().trim(),contact.text.toString().trim(),source,contactPlatform=contactPlatform.text.toString().trim(),
                extraContacts=contactExtras.map { (platform,account) ->
                    IssueContact(platform.text.toString().trim(),account.text.toString().trim())
                }.filter { it.platform.isNotEmpty() || it.account.isNotEmpty() })
            val error=report.validationError()
            if(error!=null) {
                Toast.makeText(ctx,error,Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            val textView=TextView(ctx).apply {
                text=report.publicPreview()
                setTextColor(Ui.TEXT2)
                setTextIsSelectable(true)
                setPadding(Ui.dp(16f),Ui.dp(10f),Ui.dp(16f),Ui.dp(10f))
            }
            val attachments=media.toList()
            val reviewContent=InnerUi.section(ctx,"公开反馈").apply {
                addView(textView)
                attachments.forEachIndexed { index,item ->
                    addView(InnerUi.action(ctx).apply {
                        text="公开附件 ${index+1}：${item.displayName}（${item.sizeLabel}），点击预览"
                        setOnClickListener { item.preview(ctx) }
                    })
                }
            }
            val confirm=AlertDialog.Builder(ctx).setTitle("CNB 公开预览")
                .setMessage(if(report.contact.isBlank() && report.extraContacts.isEmpty()) "以下内容和附件会公开。" else "以下内容和附件会公开；联系方式不会公开。")
                .setView(InnerUi.scroll(ctx,InnerUi.body(ctx).apply { addView(reviewContent) }))
                .setNegativeButton("返回修改",null).setPositiveButton("确认提交",null).show()
            var attempt:FeedbackAttempt?=null
            var lastStage:IssueFeedbackApi.Result.Stage?=null
            val sendButton=confirm.getButton(AlertDialog.BUTTON_POSITIVE)
            val backButton=confirm.getButton(AlertDialog.BUTTON_NEGATIVE)
            sendButton.setTextColor(Ui.WHITE)
            sendButton.background=Ui.rounded(Ui.BLUE,12f)
            sendButton.setPadding(Ui.rpx(24),Ui.rpx(10),Ui.rpx(24),Ui.rpx(10))
            backButton.setTextColor(Ui.TEXT2)
            backButton.setOnClickListener {
                val prior=attempt
                if(prior==null || lastStage!=IssueFeedbackApi.Result.Stage.FINAL)confirm.dismiss()
                else {
                    confirm.dismiss()
                    dialog.dismiss()
                    showPending(ctx,receipt,prior.requestId) { show(ctx,source,details,readLog) }
                }
            }
            sendButton.setOnClickListener {
                val submission=attempt ?: FeedbackAttempt(UUID.randomUUID().toString(),report,attachments).also { attempt=it }
                confirm.setCancelable(false)
                sendButton.isEnabled=false
                sendButton.alpha=0.55f
                sendButton.text="提交中…"
                backButton.isEnabled=false
                Thread {
                    val endpoint=BuildConfig.FEEDBACK_ENDPOINT
                    val preflight=IssueFeedbackApi.preflight(endpoint,report)
                    val result=if(preflight!=null) IssueFeedbackApi.Result.Failure(preflight,IssueFeedbackApi.Result.Stage.BEFORE_FINAL)
                    else submission.send(endpoint,submit={ url,id,draft ->
                        if(!receipt.begin(id)) IssueFeedbackApi.Result.Failure(
                            "无法记录本次反馈编号，或另有一条反馈待核实；本次未发送 Issue。",IssueFeedbackApi.Result.Stage.BEFORE_FINAL)
                        else {
                            var verified=false
                            try {
                                IssueFeedbackApi.submit(url,id,draft).also { verified=it is IssueFeedbackApi.Result.Success }
                            } finally { receipt.finish(id,verified) }
                        }
                    })
                    Handler(Looper.getMainLooper()).post {
                        if(!confirm.isShowing) return@post
                        if(result is IssueFeedbackApi.Result.Success) {
                            confirm.dismiss()
                            dialog.dismiss()
                            AlertDialog.Builder(ctx).setTitle("反馈已提交")
                                .setMessage("CNB Issue #${result.number}\n反馈编号：${result.feedbackId}")
                                .setNeutralButton("查看 Issue") { _,_->openCnbIssue(ctx,result.number) }
                                .setPositiveButton("完成",null).show()
                        } else if(result is IssueFeedbackApi.Result.Failure) {
                            lastStage=result.stage
                            sendButton.isEnabled=true
                            sendButton.alpha=1f
                            sendButton.text=if(result.stage==IssueFeedbackApi.Result.Stage.ATTACHMENTS) "重试附件并提交" else "重试原内容"
                            backButton.isEnabled=true
                            backButton.text=if(result.stage==IssueFeedbackApi.Result.Stage.FINAL) "暂不重试" else "返回修改"
                            val finalUnknown=result.stage==IssueFeedbackApi.Result.Stage.FINAL
                            AlertDialog.Builder(ctx).setTitle(when(result.stage) {
                                IssueFeedbackApi.Result.Stage.ATTACHMENTS -> "附件尚未上传成功"
                                IssueFeedbackApi.Result.Stage.BEFORE_FINAL -> "未提交 Issue"
                                IssueFeedbackApi.Result.Stage.FINAL -> "未收到提交成功确认"
                            })
                                .setMessage(if(finalUnknown) result.message+"\n反馈编号："+submission.requestId else result.message)
                                .setPositiveButton("返回",null).show()
                        }
                    }
                }.start()
            }
        }
    }
}
