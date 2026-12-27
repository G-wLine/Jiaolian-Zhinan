package com.example.jiaolian

import android.app.AlertDialog
import android.content.Context
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts

internal class TripExportEditsBackupUi(private val activity:MainActivity) {
    private val prefs by lazy { activity.getSharedPreferences("trip_export_local_v1",Context.MODE_PRIVATE) }
    private var busy=false
    private var selectedScope:TripManualBackupDb.Scope?=null
    private var refreshOnRestore:(()->Unit)?=null

    private fun alive()=!activity.isFinishing && !activity.isDestroyed
    private fun toast(text:String)=Toast.makeText(activity,text,Toast.LENGTH_SHORT).show()

    private val export=activity.registerForActivityResult(ActivityResultContracts.CreateDocument("application/x-sqlite3")) { uri ->
        val scope=selectedScope
        selectedScope=null
        if(uri==null || scope==null) {
            busy=false
            if(uri!=null && alive())toast("备份选择已失效，请重新选择")
        } else BackupProgress.run(activity,"备份面条站手动修改","整理记录",{ status->
            checkNotNull(activity.contentResolver.openOutputStream(uri,"wt")).use {
                TripManualBackupDb.export(activity,prefs,it,scope,status)
            }
        },{ write->
            busy=false
            if(alive())toast(write.fold({
                if(it>0)"已备份 $it 条手动修改组合" else "没有该类手动修改组合"
            },{ "备份失败，请重试" }))
        })
    }

    private val restore=activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val refresh=refreshOnRestore
        refreshOnRestore=null
        if(uri==null)busy=false else BackupProgress.run(activity,"恢复面条站手动修改","读取文件",{ status->
            val total=runCatching { activity.contentResolver.openAssetFileDescriptor(uri,"r")?.use { it.length } }.getOrNull()?.takeIf { it>0 }
            val edits=checkNotNull(activity.contentResolver.openInputStream(uri)).use {
                TripManualBackupDb.read(activity,it,total,status)
            }
            status("核对本机组合",0,null)
            edits to TripManualBackupDb.preview(activity,prefs,edits)
        },finish@{ read->
            if(!alive()) { busy=false;return@finish }
            val (edits,plan)=read.getOrElse {
                busy=false
                toast("无法读取面条站备份：文件损坏或格式不受支持")
                return@finish
            }
            if(plan.incoming.isEmpty()) {
                busy=false
                toast(if(edits.isEmpty())"备份没有手动修改" else "这些组合在本机已存在")
                return@finish
            }
            var confirmed=false
            AlertDialog.Builder(activity).setTitle("恢复面条站手动修改")
                .setMessage("将导入 ${plan.incoming.size} 个组合，启用 ${plan.activate.size} 条，另有 ${plan.inactive} 个仅保留，跳过 ${plan.duplicates} 个重复组合。不覆盖本机组合或新增暂存；保留的组合可以在表单的「历史组合」里选用。受影响的暂存需要重新确认。")
                .setNegativeButton("取消",null)
                .setPositiveButton("合并恢复") { _,_->
                    confirmed=true
                    BackupProgress.run(activity,"恢复面条站手动修改","写入数据库",{
                        TripManualBackupDb.restore(activity,prefs,edits,it)
                    },{ write->
                        busy=false
                        if(alive())write.fold({
                            refresh?.invoke()
                            toast("已导入 ${it.incoming.size} 个组合，跳过 ${it.duplicates} 个重复组合")
                        },{ toast("未能保存恢复结果，请重试") })
                    })
                }
                .create().apply { setOnDismissListener { if(!confirmed)busy=false } }.show()
        })
    }

    fun backup(context:Context) {
        if(busy)return
        val scopes=TripManualBackupDb.Scope.values()
        AlertDialog.Builder(context).setTitle("选择备份范围").setItems(scopes.map { it.title }.toTypedArray()) { _,i->
            prepare(context,scopes[i])
        }.setNegativeButton("取消",null).show()
    }

    private fun prepare(context:Context,scope:TripManualBackupDb.Scope) {
        if(busy)return
        busy=true
        BackupProgress.run(activity,scope.title,"检查可备份组合",{
            TripManualBackupDb.hasData(activity,prefs,scope)
        },finish@{ has->
            busy=false
            if(!alive())return@finish
            if(!has.getOrElse { toast("无法读取手动修改");return@finish }) {
                toast("没有该类手动修改组合")
                return@finish
            }
            AlertDialog.Builder(context).setTitle(scope.title)
                .setMessage("只备份手动修改的组合（含手动清空）。不含原始乘车记录或暂存列表。文件未加密，请妥善保管。")
                .setNegativeButton("取消",null)
                .setPositiveButton("选择保存位置") { _,_->
                    if(busy)return@setPositiveButton
                    busy=true
                    selectedScope=scope
                    runCatching { export.launch(BackupProgress.filename(scope.filename)) }.onFailure {
                        selectedScope=null
                        busy=false
                        toast("无法打开备份保存窗口")
                    }
                }.show()
        })
    }

    fun pickRestore(refresh:()->Unit) {
        if(busy)return
        busy=true
        refreshOnRestore=refresh
        runCatching { restore.launch(arrayOf("*/*")) }.onFailure {
            busy=false
            refreshOnRestore=null
            toast("无法打开备份选择窗口")
        }
    }
}
