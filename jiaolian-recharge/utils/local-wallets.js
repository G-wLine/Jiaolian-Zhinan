// 每张卡独立建会话，地方文件只在命中对应应用或通过布局校验后解释。
const {AID, body, valid, part, validBasic, money, parse} = require('./city-union');
const rules = require('../data/transit-regions');
const MF = '00A40000023F00', BAL = '805C000204';
const digits = s => valid(s) && /^\d+$/.test(s);
const le = h => h.length===8 ? parseInt(h.match(/../g).reverse().join(''),16) : null;
const ascii = h => h.replace(/../g,b=>String.fromCharCode(parseInt(b,16)));
const hex = v => v.toString(16).toUpperCase().padStart(2,'0');
function dates(h,i,j) {
    const pair=[part(h,i,i+4),part(h,j,j+4)];
    return pair.every(d=>/^(19|20|21)\d{2}(0[1-9]|1[012])(0[1-9]|[12]\d|3[01])$/.test(d)) && pair[0]<=pair[1];
}
function create(send, fields, initCommand) {
    const local = {};
    let mf='', mfSelected=false, cityUnion=null, shenzhen=false, standardSeen=false, attempts=0;
    const query=async(cmd, name='地方卡文件')=>{
        if (++attempts>48) return '';
        const response=await new Promise(resolve=>send(cmd,h=>resolve(h||''),{cat:'地方钱包',name}));
        if (/^6C..$/.test(response) && cmd.startsWith('00B0')) {
            return new Promise(resolve=>send(cmd.slice(0,-2)+response.slice(2),h=>resolve(h||''),{cat:'地方钱包',name}));
        }
        return response;
    };
    const file=async(id,len='00')=>body(await query('00B0'+hex(128+id)+'00'+len,'读取 SFI '+hex(id)));
    const balance=async(cmd=BAL)=>body(await query(cmd,'查询余额'),4);
    const select=async(id)=>query('00A4000002'+id,'选择目录');
    function save(key,no,printed,raw='',kind='') {
        const [name,city,channelIin]=rules.local[key];
        const number=valid(no) ? no : '';
        const cents=raw && raw!=='FFFFFFFF' ? parseInt(raw,16) : null;
        if (!number && cents==null) return;
        const prev=local[key] && local[key].page;
        const nfcBalance=cents==null ? (prev ? prev.nfcBalance : '—') : money(cents,key==='mac'?'MOP$':'¥');
        local[key]={channelIin,page:{nfcCardName:name,nfcCardNo:number || (prev && prev.nfcCardNo) || '—',
            nfcPrinted:number?printed:!!(prev && prev.nfcPrinted),nfcCardType:kind || (prev && prev.nfcCardType) || '—',nfcBalance,
            nfcRemark:key==='ali'?'联机账户，卡内余额仅供参考':channelIin?'充值渠道参考'+city+'交联，以渠道实际支持为准':name+'充值渠道暂未收录'}};
    }
    const type=(s,dict={})=>valid(s)?s+'('+(dict[s]||'未知卡种')+')':'';
    async function start() {
        mfSelected=(await query(MF,'选择 MF')).endsWith('9000');
        if(mfSelected) mf=await file(5);
    }
    async function application(fci, aid, name='') {
        if(!fci.endsWith('9000')) return;
        const tlvs=fields(fci,['84','4F','9F0C']);
        const df=(tlvs.find(t=>t.tag!=='9F0C')||{}).value||'';
        if(aid && df && !df.startsWith(aid)) return;
        const id=df||aid||'', title=ascii(id);
        const blocks=tlvs.filter(t=>t.tag==='9F0C').map(t=>t.value);
        let b=blocks[0]||'';
        if(id===AID && !standardSeen) {
            standardSeen=true;
            const f=await file(21,'1E');
            const base=blocks.find(validBasic)||'';
            const normal=validBasic(f)?f:'';
            const info=normal||b;
            const bal=await query(BAL,'住建部查询余额');
            const raw=body(bal,4);
            if(part(mf,2,4)==='0027' && info.length>=14) {
                save('metro','',false,raw);
                return;
            }
            if(mf.startsWith('4E46434F53') && mf.includes('5275756279506179') && info.startsWith('7275') && digits(part(info,11,18))) {
                save('ru',part(info,11,18),true,raw);
                return;
            }
            if(mf.startsWith('4000') && /^801\d{13}$/.test(part(mf,20,28))) {
                save('xm',part(mf,20,28),true,raw,type(part(mf,36,38)));
                return;
            }
            if(/^4000\d{12}$/.test(part(mf,12,20)) && dates(mf,20,31)) {
                save('cq',part(mf,12,20),false,raw);
                return;
            }
            if(!base && !normal && (!raw || raw==='FFFFFFFF')) return;
            const init=await query(initCommand,'住建部初始化取额度');
            cityUnion=parse(mf,base,normal,bal,init);
        } else if(['PAY.SZT','AP1.SZT','SZT.WALLET.ENV'].includes(title)) {
            shenzhen=true;
            if(local.sz) return;
            const f=await file(21);
            const s=part(f.length>=56?f:b,16,20);
            save('sz',valid(s)?String(le(s)):'',false,await balance());
        } else if(/^SUXIN\.DDF0[1-5]$/.test(title) && !local.szsu) {
            if(b.length<56) b=await file(21);
            const t=part(b,8,9);
            save('szsu',b.length>=56?part(b,0,8):'',true,await balance('805C000104'),type(t,{C4:'平江区学生票'}));
        } else if(/^MOT\.INTERCITY0[1-5]$/.test(title) && !local.cz) {
            if(b.length!==60) b=await file(21);
            save('cz',b.length===60?part(b,10,20):'',false,await balance());
        } else if((id==='B0C4C3C5CDA8C7AEB0FC' || title==='AMTJAVACARD' || name==='澳门通钱包') && !local.mac) {
            const f=await file(21);
            if(f.length>=80 || id==='B0C4C3C5CDA8C7AEB0FC') save('mac',part(f,35,40),true,await balance());
        } else if(/^AP1\.WHCTC(PBOC)?$/.test(title)) {
            const no=part(await file(10),0,5);
            save('wh',digits(no)?no:'',true,await balance(),type(part(b,14,16),rules.wuhan));
        } else if(id.endsWith('593031') && id.length>=10 && id.length<=32 && !local.ali) {
            const f=await file(21);
            save('ali',part(f,12,20),false,await balance());
        } else if(title==='Nj-adf1' && !local.nj) {
            save('nj',part(await file(1),23,31),true,await balance());
        }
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
        if(!list.includes('010000') || !(yz || list.some(id=>['020000','084A4E','084A5A','004A4E','004A5A'].includes(id)))) return;
        if(!(await query('905A00000301000000','交通卡应用')).endsWith('9100')) return;
        const files=(await native('906F000000')).match(/../g)||[];
        let no='',raw='';
        for(const id of files.filter(id=>id==='0F'||id==='0E')){
            const settings=await native('90F5000001'+id+'00');
            if(!['00','01'].includes(settings.slice(0,2))) continue;
            const v=await native('90BD000007'+id+'00000000000000');
            const s=part(v,23,31);
            if(valid(s)){ no=s; break; }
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
    // 标准探针未得到钱包时才做扩展探测，FID 成功本身不能证明城市。
    async function fallback() {
        if(!mfSelected) {await desfire();return;}
        if(!(await query(MF)).endsWith('9000')) return;
        const bj=await file(4);
        const cd=await file(21);
        const selected=await select('1001');
        if(selected.endsWith('9000')){
            const id=(fields(selected,['84'])[0]||{}).value||'';
            const d=await file(21);
            if(!id.startsWith('A000000632') && d.length===100 && part(d,6,7)==='00'
                && /^0[123]$/.test(part(d,7,8)) && digits(part(d,10,20)) && dates(d,20,24)){
                save('etc',part(d,12,20),false,await balance(),type(part(d,8,9)));
            } else if(!id.startsWith('A000000632') && cd.length>=70 && digits(part(cd,20,28)) && part(cd,20,28)===part(d,12,20)
                && part(cd,31,35)===part(d,20,24)) {
                const card=await file(26),prefix=part(cd,29,31),no=prefix+part(d,16,20);
                const my=valid(prefix)&&prefix===part(card,28,30)&&digits(no);
                save(my?'my':'cd',my?no:part(d,12,20),my,await balance());
            } else if(!id.startsWith('A000000632') && dates(bj,24,28) && valid(part(bj,0,8))) {
                save('bj',part(bj,0,8),false,await balance());
            }
        }
        if(Object.keys(local).length) return;
        await application(await query('00A40400074E6A2D6164663100'),'4E6A2D61646631');
        for(const fid of ['1006','1015','3F01','3F02','3F03','3F04','3F05']){
            if(Object.keys(local).length || cityUnion) return;
            await application(await select(fid),'');
        }
        if(!Object.keys(local).length && !cityUnion) await desfire();
    }
    return {start,application,fallback,local,get city(){return cityUnion;},get sz(){return shenzhen;}};
}
module.exports={create, needsF:r=>!!r.lingnan||r.shenzhen||rules.octopus.some(prefix=>(r.cardNo||'').startsWith(prefix))};
