const {localPublicRegion}=require('./city-union');
// 每张卡独立建会话，地方文件只在命中对应应用或通过布局校验后解释。
const {AID, body, valid, part, validBasic, money, parse, serialKind, localCityTitle, datePair} = require('./city-union');
const rules = require('../data/transit-regions');
const lingnanCities={ '01':'广州','25':'珠海','30':'汕尾','35':'江门','40':'肇庆','42':'中山','48':'惠州','50':'湛江','51':'汕头','52':'韶关','53':'河源','54':'阳江','55':'清远','56':'茂名','57':'梅州','59':'揭阳','60':'云浮','61':'潮州' };
const MF = '00A40000023F00', BAL = '805C000204';
const digits = s => valid(s) && /^\d+$/.test(s);
const le = h => h.length===8 ? parseInt(h.match(/../g).reverse().join(''),16) : null;
const ascii = h => h.replace(/../g,b=>String.fromCharCode(parseInt(b,16)));
const hex = v => v.toString(16).toUpperCase().padStart(2,'0');
function dates(h,i,j) {
    const pair=[part(h,i,i+4),part(h,j,j+4)];
    return pair.every(d=>/^(19|20|21)\d{2}(0[1-9]|1[012])(0[1-9]|[12]\d|3[01])$/.test(d)) && pair[0]<=pair[1];
}
function create(send, fields, initCommand, sak) {
    const local = {};
    let activeAid='', activePublicFci='', activePublicFile='', mf='', mfSelected=false, cityUnion=null, shenzhen=false, standardSeen=false, attempts=0;
    const query=async(cmd, name='地方卡文件')=>{
        if (++attempts>80) return '';
        const response=await new Promise(resolve=>send(cmd,h=>resolve(h||''),{cat:'地方钱包',name}));
        if (/^6C..$/.test(response) && cmd.startsWith('00B0')) {
            return new Promise(resolve=>send(cmd.slice(0,-2)+response.slice(2),h=>resolve(h||''),{cat:'地方钱包',name}));
        }
        return response;
    };
    const file=async(id,len='00')=>body(await query('00B0'+hex(128+id)+'00'+len,'读取 SFI '+hex(id)));
    const balance=async(cmd=BAL)=>body(await query(cmd,'查询余额'),4);
    const select=async(id)=>query('00A4000002'+id,'选择目录');
    function save(key,no,printed,raw='',kind='',usesMf=false,dateFields={}) {
        const [name,city,channelIin]=rules.local[key];
        const number=valid(no) ? no : '';
        const units=raw && raw!=='FFFFFFFF' ? parseInt(raw,16) : null;
        // Macau Pass stores tenths of MOP and includes a MOP 10 reserve.
        const cents=key!=='mac' ? units : /^[0-9A-F]{8}$/.test(raw) && units<0x80000000
            ? units*10-1000 : null;
        if (!number && cents==null) return;
        const prev=local[key] && local[key].page;
        const nfcBalance=cents==null ? (prev ? prev.nfcBalance : '—') : money(cents,key==='mac'?'MOP$':'¥') + (key==='mac'?'(透支额度10)':'');
        const cityTitle=localCityTitle(city);
        const sources=localPublicRegion(activePublicFile,activePublicFci,cityTitle);
        local[key]={channelIin,page:{nfcIssuerCode:sources.nfcIssuerCode || prev?.nfcIssuerCode || '',
            nfcCityCode:sources.nfcCityCode || prev?.nfcCityCode || '',nfcCardName:name,nfcCardNo:number || (prev && prev.nfcCardNo) || '—',
            nfcIsoAids:[...new Set([...(prev && prev.nfcIsoAids || []),...(activeAid?[activeAid]:[])])],nfcCityTitle:localCityTitle(city),nfcOwnDirectories:usesMf&&mfSelected&&mf?['MF']:[],
            nfcIssueDate:dateFields.nfcIssueDate || (prev && prev.nfcIssueDate) || '—',
            nfcExpiryDate:dateFields.nfcExpiryDate || (prev && prev.nfcExpiryDate) || '—',
            nfcPrinted:number?printed:!!(prev && prev.nfcPrinted),nfcCardType:kind || (prev && prev.nfcCardType) || '—',nfcBalance,
            nfcRemark:key==='ali'?'联机账户，卡内余额仅供参考':channelIin?'充值渠道参考'+city+'交联，以渠道实际支持为准':name+'充值渠道暂未收录'}};
    }
    const type=(s,dict={})=>valid(s)?s+'('+(dict[s]||'未知卡种')+')':'';
    let special='';
    const xm=()=>mf.startsWith('4000') && /^801[0-9]{13}$/.test(part(mf,20,28));
    const named=id=>query('00A40400'+hex(id.length/2)+id+'00','选择地方应用');
    async function start() {
        mfSelected=(await query(MF,'选择 MF')).endsWith('9000');
        if(mfSelected) mf=await file(5);
        if(xm()) save('xm',part(mf,20,28),true,'',type(part(mf,36,38)),true);
    }
    async function application(fci, aid, name='') {
        if(!fci.endsWith('9000')) return;
        const tlvs=fields(fci,['84','4F','9F0C']);
        const df=(tlvs.find(t=>t.tag!=='9F0C')||{}).value||'';
        if(aid && df && !df.startsWith(aid)) return;
        const id=df||aid||'', title=ascii(id);
        const blocks=tlvs.filter(t=>t.tag==='9F0C').map(t=>t.value.slice(0,60));
        let b=blocks[0]||'';
        activeAid=/^(?:[0-9A-F]{2}){5,16}$/.test(id)?id:'';
        activePublicFci=blocks.find(validBasic)||'';
        try { if(id===AID && !standardSeen) {
            standardSeen=true;
            const publicReply=await query('00B095001E','读取 SFI 15');
            const f=body(publicReply).slice(0,60);
            const base=blocks.find(validBasic)||'';
            const normal=validBasic(f)?f:'';
            activePublicFile=normal;
            const info=normal||b;
            const fallbackKind=serialKind(part(normal||base,12,20));
            const bal=await query(BAL,'住建部查询余额');
            const raw=body(bal,4);
            if(part(mf,2,4)==='0027' && info.length>=14) {
                save('metro','',false,raw,fallbackKind,true);
                return;
            }
            if(mf.startsWith('4E46434F53') && mf.includes('5275756279506179') && info.startsWith('7275') && digits(part(info,11,18))) {
                save('ru',part(info,11,18),true,raw,fallbackKind,true);
                return;
            }
            if(mf.startsWith('4000') && /^801\d{13}$/.test(part(mf,20,28))) {
                save('xm',part(mf,20,28),true,raw,type(part(mf,36,38))||fallbackKind,true);
                return;
            }
            if(/^4000\d{12}$/.test(part(mf,12,20)) && dates(mf,20,31)) {
                save('cq',part(mf,12,20),false,raw,fallbackKind,true);
                return;
            }
            if(!base && !normal && (!raw || raw==='FFFFFFFF')) return;
            const init=await query(initCommand,'住建部初始化取额度');
            cityUnion=parse(mf,base,normal,bal,init,sak,publicReply);
        } else if(xm() && id===AID.slice(0,-1)+'2' && !special){
            const value=await balance();
            if(value && value!=='FFFFFFFF') special=money(parseInt(value,16),'¥');
        } else if(['PAY.SZT','AP1.SZT','SZT.WALLET.ENV'].includes(title)) {
            shenzhen=true;
            if(local.sz) return;
            const f=await file(21);
            const basic=f.length>=56?f:b;
            activePublicFile=basic;
            const s=part(basic,16,20);
            save('sz',valid(s)?String(le(s)):'',false,await balance(),'',false,
                basic.length===64?datePair(basic,20,24):{});
        } else if(/^SUXIN\.DDF0[1-5]$/.test(title) && !local.szsu) {
            if(b.length<56) b=await file(21);
            const t=part(b,8,9);
            save('szsu',b.length>=56?part(b,0,8):'',true,await balance('805C000104'),type(t,{C4:'平江区学生票'}));
        } else if(/^MOT\.INTERCITY0[1-5]$/.test(title) && !local.cz) {
            if(b.length!==60) b=await file(21);
            activePublicFile=b;
            save('cz',b.length===60?part(b,10,20):'',false,await balance());
        } else if((['B0C4C3C5CDA8C7AEB0FC','B0C4E954CDA8E558B0FC'].includes(id) || title==='AMTJAVACARD' || name==='澳门通钱包') && !local.mac) {
            const f=await file(21);
            if((f.length>=80 && digits(part(f,35,40))) || id.endsWith('B0FC')) save('mac',part(f,35,40),true,await balance(),'',false,datePair(f,20,24));
        } else if(/^AP[1-9][0-9]*\.WHCTC(PBOC)?$/.test(title)) {
            const no=part(await file(10),0,5);
            if(digits(no)) save('wh',no,true,await balance(),type(part(b,14,16),rules.wuhan),false,
                title==='AP1.WHCTC' && digits(no)?datePair(mf,20,16):{});
        } else if(id.endsWith('593031') && id.length>=10 && id.length<=32 && !local.ali) {
            const f=await file(21);
            save('ali',part(f,12,20),false,await balance());
        } else if(title==='Nj-adf1' && !local.nj) {
            save('nj',part(await file(1),23,31),true,await balance());
        } } finally {activeAid=''; activePublicFci=''; activePublicFile='';}
    }
    async function native(cmd) {
        let r=await query(cmd,'交通卡 DESFire'), data='';
        for(let i=0;i<3 && r.endsWith('91AF');i++){
            data+=r.slice(0,-4);
            r=await query('90AF000000','交通卡续读');
        }
        return r.endsWith('9100') ? data+r.slice(0,-4) : '';
    }
    async function desfire() {
        const ids=await native('906A000000');
        if(!ids || ids.length%6) return;
        const list=ids.match(/.{6}/g);
        const yz=list.includes('085A59');
        if(!yz && !list.some(id=>['020000','084A4E','084A5A','004A4E','004A5A'].includes(id))) return;
        for(const aid of ['010000','085A59','084A4E','084A5A','004A4E','004A5A','020000']){
            if(!list.includes(aid) || !(await query('905A000003'+aid+'00','交通卡应用')).endsWith('9100')) continue;
            await desfireWallet(yz);
            if(local.yz||local.df) return;
        }
    }
    async function desfireWallet(yz){
        const files=(await native('906F000000')).match(/../g)||[];
        let no='',raw='';
        for(const id of files.filter(id=>id==='0F'||id==='0E')){
            const settings=await native('90F5000001'+id+'00');
            if(!['00','01'].includes(settings.slice(0,2))) continue;
            const v=await native('90BD000007'+id+'00000000000000');
            const s=part(v,23,31);
            if(digits(s)){ no=s; break; }
        }
        if(!no) return;
        for(const id of files.slice(0,12)){
            const settings=await native('90F5000001'+id+'00');
            if(!settings.startsWith('02')) continue;
            const v=await native('906C000001'+id+'00');
            if(v.length===8 && v!=='FFFFFFFF') {raw=v.match(/../g).reverse().join('');break;}
        }
        save(yz?'yz':'df',no,true,raw);
    }
    async function fallback(cardNo='',other=false) {
        if(xm()){
            if(local.xm?.page.nfcBalance==='—') standardSeen=false;
            for(const i of [1,2]){
                if(i===1?standardSeen:special) continue;
                const aid=AID.slice(0,-1)+i;
                let result=await named(aid);
                if(result.endsWith('6A82')){
                    result=await select('3F0'+i);
                    if((fields(result,['84'])[0]||{}).value!==aid) continue;
                }
                await application(result,aid);
            }
            if(special && !local.xm.page.nfcBalance.includes('专用')) local.xm.page.nfcBalance+=' / 专用'+special;
            return;
        }
        const unknown=!cardNo&&!other&&!cityUnion&&!Object.keys(local).length;
        const hint=cardNo.slice(0,8),sichuan=['31047808','31047800'].includes(hint);
        if(!mfSelected){if(unknown || ['31048300','31048301'].includes(hint)) await desfire();return;}
        if(!unknown&&!sichuan&&!['31051700','31048300','31049600','31051400'].includes(hint)&&!mf) return;
        if(!(await query(MF)).endsWith('9000')) return;
        const bj=unknown||hint==='31051700'?await file(4):'';
        const cd=await file(21), serial=part(cd,20,28);
        const possible=digits(serial)&&dates(cd,31,31);
        if(possible||sichuan){
            for(const aid of ['D156000015B9ABB9B2D3A6D3C3','D156000015D4C2C6B1D3A6D3C3','D156000015D0D0D2B5D3A6D3C3']){
                if((await named(aid)).endsWith('9000')) break;
            }
            if(!(await query(MF)).endsWith('9000')) return;
        }
        for(let i=1;i<=(possible||unknown?5:1);i++){
            const selected=await select('100'+i);
            if(!selected.endsWith('9000')) continue;
            const id=(fields(selected,['84'])[0]||{}).value||'';
            if(id.startsWith('A000000632')||id.startsWith('A000000003869807')) continue;
            if(id){
                await application(selected,id);
                if(!id.startsWith('D156000015')) continue;
            }
            const d=await file(21);
            if(possible&&serial===part(d,12,20)&&part(cd,31,35)===part(d,20,24)){
                if(i!==1) continue;
                const my=part(cd,2,4)==='6210'&&part(d,2,4)==='6210';
                const prefix=part(cd,29,31), no=prefix+part(d,16,20);
                const face=my&&digits(prefix)&&digits(no)&&prefix===part(await file(20),28,30);
                save(my?'my':'cd',face?no:serial,face,await balance(),'',true,datePair(d,20,24));
                const page=local[my?'my':'cd'].page;
                try {
                    if((await query(MF,'天府通复选 MF')).endsWith('9000') && (await select('1002')).endsWith('9000')){
                        const account=await file(21);
                        if(part(account,12,20)===serial) {
                            const amount=await balance().catch(()=>'');
                            page.nfcPass=require('./fares').pass(account,serial,amount);
                        }
                    }
                } catch (_) { /* 次卡失败仍保留已读主钱包 */ }
                page.nfcFaceNumber=face?no:'';
                page.nfcCardNo=serial;
                page.nfcFaceNumberReason=face?'':'本次未读到可核对的卡面号码，保留钱包序列号。';
                return;
            }
            if(i!==1) continue;
            if(d.length===100 && part(d,6,7)==='00' && /^0[123]$/.test(part(d,7,8)) && digits(part(d,10,20)) && dates(d,20,24)){
                save('etc',part(d,12,20),false,await balance(),type(part(d,8,9)),false,datePair(d,20,24));
            } else if(dates(bj,24,28)&&valid(part(bj,0,8))){
                save('bj',part(bj,0,8),false,await balance(),'',true,datePair(bj,24,28));
            }
        }
        if(unknown||hint==='31048300'){
            const aid='4E6A2D61646631';
            await application(await named(aid),aid);
            if(!local.nj&&(await select('3F01')).endsWith('9000')) await application(await named(aid),aid);
        }
        if(unknown||['31049600','31051400'].includes(hint)){
            for(const fid of ['1006','1007','1008','1009','1010','1011','1012','1013','1014','1015','3F01','3F02','3F03','3F04','3F05']){
                if(local.mac||local.wh) break;
                await application(await select(fid),'');
            }
        }
        if(unknown&&!Object.keys(local).length&&!cityUnion) await desfire();
    }
    return {start,application,fallback,local,get city(){return cityUnion;},get sz(){return shenzhen;}};
}
function macauNumberUi(number,hasTransit) {
    const face=digits(number) && /^[0-9]{10}$/.test(number) ? number : '';
    return {
        nfcCardNo:face?'900100'+face:'—',
        nfcFaceNumber:hasTransit?'':face,
        nfcFaceNumberReason:hasTransit?'有交通部应用的卡，不显示澳门通卡面卡号。':
            face?'':'本次未读到有效的十位澳门通卡面卡号。'
    };
}
module.exports={create,macauNumberUi, lingnanTitle:place=>localCityTitle(lingnanCities[place]||''), needsF:r=>!!r.lingnan||r.shenzhen||rules.octopus.some(prefix=>(r.cardNo||'').startsWith(prefix))};
