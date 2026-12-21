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
    const listed=res.pseAids||[], errors=new Set(), extraAids=new Set(), priorities={};
    const restricted=p=>p.cat==='金融' && (p.denied || ['ERR','6982','6985','6986'].includes(String(p.sw).toUpperCase()));
    const status=aid=>{const p=probes.find(p=>p.aid===aid);return p ? restricted(p)?'受限':p.present?'9000':p.sw||'ERR' : '未探测';};
    const transit=!!res.cardNo||status(walletAid)==='9000';
    if(entry.present) {
        const direct=require('./nfc').directFields;
        const read=(hex,at)=>{
            const list=direct(hex);
            if(list.some(x=>x.tag==='ERR')) errors.add(at+' 的 TLV格式错误');
            return list.filter(x=>x.tag!=='ERR');
        };
        const one=(list,tag,at)=>{
            const hits=list.filter(x=>x.tag===tag);
            if(!hits.length) errors.add(at+' 缺少标签 '+tag);
            else if(hits.length>1) errors.add(at+' 标签 '+tag+' 重复（'+hits.length+' 次）');
            return hits.length ? hits[0].value : null;
        };
        const root=read((entry.directory||'').slice(0,-4),'PPSE 顶层');
        const extras=[...new Set(root.map(x=>x.tag).filter(t=>t!=='6F'))];
        if(extras.length) errors.add('PPSE 顶层多出标签 '+extras.join('、'));
        const fci=one(root,'6F','PPSE 顶层');
        const aids=[];
        if(fci!==null) {
            const fields=read(fci,'6F');
            const dfName=one(fields,'84','6F');
            if(dfName!==null && dfName!=='325041592E5359532E4444463031')
                errors.add('6F 内 84 目录名不符（实际 '+(dfName||'空')+'）');
            const a5=one(fields,'A5','6F');
            if(a5!==null) {
                const bf=one(read(a5,'A5'),'BF0C','A5');
                if(bf!==null) {
                    const entries=read(bf,'BF0C').filter(x=>x.tag==='61');
                    if(!entries.length) errors.add('BF0C 缺少 61 应用条目');
                    entries.forEach((row,i)=>{
                        const at='第'+(i+1)+'个 61 条目';
                        const tags=read(row.value,at), aid=one(tags,'4F',at), label=one(tags,'50',at), priority=one(tags,'87',at);
                        const repeated=[...new Set(tags.map(x=>x.tag).filter((t,k,all)=>all.indexOf(t)!==k && !['4F','50','87'].includes(t)))];
                        if(repeated.length) errors.add(at+' 标签重复：'+repeated.join('、'));
                        if(aid!==null && (aid.length<10||aid.length>32)) errors.add(at+' 的 4F 长度错误：'+aid.length/2+' 字节（应为 5–16）');
                        if(label!==null && (label.length<8||label.length>32)) errors.add(at+' 的 50 长度错误：'+label.length/2+' 字节（应为 4–16）');
                        if(priority!==null && !/^0[0-9A-F]$/.test(priority)) errors.add(at+' 的 87优先级无效（实际 '+(priority||'空')+'）');
                        const kernel=tags.find(x=>x.tag==='9F2A');
                        if(kernel) {
                            if(kernel.value.length!==16) errors.add(at+' 的 9F2A 长度错误：'+kernel.value.length/2+' 字节（当前规则要求 8）');
                            else if(!/^0[1-7]/.test(kernel.value)) errors.add(at+' 的 9F2A 内核识别号无效（实际 '+kernel.value.slice(0,2)+'）');
                        }
                        if(aid) {
                            aids.push(aid);
                            priorities[aid]=priority||'';
                        }
                    });
                }
            }
        }
        const duplicates=[...new Set((aids.length?aids:listed).filter((x,i,all)=>all.indexOf(x)!==i))];
        if(duplicates.length) errors.add('AID重复：'+duplicates.join('、'));
        if(transit && !listed.includes(walletAid)) errors.add('缺少电子钱包');
        if(transit && status(cashAid)==='9000' && !listed.includes(cashAid)) errors.add('电子现金未列出');
        for(const aid of listed) {
            const sw=status(aid), item=names[aid] ? names[aid]+'（'+aid+'）' : aid;
            if(unavailable(sw)) extraAids.add(item+' SELECT '+sw);
            else if(sw!=='9000' && sw!=='未探测') errors.add(item+' 选择失败（'+sw+'）');
        }
    } else if(transit && unavailable(entry.sw)) {
        errors.add(entry.sw==='6A82'?'6A82(PPSE未找到)':'PPSE不存在('+entry.sw+')');
    } else if(entry.sw && !unavailable(entry.sw)) {
        errors.add('选择PPSE失败（'+entry.sw+'）');
    }
    const cashStatus=status(cashAid);
    const cashResponse=probes.find(p=>p.aid===cashAid)?.cashResponse||'';
    const cashFields=cashStatus==='9000' && cashResponse.endsWith('9000') ?
        require('./nfc').directFields(cashResponse.slice(0,-4)) : [];
    const hasCashData=cashFields.some(f=>f.value) && cashFields.every(f=>f.tag!=='ERR');
    const cash=cashStatus==='9000'?(hasCashData?'有':'空'):
        listed.includes(cashAid) && (unavailable(cashStatus)||['6982','6986'].includes(cashStatus))?'假':
        unavailable(cashStatus) && (entry.present||unavailable(entry.sw))?'无':'—';
    const tone=errors.size?'error':extraAids.size?'warn':'';
    const extraText=extraAids.size?'多出假 AID：'+[...extraAids].join('、'):'';
    const text=tone==='error'?[...errors,...(extraText?[extraText]:[])].join('；')
        :tone==='warn'?extraText:entry.present?'正常':unavailable(entry.sw)?'未提供（'+entry.sw+'）':'未检测';
    const log='PPSE '+text+(listed.length?' '+listed.map(a=>a+' 优先级 '+(priorities[a]||'—')+' SELECT '+status(a)).join('，'):'');
    const segments=[...errors].map(text=>({text,tone:'error'}));
    if(extraText) segments.push({text:extraText,tone:'warn'});
    if(!segments.length) segments.push({text,tone:''});
    // This display exception follows PPSE membership, not the SELECT result for debit.
    const shanghaiDebitOnly=!!entry.present && listed.includes('A000000333010101') &&
        status(walletAid)==='6A82' && status(cashAid)==='6A82' &&
        !probes.some(p=>p.present && /^A0000006320101/.test(p.subAid||''));
    const unreadUnion=entry.present ? Object.keys(union).filter(aid=>listed.includes(aid)&&status(aid)!=='9000').map(aid=>union[aid]) : [];
    return {missingDirectory:entry.sw==='6A82',cash,text,tone,segments,log,denied:probes.some(restricted),unreadUnion,status,shanghaiDebitOnly};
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
                else if((p.subAid||p.aid||'').startsWith('A000000003869807')) other.add('其他住建部');
                break;
            case '羊城通': counted.add('岭南通'); break;
            case '数字人民币': case '苏州通': case '澳门通': case '龙城通': case '深圳通':
                counted.add(p.cat); break;
        }
    }
    if(!res.cityUnion && ['xm','cq','ru','metro'].some(k=>res.local?.[k])){
        counted.delete('住建部');other.delete('其他住建部');
    }
    for(const v of Object.values(res.local||{})) if(v.page?.nfcCardName) counted.add(v.page.nfcCardName);
    if(res.octopus) counted.add('八达通');
    const listed=new Set((res.pseAids||[]).map(x=>String(x).toUpperCase()));
    const labels=[];
    for(const aid of Object.keys(union)) if(listed.has(aid) && unavailable(ppse.status(aid)) && !selected.has(union[aid])) labels.push('假'+union[aid]);
    const selectedLabels=[...selected].map(n=>labelsByApp.get(n));
    labels.push(...selectedLabels);
    if(counted.has('住建部')) other.delete('其他住建部');
    const unidentifiedUnion=Object.entries(union).filter(([aid,name])=>{
        const selectedRead=(res.probes||[]).find(p=>p.aid===aid);
        return (ppse.unreadUnion.includes(name) && ppse.status(aid)!=='未探测') ||
            (selectedRead?.present && !selectedRead.pan);
    }).map(([,name])=>name);
    const unreadUnion=ppse.unreadUnion.filter(name=>!selected.has(name));
    const apps=[...other,...counted,...unreadUnion.map(name=>'未识别'+name),
        ...[...selected].map(name=>unidentifiedUnion.includes(name)?'未识别'+name:labelsByApp.get(name))];
    const count=counted.size+(selected.size?1:0);
    const marks=[count===0?'单标':count===1?'双标':'三标',...counted,...labels,
        res.algorithm==='01'?'国密':res.algorithm==='02'?'双算法':'国际',cash?'双应用':'电子钱包'];
    if(selected.has('银联借记')) marks.push('金融借记');
    if(counted.has('数字人民币')) marks.push('数币');
    if(counted.has('住建部')) marks.push('住建');
    const human=!!(res.ssse && res.ssse.present);
    return {ppse,issuer:res.issuer || '',human,bank,marks,apps,unidentifiedUnion,
        standards:[...counted,...(selected.size?['银联']:[])],transit1001:transitFids.has('1001'),transit1002:transitFids.has('1002'),issueAreaCode:human?(res.ssse.issueAreaCode||res.ssse.initAreaCode||''):'',issueAreaName:human?areaName(res.ssse.issueAreaCode||res.ssse.initAreaCode||''):'',
        housing:counted.has('住建部')||other.has('其他住建部'),cardType:res.cardType,virtual:res.virtual===true};
}
module.exports={classify,inspect};
