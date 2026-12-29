package com.example.jiaolian

/** 按本次选择的应用解释文件，不跨卡复用数据。 */
data class LocalCard(val id:String, val name:String, val number:String, val printed:Boolean,
                     val type:String, val balance:String, val note:String, val iin:String?, val cityTitle:String="", val hasMfDirectory:Boolean=false, val aids:Set<String> = emptySet(),
                     val issueDate:String="", val expiryDate:String="", val issuingCodes:List<String> = emptyList(), val walletSerial:String="",val trips:TripHistory?=null) {
    val applicationName get()=if(id=="my") "天府通" else name
}

internal data class MacauNumberUi(val serial:String,val face:String,val reason:String)
internal fun macauNumberUi(number:String,hasTransit:Boolean):MacauNumberUi {
    val face=number.takeIf { Regex("[0-9]{10}").matches(it) && it.valid() }.orEmpty()
    val reason=when {
        hasTransit -> "有交通部应用的卡，不显示澳门通卡面卡号。"
        face.isEmpty() -> "本次未读到有效的十位澳门通卡面卡号。"
        else -> ""
    }
    return MacauNumberUi(if(face.isEmpty()) "—" else "900100"+face,if(hasTransit) "" else face,reason)
}

internal class LocalWallets(private val send:(String,String)->String, private val sak:String="") {
    private val master="00A40000023F00"
    private val balCmd="805C000204"
    private var mf=""
    private var mfSelected=false
    private var attempts=0
    private var standardSeen=false
    private var activeAid=""
    private var activePublicFile=""
    private var activePublicFci=""
    var city:CityUnionInfo?=null
        private set
    var shenzhen=false
        private set
    val cards=linkedMapOf<String,LocalCard>()
    private fun query(cmd:String,label:String="地方卡文件"):String {
        if(!label.startsWith("交通记录") && ++attempts>100) return ""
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
    private fun save(id:String,number:String,printed:Boolean,raw:String="",kind:String="",usesMf:Boolean=false,dateFields:WalletDates=WalletDates()) {
        val (name,city,iin)=regions.local.getValue(id)
        val units=raw.takeUnless { it=="FFFFFFFF" }?.toLongOrNull(16)
        // Macau Pass stores tenths of MOP and includes a MOP 10 reserve.
        val cents=if(id=="mac") units?.takeIf {
            Regex("[0-9A-F]{8}").matches(raw) && it<0x80000000L
        }?.let { it*10L-1000L } else units
        if(!number.valid() && cents==null) return
        val prev=cards[id]
        val shown=cents?.let {
            money(it,if(id=="mac") "MOP$" else "¥") + (if(id=="mac") "(透支额度10)" else "")
        } ?: prev?.balance ?: "—"
        val note=when {
            id=="ali" -> "联机账户，卡内余额仅供参考"
            iin.isNotBlank() -> "充值渠道参考"+city+"交联，以渠道实际支持为准"
            else -> name+"充值渠道暂未收录"
        }
        val cityTitle=localCuCityTitle(city)
        val sourceCodes=localPublicRegion(activePublicFile,activePublicFci,cityTitle).ifEmpty { prev?.issuingCodes.orEmpty() }
        cards[id]=LocalCard(id,name,if(number.valid()) number else prev?.number?:"—",
            if(number.valid()) printed else prev?.printed==true,kind.ifBlank { prev?.type?:"—" },
            shown,note,iin.ifEmpty { null },cityTitle,usesMf && mfSelected && mf.isNotEmpty(),prev?.aids.orEmpty() + setOf(activeAid).filter { it.isNotEmpty() },
            dateFields.issue.ifEmpty { prev?.issueDate.orEmpty() },dateFields.expiry.ifEmpty { prev?.expiryDate.orEmpty() },sourceCodes)
        if(id !in listOf("df","yz") && (id!="xm" || activeAid==CityUnionInfo.AID)){
            val history=prev?.trips ?: runCatching { LocalTrips.read(id,::query) }.getOrNull()
            if(history!=null)cards[id]=cards.getValue(id).copy(trips=history)
        }
    }
    private fun named(id:String):String=query("00A40400%02X".format(id.length/2)+id+"00","选择地方应用")
    private val xiamen get()=mf.startsWith("4000") && Regex("801[0-9]{13}").matches(mf.part(20,28))
    private var special=""
    private fun mergeSpecial(){
        val card=cards["xm"]?:return
        if(special.isNotEmpty() && "专用" !in card.balance) cards["xm"]=card.copy(balance=card.balance+" / 专用"+special)
    }
    fun start(){
        mfSelected=query(master,"选择 MF").endsWith("9000")
        if(mfSelected) mf=file(5)
        if(xiamen) save("xm",mf.part(20,28),true,kind=type(mf.part(36,38)),usesMf=true)
    }
    fun application(fci:String,aid:String,name:String=""){
        if(!fci.endsWith("9000")) return
        val df=CardSignals.fidAid(fci)
        if(aid.isNotEmpty() && df.isNotEmpty() && !df.startsWith(aid)) return
        val id=df.ifEmpty { aid }
        val title=id.chunked(2).map { it.toInt(16).toChar() }.joinToString("")
        val b=CardSignals.firstBasic(fci)
        activeAid=id.takeIf { Regex("(?:[0-9A-F]{2}){5,16}").matches(it) }.orEmpty()
        activePublicFci=CardSignals.cityBasic(fci).orEmpty()
        try { when {
            id==CityUnionInfo.AID && !standardSeen -> {
                standardSeen=true
                val publicReply=query("00B095001E","读取 SFI 15")
                val f=publicReply.body().take(60)
                val base=CardSignals.cityBasic(fci).orEmpty()
                val normal=f.takeIf { CityUnionInfo.validBasic(it) }.orEmpty()
                activePublicFile=normal
                val info=normal.ifEmpty { base.ifEmpty { b } }
                val fallbackKind=CityUnionInfo.serialKind(normal.ifEmpty { base }.part(12,20))
                val bal=query(balCmd,"住建部查询余额")
                val raw=bal.body(4)
                when {
                    mf.part(2,4)=="0027" && info.length>=14 -> save("metro","",false,raw,fallbackKind,usesMf=true)
                    mf.startsWith("4E46434F53") && mf.contains("5275756279506179") && info.startsWith("7275") && digits(info.part(11,18)) ->
                        save("ru",info.part(11,18),true,raw,fallbackKind,usesMf=true)
                    xiamen ->
                        save("xm",mf.part(20,28),true,raw,type(mf.part(36,38)).ifEmpty { fallbackKind },usesMf=true)
                    Regex("4000[0-9]{12}").matches(mf.part(12,20)) && dates(mf,20,31) ->
                        save("cq",mf.part(12,20),false,raw,fallbackKind,usesMf=true)
                    base.isNotEmpty() || normal.isNotEmpty() || (raw.isNotEmpty() && raw!="FFFFFFFF") -> {
                        val init=query(NfcReader.INIT_PURCHASE,"住建部初始化取额度")
                        city=CityUnionInfo.parse(mf,base,normal,bal,init,sak,publicReply)
                        city?.let { card->city=card.copy(trips=runCatching { LocalTrips.read(card.cityCode,::query) }.getOrNull()) }
                    }
                }
            }
            xiamen && id==CityUnionInfo.AID.dropLast(1)+"2" && special.isEmpty() -> {
                special=balance().takeIf { it!="FFFFFFFF" }?.toLongOrNull(16)?.let { money(it,"¥") }.orEmpty()
            }
            title in listOf("PAY.SZT","AP1.SZT","SZT.WALLET.ENV") -> {
                shenzhen=true
                if("sz" in cards) return
                val f=file(21)
                val basic=if(f.length>=56) f else b
                activePublicFile=basic
                val s=basic.part(16,20)
                save("sz",if(s.valid()) le(s).toLong(16).toString() else "",false,balance(),
                    dateFields=if(basic.length==64) walletDates(basic,20,24) else WalletDates())
            }
            Regex("SUXIN\\.DDF0[1-5]").matches(title) && "szsu" !in cards -> {
                val v=if(b.length>=56) b else file(21)
                save("szsu",if(v.length>=56) v.part(0,8) else "",true,balance("805C000104"),
                    type(v.part(8,9),mapOf("C4" to "平江区学生票")),dateFields=walletDates(v,20,24))
            }
            Regex("MOT\\.INTERCITY0[1-5]").matches(title) && "cz" !in cards -> {
                val v=if(b.length==60) b else file(21)
                activePublicFile=v
                save("cz",if(v.length==60) v.part(10,20) else "",false,balance())
            }
            (id in setOf("B0C4C3C5CDA8C7AEB0FC","B0C4E954CDA8E558B0FC") || title=="AMTJAVACARD" || name=="澳门通钱包") && "mac" !in cards -> {
                val f=file(21)
                if((f.length>=80 && digits(f.part(35,40))) || id.endsWith("B0FC")) save("mac",f.part(35,40),true,balance(),dateFields=walletDates(f,20,24))
            }
            Regex("AP[1-9][0-9]*\\.WHCTC(PBOC)?").matches(title) -> {
                val no=file(10).part(0,5)
                if(digits(no)) save("wh",no,true,balance(),type(b.part(14,16),regions.wuhan),
                    dateFields=if(title=="AP1.WHCTC" && digits(no)) walletDates(mf,20,16) else WalletDates())
            }
            id.endsWith("593031") && id.length in 10..32 && "ali" !in cards ->
                save("ali",file(21).part(12,20),false,balance())
            title=="Nj-adf1" && "nj" !in cards -> save("nj",file(1).part(23,31),true,balance())
        } } finally { activeAid=""; activePublicFile=""; activePublicFci="" }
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
        if(!yz && list.none { it in setOf("020000","030000","040000","060000","080000","535542","084A4E","084A5A","004A4E","004A5A") }) return
        for(app in listOf("010000","085A59","084A4E","084A5A","004A4E","004A5A","020000","030000","040000","060000","080000","535542")){
            if(app !in list || !query("905A000003"+app+"00","交通卡应用").endsWith("9100")) continue
            desfireWallet(yz)
            if("yz" in cards || "df" in cards) return
        }
    }
    private fun desfireWallet(yz:Boolean){
        val files=nativeFile("906F000000").chunked(2)
        var no=""
        var raw=""
        for(id in files.filter { it=="0F" || it=="0E" }){
            val settings=nativeFile("90F5000001"+id+"00")
            if(settings.take(2) !in listOf("00","01")) continue
            val s=nativeFile("90BD000007"+id+"00000000000000").part(23,31)
            if(digits(s)){ no=s;break }
        }
        if(no.isEmpty()) return
        for(id in files.take(12)){
            if(!nativeFile("90F5000001"+id+"00").startsWith("02")) continue
            val v=nativeFile("906C000001"+id+"00")
            if(v.length==8 && v!="FFFFFFFF"){raw=le(v);break}
        }
        save(if(yz) "yz" else "df",no,true,raw)
    }
    fun fallback(cardNo:String="",other:Boolean=false){
        if(xiamen){
            if(cards["xm"]?.balance=="—") standardSeen=false
            for(i in 1..2){
                if(if(i==1) standardSeen else special.isNotEmpty()) continue
                val aid=CityUnionInfo.AID.dropLast(1)+i
                val result=named(aid)
                if(result.endsWith("6A82")){
                    val chosen=select("3F0"+i)
                    if(CardSignals.fidAid(chosen)==aid) application(chosen,aid)
                }else application(result,aid)
            }
            mergeSpecial()
            return
        }
        val unknown=cardNo.isEmpty() && !other && cards.isEmpty() && city==null
        val hint=cardNo.take(8)
        val sichuan=hint in setOf("31047808","31047800")
        if(!mfSelected && !sichuan){if(unknown || hint in setOf("31048300","31048301")) desfire();return}
        if(!unknown && !sichuan && hint !in setOf("31051700","31048300","31049600","31051400") && mf.isEmpty()) return
        val root=query(master)
        if(!root.endsWith("9000")) return
        val namedRoot=CardSignals.fidAid(root)=="D156000015CCECB8AECDA8BFA8"
        val bj=if(unknown || hint=="31051700") file(4) else ""
        val cd=file(21)
        val serial=cd.part(20,28)
        val possible=digits(serial) && dates(cd,31,31)
        var namedWallet=""
        if(possible || sichuan || namedRoot){
            for(aid in listOf("D156000015B9ABB9B2D3A6D3C3","D156000015D4C2C6B1D3A6D3C3","D156000015D0D0D2B5D3A6D3C3","D156000015BDF0C8DAD3A6D3C3")){
                if(named(aid).endsWith("9000")) {namedWallet=aid;break}
            }
            if(!query(master).endsWith("9000")) return
        }
        var secondary=""
        val tft=possible || sichuan || namedRoot || namedWallet.isNotEmpty()
        for(i in 1..(if(tft || unknown) 5 else 1)){
            if(tft && !query(master,"天府通复选 MF").endsWith("9000")) continue
            val selected=select("100"+i)
            if(!selected.endsWith("9000")) continue
            val id=CardSignals.fidAid(selected)
            if(id.startsWith("A000000632") || id.startsWith("A000000003869807")) continue
            if(id.isNotEmpty()){
                application(selected,id)
                if(!id.startsWith("D156000015") && !namedRoot) continue
            }
            val d=file(21)
            val linked=possible && serial==d.part(12,20) && cd.part(31,35)==d.part(20,24)
            val explicit=namedRoot || listOf("B9ABB9B2","D4C2C6B1","D0D0D2B5","BDF0C8DA").any { id=="D156000015"+it+"D3A6D3C3" }
            if(linked || (explicit && digits(d.part(12,20)) && dates(d,20,24))){
                if(i!=1){if(secondary.isEmpty()) secondary=d;continue}
                val walletSerial=d.part(12,20)
                val my=cd.part(2,4)=="6210" && d.part(2,4)=="6210"
                val prefix=cd.part(29,31)
                val number=prefix+d.part(16,20)
                val face=my && digits(prefix) && digits(number) && prefix==file(20).part(28,30)
                save(if(my) "my" else "cd",if(face) number else walletSerial,face,balance(),usesMf=true,dateFields=walletDates(d,20,24))
                val key=if(my) "my" else "cd"
                cards[key]?.let { card->
                    val pass=runCatching {
                        if(!query(master,"天府通复选 MF").endsWith("9000") || !select("1002").endsWith("9000"))null
                        else {
                            val account=file(21)
                            if(account.part(12,20)!=walletSerial)null else
                                TianfuPass.read(account,walletSerial,runCatching { balance() }.getOrDefault(""))
                        }
                    }.getOrNull()
                    val trips=card.trips ?: TripHistory()
                    cards[key]=card.copy(walletSerial=walletSerial,trips=if(pass==null)card.trips else
                        trips.copy(offers=trips.offers.filterNot { it.pass!=null }+pass))
                }
                return
            }
            if(i!=1) continue
            if(d.length==100 && d.part(6,7)=="00" && d.part(7,8) in listOf("01","02","03") && digits(d.part(10,20)) && dates(d,20,24)){
                save("etc",d.part(12,20),false,balance(),type(d.part(8,9)),dateFields=walletDates(d,20,24))
            }else if(dates(bj,24,28) && bj.part(0,8).valid()){
                save("bj",bj.part(0,8),false,balance(),usesMf=true,dateFields=walletDates(bj,24,28))
            }
        }
        if(secondary.isNotEmpty()) save("cd",secondary.part(12,20),false,usesMf=true,dateFields=walletDates(secondary,20,24))
        else if(namedWallet.isNotEmpty() && named(namedWallet).endsWith("9000")){
            val data=file(21)
            if(digits(data.part(12,20)) && dates(data,20,24))
                save("cd",data.part(12,20),false,if("B9ABB9B2" in namedWallet) balance() else "",usesMf=true,dateFields=walletDates(data,20,24))
        }
        if(unknown || hint=="31048300"){
            val aid="4E6A2D61646631"
            application(named(aid),aid)
            if("nj" !in cards && select("3F01").endsWith("9000")) application(named(aid),aid)
        }
        if(unknown || hint in setOf("31049600","31051400")){
            for(fid in ((6..14).map { "10%02d".format(it) }+listOf("1015","3F01","3F02","3F03","3F04","3F05"))){
                if("mac" in cards || "wh" in cards) break
                application(select(fid),"")
            }
        }
        if(unknown && cards.isEmpty() && city==null) desfire()
    }
}
