// 仅使用本次实际选中的应用。PPSE 中列出但选不到的银联应用单独标记。
const bins = require('../data/bank-bins');
const union = {
    A000000333010101:'银联借记', A000000333010102:'银联贷记', A000000333010103:'银联准贷记'
};
const walletAid='A000000632010105', cashAid='A000000632010106';
const names=Object.assign({[walletAid]:'电子钱包',[cashAid]:'电子现金'},union);
const unavailable=sw=>['6A82','6A81','6283','6999','6985'].includes(sw);
function inspect(res) {
    const probes=res.probes||[], entry=probes.find(p=>p.cat==='PPSE')||{};
    const listed=res.pseAids||[], errors=new Set(), priorities={};
    const restricted=p=>p.cat==='金融' && (p.denied || ['ERR','6982','6985','6986'].includes(String(p.sw).toUpperCase()));
    const status=aid=>{const p=probes.find(p=>p.aid===aid);return p ? restricted(p)?'受限':p.present?'9000':p.sw||'ERR' : '未探测';};
    const transit=!!res.cardNo||status(walletAid)==='9000';
    if(entry.present && entry.directory) {
        const direct=require('./nfc').directFields;
        const read=hex=>{
            const list=direct(hex);
            if(list.some(x=>x.tag==='ERR')) errors.add('TLV格式');
            return list;
        };
        const one=(list,tag)=>{
            const all=list.filter(x=>x.tag===tag);
            if(all.length!==1) errors.add(tag+(all.length?'重复':'缺失'));
            return all.length ? all[0].value : '';
        };
        const root=read(entry.directory.slice(0,-4));
        const fci=read(one(root,'6F'));
        if(root.length!==1 || one(fci,'84')!=='325041592E5359532E4444463031') errors.add('FCI名称或结构');
        const entries=read(one(read(one(fci,'A5')),'BF0C')).filter(x=>x.tag==='61');
        if(!entries.length) errors.add('61缺失');
        for(const row of entries) {
            const fields=read(row.value), aid=one(fields,'4F'), label=one(fields,'50'), priority=one(fields,'87');
            if(new Set(fields.map(f=>f.tag)).size!==fields.length) errors.add('入口标签重复');
            if(aid.length<10||aid.length>32) errors.add('4F长度');
            if(label.length<8||label.length>32) errors.add('50长度');
            if(!/^0[0-9A-F]$/.test(priority)) errors.add('87优先级');
            const kernel=fields.find(f=>f.tag==='9F2A');
            if(kernel && (kernel.value.length!==16 || !/^0[1-7]/.test(kernel.value))) errors.add('内核识别号');
            priorities[aid]=priority;
        }
        if(new Set(listed).size!==listed.length) errors.add('AID重复');
        if(transit && !listed.includes(walletAid)) errors.add('缺少电子钱包');
        if(transit && status(cashAid)==='9000' && !listed.includes(cashAid)) errors.add('电子现金未列出');
        for(const aid of listed) if(unavailable(status(aid))) errors.add((names[aid]||aid)+'无法选择');
    } else if(transit && unavailable(entry.sw)) errors.add('PPSE不存在');
    const cashStatus=status(cashAid);
    const cash=cashStatus==='9000'?'有':unavailable(cashStatus)?
        listed.includes(cashAid)?'假':entry.present||unavailable(entry.sw)?'无':'—':'—';
    const text=(listed.map(a=>names[a]||a).join('、') || (entry.present||unavailable(entry.sw)?'无':'—'))+(errors.size?'(异常)':'');
    const log='PPSE命中项 '+text+' '+listed.map(a=>a+' 优先级 '+(priorities[a]||'—')+' SELECT '+status(a)).join('，')
        +(errors.size?' 原因 '+[...errors].join('、'):'');
    return {cash,text,log,denied:probes.some(restricted),status};
}
function classify(res,areaName) {
    const ppse=inspect(res);
    const labelsByApp = new Map();
    let bank = '';
    const counted=new Set(), selected=new Set(), other=new Set();
    const transitFids=new Set();
    let cash=false;
    for (const p of res.probes||[]) {
        if(!p || !p.present) continue;
        const name=p.name||'';
        if(p.cat==='交通部' && name.startsWith('FID')) {
            transitFids.add(name.slice(3).split('(')[0]);
            continue;
        }
        switch(p.cat) {
            case 'TUnion': if(name==='交通部电子现金') cash=true; break;
            case '金融': {
                const app = union[p.aid] || name;
                const issuer = bins.bankOfPan(p.pan || '');
                selected.add(app);
                // 卡名沿用首个已知银行，应用标签只取该应用的识别结果。
                if (!bank) bank = issuer;
                labelsByApp.set(app, issuer ? issuer + app.replace('银联','') : p.pan ? app : '空' + app);
                break;
            }
            case '住建部':
                if(!name.startsWith('FID') && (name.startsWith('城市一卡通1-')||p.aid==='A00000000386980701')) counted.add('住建部');
                else other.add('其他住建部');
                break;
            case '羊城通': counted.add('岭南通'); break;
            case '数字人民币': case '苏州通': case '澳门通': case '龙城通': case '深圳通':
                counted.add(p.cat); break;
        }
    }
    if(res.octopus) counted.add('八达通');
    const listed=new Set((res.pseAids||[]).map(x=>String(x).toUpperCase()));
    const labels=[];
    for(const aid of Object.keys(union)) if(listed.has(aid) && unavailable(ppse.status(aid)) && !selected.has(union[aid])) labels.push('假'+union[aid]);
    selected.forEach(n=>labels.push(labelsByApp.get(n)));
    if(counted.has('住建部')) other.delete('其他住建部');
    const apps=[...other,...counted,...labels];
    const count=counted.size+(selected.size?1:0);
    const marks=[count===0?'单标':count===1?'双标':'三标',...counted,...labels,
        res.algorithm==='01'?'国密':res.algorithm==='02'?'双算法':'国际',cash?'双应用':'电子钱包'];
    if(selected.has('银联借记')) marks.push('金融借记');
    if(counted.has('数字人民币')) marks.push('数币');
    if(counted.has('住建部')) marks.push('住建');
    const human=!!(res.ssse && res.ssse.present);
    return {ppse,issuer:res.issuer || '',human,bank,marks,apps,transit1001:transitFids.has('1001'),transit1002:transitFids.has('1002'),issueAreaCode:human?(res.ssse.issueAreaCode||res.ssse.initAreaCode||''):'',issueAreaName:human?areaName(res.ssse.issueAreaCode||res.ssse.initAreaCode||''):'',
        housing:counted.has('住建部')||other.has('其他住建部'),cardType:res.cardType,virtual:res.virtual===true};
}
module.exports={classify,inspect};
