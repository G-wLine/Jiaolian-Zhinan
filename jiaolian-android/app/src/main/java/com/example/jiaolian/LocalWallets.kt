package com.example.jiaolian

/** 按本次选择的应用解释文件，不跨卡复用数据。 */
data class LocalCard(val id:String, val name:String, val number:String, val printed:Boolean,
                     val type:String, val balance:String, val note:String, val iin:String?)

internal class LocalWallets(private val send:(String,String)->String) {
    private val master="00A40000023F00"
    private val balCmd="805C000204"
    private var mf=""
    private var mfSelected=false
    private var attempts=0
    private var standardSeen=false
    var city:CityUnionInfo?=null
        private set
    var shenzhen=false
        private set
    val cards=linkedMapOf<String,LocalCard>()
    private fun query(cmd:String,label:String="地方卡文件"):String {
        if(++attempts>48) return ""
        val r=send(cmd,label)
        return if(cmd.startsWith("00B0") && r.length==4 && r.startsWith("6C"))
            send(cmd.dropLast(2)+r.takeLast(2),label) else r
    }
    private fun file(id:Int,len:String="00")=query("00B0%02X00%s".format(128+id,len),"读取 SFI %02X".format(id)).body()
    private fun select(id:String)=query("00A4000002"+id,"选择目录")
    private fun balance(cmd:String=balCmd)=query(cmd,"查询余额").body(4)
    private fun digits(s:String)=s.valid() && s.all { it in '0'..'9' }
    private fun le(h:String)=h.chunked(2).reversed().joinToString("")
    private fun dates(h:String,i:Int,j:Int):Boolean {
        val a=h.part(i,i+4)
        val b=h.part(j,j+4)
        val pattern=Regex("(19|20|21)[0-9]{2}(0[1-9]|1[012])(0[1-9]|[12][0-9]|3[01])")
        return pattern.matches(a) && pattern.matches(b) && a<=b
    }
    private fun type(s:String,dict:Map<String,String> = emptyMap()) =
        if(s.valid()) s+"("+(dict[s]?:"未知卡种")+")" else ""
    private fun save(id:String,number:String,printed:Boolean,raw:String="",kind:String="") {
        val (name,city,iin)=regions.local.getValue(id)
        val cents=raw.takeUnless { it=="FFFFFFFF" }?.toLongOrNull(16)
        if(!number.valid() && cents==null) return
        val prev=cards[id]
        val shown=cents?.let { money(it,if(id=="mac") "MOP$" else "¥") } ?: prev?.balance ?: "—"
        val note=when {
            id=="ali" -> "联机账户，卡内余额仅供参考"
            iin.isNotBlank() -> "充值渠道参考"+city+"交联，以渠道实际支持为准"
            else -> name+"充值渠道暂未收录"
        }
        cards[id]=LocalCard(id,name,if(number.valid()) number else prev?.number?:"—",
            if(number.valid()) printed else prev?.printed==true,kind.ifBlank { prev?.type?:"—" },
            shown,note,iin.ifEmpty { null })
    }
    fun start(){
        mfSelected=query(master,"选择 MF").endsWith("9000")
        if(mfSelected) mf=file(5)
    }
    fun application(fci:String,aid:String,name:String=""){
        if(!fci.endsWith("9000")) return
        val df=CardSignals.fidAid(fci)
        if(aid.isNotEmpty() && df.isNotEmpty() && !df.startsWith(aid)) return
        val id=df.ifEmpty { aid }
        val title=id.chunked(2).map { it.toInt(16).toChar() }.joinToString("")
        val b=CardSignals.firstBasic(fci)
        when {
            id==CityUnionInfo.AID && !standardSeen -> {
                standardSeen=true
                val f=file(21,"1E")
                val base=CardSignals.cityBasic(fci).orEmpty()
                val normal=f.takeIf { CityUnionInfo.validBasic(it) }.orEmpty()
                val info=normal.ifEmpty { b }
                val bal=query(balCmd,"住建部查询余额")
                val raw=bal.body(4)
                when {
                    mf.part(2,4)=="0027" && info.length>=14 -> save("metro","",false,raw)
                    mf.startsWith("4E46434F53") && mf.contains("5275756279506179") && info.startsWith("7275") && digits(info.part(11,18)) ->
                        save("ru",info.part(11,18),true,raw)
                    mf.startsWith("4000") && Regex("801[0-9]{13}").matches(mf.part(20,28)) ->
                        save("xm",mf.part(20,28),true,raw,type(mf.part(36,38)))
                    Regex("4000[0-9]{12}").matches(mf.part(12,20)) && dates(mf,20,31) ->
                        save("cq",mf.part(12,20),false,raw)
                    base.isNotEmpty() || normal.isNotEmpty() || (raw.isNotEmpty() && raw!="FFFFFFFF") ->
                        city=CityUnionInfo.parse(mf,base,normal,bal,query(NfcReader.INIT_PURCHASE,"住建部初始化取额度"))
                }
            }
            title in listOf("PAY.SZT","AP1.SZT","SZT.WALLET.ENV") -> {
                shenzhen=true
                if("sz" in cards) return
                val f=file(21)
                val s=(if(f.length>=56) f else b).part(16,20)
                save("sz",if(s.valid()) le(s).toLong(16).toString() else "",false,balance())
            }
            Regex("SUXIN\\.DDF0[1-5]").matches(title) && "szsu" !in cards -> {
                val v=if(b.length>=56) b else file(21)
                save("szsu",if(v.length>=56) v.part(0,8) else "",true,balance("805C000104"),
                    type(v.part(8,9),mapOf("C4" to "平江区学生票")))
            }
            Regex("MOT\\.INTERCITY0[1-5]").matches(title) && "cz" !in cards -> {
                val v=if(b.length==60) b else file(21)
                save("cz",if(v.length==60) v.part(10,20) else "",false,balance())
            }
            (id=="B0C4C3C5CDA8C7AEB0FC" || title=="AMTJAVACARD" || name=="澳门通钱包") && "mac" !in cards -> {
                val f=file(21)
                if(f.length>=80 || id=="B0C4C3C5CDA8C7AEB0FC") save("mac",f.part(35,40),true,balance())
            }
            Regex("AP1\\.WHCTC(PBOC)?").matches(title) -> {
                val no=file(10).part(0,5)
                save("wh",if(digits(no)) no else "",true,balance(),type(b.part(14,16),regions.wuhan))
            }
            id.endsWith("593031") && id.length in 10..32 && "ali" !in cards ->
                save("ali",file(21).part(12,20),false,balance())
            title=="Nj-adf1" && "nj" !in cards -> save("nj",file(1).part(23,31),true,balance())
        }
    }

    private fun nativeFile(cmd:String):String {
        var r=query(cmd,"交通卡 DESFire")
        var prefix=""
        var more=3
        while(r.endsWith("91AF") && more-- > 0){
            prefix+=r.dropLast(4)
            r=query("90AF000000","交通卡续读")
        }
        return if(r.endsWith("9100")) prefix+r.dropLast(4) else ""
    }
    private fun desfire(){
        val ids=nativeFile("906A000000")
        if(ids.isEmpty() || ids.length%6!=0) return
        val list=ids.chunked(6)
        val yz="085A59" in list
        if("010000" !in list || (!yz && list.none { it in setOf("020000","084A4E","084A5A","004A4E","004A5A") })) return
        if(!query("905A00000301000000","交通卡应用").endsWith("9100")) return
        val files=nativeFile("906F000000").chunked(2)
        var no=""
        var raw=""
        for(id in files.filter { it=="0F" || it=="0E" }){
            val settings=nativeFile("90F5000001"+id+"00")
            if(settings.take(2) !in listOf("00","01")) continue
            val s=nativeFile("90BD000007"+id+"00000000000000").part(23,31)
            if(s.valid()){ no=s;break }
        }
        if(no.isEmpty()) return
        for(id in files.take(12)){
            if(!nativeFile("90F5000001"+id+"00").startsWith("02")) continue
            val v=nativeFile("906C000001"+id+"00")
            if(v.length==8 && v!="FFFFFFFF"){raw=le(v);break}
        }
        save(if(yz) "yz" else "df",no,true,raw)
    }
    fun fallback(){
        if(!mfSelected){desfire();return}
        if(!query(master).endsWith("9000")) return
        val bj=file(4)
        val cd=file(21)
        val selected=select("1001")
        if(selected.endsWith("9000")){
            val id=CardSignals.fidAid(selected)
            val d=file(21)
            if(!id.startsWith("A000000632") && d.length==100 && d.part(6,7)=="00" &&
                d.part(7,8) in listOf("01","02","03") && digits(d.part(10,20)) && dates(d,20,24)){
                save("etc",d.part(12,20),false,balance(),type(d.part(8,9)))
            }else if(!id.startsWith("A000000632") && cd.length>=70 && digits(cd.part(20,28)) && cd.part(20,28)==d.part(12,20) && cd.part(31,35)==d.part(20,24)){
                val card=file(26)
                val prefix=cd.part(29,31)
                val no=prefix+d.part(16,20)
                val my=prefix.valid() && prefix==card.part(28,30) && digits(no)
                save(if(my) "my" else "cd",if(my) no else d.part(12,20),my,balance())
            }else if(!id.startsWith("A000000632") && dates(bj,24,28) && bj.part(0,8).valid()){
                save("bj",bj.part(0,8),false,balance())
            }
        }
        if(cards.isNotEmpty()) return
        application(query("00A40400074E6A2D6164663100"),"4E6A2D61646631")
        for(fid in listOf("1006","1015","3F01","3F02","3F03","3F04","3F05")){
            if(cards.isNotEmpty() || city!=null) return
            application(select(fid),"")
        }
        if(cards.isEmpty() && city==null) desfire()
    }
}
