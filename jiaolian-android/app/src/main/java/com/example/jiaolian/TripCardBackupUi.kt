package com.example.jiaolian

import android.app.AlertDialog
import android.content.Context
import android.content.ContextWrapper
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts

/** Uses system file pickers; neither action uploads, transmits, or replaces a card package. */
internal class TripCardBackupUi(private val activity:MainActivity) {
    private var restoreChanged:(()->Unit)?=null
    private var busy=false
    private data class Request(val cardId:String?)
    private var pending:Request?=null
    private fun toast(text:String)=Toast.makeText(activity,text,Toast.LENGTH_SHORT).show()
    private fun alive()=!activity.isFinishing && !activity.isDestroyed

    private val export=activity.registerForActivityResult(ActivityResultContracts.CreateDocument("application/x-sqlite3")) { uri ->
        val request=pending
        pending=null
        if(uri==null || request==null) {
            busy=false
            if(uri!=null && alive())toast("备份选择已失效，请重新选择")
        } else BackupProgress.run(activity,"备份卡包","整理记录",{ status->
            val rows=TripCardPack(activity).backup(request.cardId)
            check(rows.isNotEmpty())
            checkNotNull(activity.contentResolver.openOutputStream(uri,"wt")).use {
                TripCardBackupSqlite.export(activity,rows,it,status)
            }
            rows.size
        },{ result->
            busy=false
            if(alive())toast(result.fold({ "已备份 $it 张卡" },{ "备份失败，请重试" }))
        })
    }

    private val restore=activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val refresh=restoreChanged
        restoreChanged=null
        if(uri==null)busy=false else BackupProgress.run(activity,"恢复卡包","读取文件",{ status->
            val total=runCatching { activity.contentResolver.openAssetFileDescriptor(uri,"r")?.use { it.length } }.getOrNull()?.takeIf { it>0 }
            val rows=checkNotNull(activity.contentResolver.openInputStream(uri)).use { TripCardBackupSqlite.read(activity,it,total,status) }
            status("核对本机卡包",0,null)
            rows to TripCardPack(activity).previewRestore(rows)
        },finish@{ result->
            if(!alive()) { busy=false;return@finish }
            val (rows,plan)=result.getOrElse {
                busy=false
                toast("无法读取卡包备份：文件损坏或格式不受支持")
                return@finish
            }
            if(!plan.fits || plan.add.isEmpty()) {
                busy=false
                toast(when {
                    !plan.fits -> "恢复后会超过卡包上限，未改动现有卡包"
                    rows.isEmpty() -> "备份中没有卡片"
                    else -> "备份中的卡都已存在，未改动现有卡包"
                })
                return@finish
            }
            var confirmed=false
            AlertDialog.Builder(activity)
                .setTitle("恢复卡包")
                .setMessage("备份共 ${rows.size} 张卡，将新增 ${plan.add.size} 张，跳过 ${plan.duplicates} 张已存在的卡，不覆盖本机内容。")
                .setNegativeButton("取消",null)
                .setPositiveButton("合并恢复") { _,_->
                    confirmed=true
                    BackupProgress.run(activity,"恢复卡包","写入数据库",{ TripCardPack(activity).restore(rows,it) },{ applied->
                        busy=false
                        if(alive())applied.fold({ actual ->
                            if(actual.fits) {
                                refresh?.invoke()
                                toast("已恢复 ${actual.add.size} 张，跳过 ${actual.duplicates} 张")
                            } else toast("恢复后会超过卡包上限，未改动现有卡包")
                        },{ toast("恢复失败，未改动现有卡包") })
                    })
                }
                .create().apply { setOnDismissListener { if(!confirmed)busy=false } }.show()
        })
    }

    fun menu(context:Context,refresh:()->Unit) {
        if(busy)return
        AlertDialog.Builder(context).setTitle("备份与恢复")
            .setItems(arrayOf("备份卡包","备份单卡","恢复")) { _,choice->
                when(choice) {
                    0 -> prepare(context,null)
                    1 -> {
                        val pack=TripCardPack(activity)
                        val rows=pack.read()
                        if(rows.isEmpty())toast("卡包为空")
                        else AlertDialog.Builder(context).setTitle("选择要备份的卡")
                            .setItems(rows.map { card->
                                listOf(pack.alias(card.id).ifBlank { card.name },card.last4).filter(String::isNotBlank).joinToString(" · ")
                            }.toTypedArray()) { _,i->prepare(context,rows[i]) }
                            .setNegativeButton("取消",null).show()
                    }
                    else -> pickRestore(refresh)
                }
            }.setNegativeButton("取消",null).show()
    }

    private fun prepare(context:Context,card:TripCardPack.Saved?) {
        if(busy)return
        if(card==null && TripCardPack(activity).read().isEmpty()) { toast("卡包为空");return }
        AlertDialog.Builder(context).setTitle(if(card==null)"备份卡包" else "备份单卡")
            .setMessage("备份包含卡号、昵称和已保存的交易记录，文件未加密，请妥善保管。")
            .setNegativeButton("取消",null)
            .setPositiveButton("选择保存位置") { _,_->
                if(busy)return@setPositiveButton
                busy=true
                pending=Request(card?.id)
                runCatching { export.launch(BackupProgress.filename(card?.name ?: "卡包")) }.onFailure {
                    pending=null
                    busy=false
                    toast("无法打开备份保存窗口")
                }
            }.show()
    }

    private fun pickRestore(refresh:()->Unit) {
        if(busy)return
        busy=true
        restoreChanged=refresh
        runCatching { restore.launch(arrayOf("*/*")) }.onFailure {
            busy=false
            restoreChanged=null
            toast("无法打开备份选择窗口")
        }
    }

    companion object {
        fun from(context:Context):TripCardBackupUi?=when(context) {
            is MainActivity -> context.tripCardBackup
            is ContextWrapper -> if(context.baseContext===context)null else from(context.baseContext)
            else -> null
        }
    }
}
