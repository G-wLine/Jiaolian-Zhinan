// 仅使用本次实际选中的应用。PPSE 中列出但选不到的银联应用单独标记。
const bins = require('../data/bank-bins');
const union = {
    A000000333010101:'银联借记', A000000333010102:'银联贷记', A000000333010103:'银联准贷记'
};
function classify(res,areaName) {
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
    for(const aid of Object.keys(union)) if(listed.has(aid) && !selected.has(union[aid])) labels.push('假'+union[aid]);
    selected.forEach(n=>labels.push(labelsByApp.get(n)));
    const apps=[...other,...counted,...labels];
    const count=counted.size+(selected.size?1:0);
    const marks=[count===0?'单标':count===1?'双标':'三标',...counted,...labels,
        res.algorithm==='01'?'国密':res.algorithm==='02'?'双算法':'国际',cash?'双应用':'电子钱包'];
    if(selected.has('银联借记')) marks.push('金融借记');
    if(counted.has('数字人民币')) marks.push('数币');
    if(counted.has('住建部')) marks.push('住建');
    const human=!!(res.ssse && res.ssse.present);
    return {human,bank,marks,apps,transit1001:transitFids.has('1001'),transit1002:transitFids.has('1002'),issueAreaCode:human?(res.ssse.issueAreaCode||res.ssse.initAreaCode||''):'',issueAreaName:human?areaName(res.ssse.issueAreaCode||res.ssse.initAreaCode||''):'',
        housing:counted.has('住建部')||other.has('其他住建部'),cardType:res.cardType,virtual:res.virtual===true};
}
module.exports={classify};
