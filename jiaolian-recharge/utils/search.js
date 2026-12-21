// 以 AOSP 入口为数据源，使用 IIN 表按卡种、号段和备注预先建立的关联。
const dataset = require('../data/channels.js');
const areaData = require('../data/areas.js');
// 开发者会话仅留在进程内。搜索关键词不会改变会话。
let developerSession=false;
function beginReader(keyword) {
    if(keyword==='114514') developerSession=true;
    return developerSession || keyword==='978' || keyword==='438';
}
const allCards = require('../data/iin-table.js').map((r,index)=>Object.assign({},r,{
    index, status:r.issuer==='114514'?'未入网':r.seg==='114514'?'未发卡':'',
    seg:r.seg==='114514'?'':r.seg
}));
const cards = allCards.filter(r=>!r.status);
const readable = allCards.filter(r=>r.status!=='未入网');
const issuers = new Map(readable.filter(r=>/^\d{8}$/.test(r.issuer)).map(r=>[r.issuer,r]));
function knownIssuer(code) { return issuers.has(code); }
function issuerName(code) {return issuers.get(code)?.name||'';}
function transitAreas(no) {
    const d=digits(no);
    const rows=(byIin[d.slice(0,8)]||[]).filter(r=>!r.catalogOnly && !r.status);
    const matching=longestPrefix(rows,d.slice(8)).hits;
    return (matching.length?matching:rows).filter(r=>r.province&&r.area).map(r=>{
        const tail=r.area.startsWith(r.province)?r.area.slice(r.province.length).replace(/^(省|市|(?:壮族|回族|维吾尔)?自治区)/,''):'';
        return {province:r.province,area:r.area,city:tail.match(/^.+?(?:市|自治州|地区|盟)/)?.[0]||''};
    });
}
const meta = require('../data/rules.js').meta;
const PAY_METHODS = [
    { key: 'digital', label: '数', name: '数字人民币', cls: 'tag-digital', logo: '/images/pay/pay-digital.png' },
    { key: 'union', label: '银', name: '银联/云闪付', cls: 'tag-union', logo: '/images/pay/pay-union.png' },
    { key: 'alipay', label: '支', name: '支付宝', cls: 'tag-alipay', logo: '/images/pay/pay-alipay.png' },
    { key: 'wechat', label: '微', name: '微信', cls: 'tag-wechat', logo: '/images/pay/pay-wechat.png' },
];

function areaDisplayByCode(code) {
    if (!code || !/^\d{6}$/.test(code)) return '';
    const provinces = areaData.provinces || [];
    for (let i = 0; i < provinces.length; i++) {
        const pv = provinces[i];
        // 直辖市本级 code（如 310000=上海市）
        if (pv.code === code) return pv.short || pv.name;
        const cities = pv.cities || [];
        for (let j = 0; j < cities.length; j++) {
            const cs = cities[j];
            if (cs.code === code) return cs.short || cs.name;
            const counties = cs.counties || [];
            for (let k = 0; k < counties.length; k++) {
                if (counties[k].code === code) {
                    return (cs.short || cs.name) + (counties[k].short || counties[k].name);
                }
            }
        }
    }
    return '';
}

const CATEGORIES = ['官方APP','其他APP','云闪付','云闪付小程序','支付宝','支付宝小程序','微信','微信小程序'];
const normalize = s => String(s || '').replace(/澳門/g,'澳门').replace(/\s+/g,'').toLowerCase();
const base = n => n.split(/[（(]/)[0];
const digits = s => String(s || '').replace(/\D/g,'');
const tidy = s => s.replace(/[\r\n]+/g, ' ').trim();
const active = dataset.channels.filter(c => meta[c.id]);
const sources = {};
active.forEach(c => { sources[c.id] = Object.assign({}, c, meta[c.id]); });
const byIin = {}, areas = new Set();
readable.forEach(r=>{
    (byIin[r.iin] || (byIin[r.iin] = [])).push(r);
    if(!r.status) r.aliases.forEach(a => areas.add(normalize(a)));
});
const amounts = Array.from(new Set(active.map(c => tidy(c.min)).filter(Boolean)));
const number = s => parseFloat(s.replace(/[^0-9.]/g,''));
amounts.sort((a,b) => number(a)-number(b) || (a<b?-1:1));
const MIN_TIERS = ['无'].concat(amounts).map((label,i) => ({key:String(i),label,value:label}));
function sortMinTiers(ts) {
    return ts.filter(t => !/[a-z]/i.test(t.label)).concat(ts.filter(t => /[a-z]/i.test(t.label)));
}
function payTagsOf(c) {
    const tags = PAY_METHODS.filter(p=>c[p.key]).map(p=>Object.assign({},p));
    if(c.other) tags.push({key:'other',name:c.other,logo:'/images/pay/pay-other.png'});
    return tags;
}
const paymentNames = new Set(PAY_METHODS.map(p=>p.name));
active.forEach(c=>c.other.split(/[\s、，,/|]+/).filter(Boolean).forEach(n=>paymentNames.add(n)));
function getStats() {
    return {channels:new Set(active.map(c=>meta[c.id].app)).size, provinces:new Set(active.map(c=>c.province)).size,
        payMethods:paymentNames.size,version:dataset.version,appVersion:'1.0.38'};
}
// 特征按表头排序；号段有证据时用于消歧，证据不足不强行定名。
const levels = [
    ['单标','双标','三标','数币','岭南通','八达通','澳门通','深圳通','住建','金融借记'],
    ['国际','国密','双算法'], ['双应用','电子钱包']
];
const primary = rows => rows.find(r=>r.yellow && !r.seg) || rows.find(r=>!r.seg) || rows[0];
const same = (rows,key) => rows.length && rows.every(r=>key(r)===key(rows[0]));
function identity(rows,probe,tail) {
    const main=primary(rows), root=base(main.name);
    if (probe.human || probe.bank) {
        const label=probe.human?'人社':(probe.bank==='仪征农商'?'仪征农商行':probe.bank);
        const place=probe.human && probe.issueAreaName || '';
        const simple=root+'('+label+')';
        const remote=place && !place.startsWith(root) && !root.startsWith(place);
        const name=remote?simple+'('+place+')':simple;
        const declared=rows.filter(r=>r.tags.includes(label));
        const local=place && declared.find(r=>r.tags.slice(1).some(x=>place.includes(x)) ||
            (base(r.name).startsWith(root) && base(r.name)!==root && place.includes(base(r.name).slice(root.length))));
        const exact=local || declared.find(r=>r.name===name) || declared.find(r=>r.name===simple) ||
            (!probe.human && declared[0]);
        // 表头 1.4。仅检索行不参与自动命名，保留银行限定渠道。
        if(!probe.human && exact && exact.catalogOnly)
            return {row:Object.assign({},main,{ids:exact.ids,extra:exact.extra}),name:simple};
        return {row:exact||main,name:local?local.name:probe.human?name:exact?exact.name:name,
            genericHuman:!!probe.human && !exact};
    }
    const marks=probe.marks||[];
    // 表头 2.4、2.5。两个不同的交通部 FID 必须同时命中。
    if(main.iin==='31047700' && marks.includes('单标')) {
        const suffix=probe.transit1001===true && probe.transit1002===true?'70':
            marks.includes('双应用')?'申城通':'疑似苹果';
        const name='上海(单标)-'+suffix;
        return {row:rows.find(r=>r.name===name),name};
    }
    const allowed=rows.filter(r=>!r.catalogOnly && !r.tags.includes('人社'));
    if(main.iin==='31048312' && tail.startsWith('9000')){
        const row=allowed.find(r=>r.seg==='9000');
        if(row) return {row,name:row.name,segment:'9000'};
    }
    const supported=allowed.filter(r=>!r.seg || r.seg.split(/[/／]/).some(k=>k && tail.startsWith(k)));
    for(const group of levels) {
        const hit=supported.filter(r=>r.tags.some(x=>group.includes(x)) && r.tags.every(x=>marks.includes(x)));
        if(!hit.length) continue;
        const count=Math.max(...hit.map(r=>r.tags.length));
        const best=hit.filter(r=>r.tags.length===count);
        if(same(best,r=>r.name)) return {row:best[0],name:best[0].name};
        return {pool:best,features:best[0].tags.filter(x=>best.every(r=>r.tags.includes(x)))};
    }
    const pool=supported.filter(r=>!r.tags.some(t=>levels.some(g=>g.includes(t) && g.some(x=>marks.includes(x)) && !marks.includes(t))));
    if(same(allowed,r=>r.name) && pool.length) return {row:pool[0],name:pool[0].name};
    const features=marks.filter(t=>['单标','双标','三标'].includes(t));
    if (!pool.some(r=>r.seg)) {
        // 没有明确号段时保留实读特征用于“未定”描述，不借用其他号段的名称或渠道。
        const observed=levels.find(group=>allowed.some(r=>r.tags.some(x=>group.includes(x)) && r.tags.every(x=>marks.includes(x))));
        if(observed) return {pool,features:observed.filter(x=>marks.includes(x) && allowed.some(r=>r.tags.includes(x) && r.tags.every(t=>marks.includes(t))))};
    }
    return {pool,features};
}
function longestPrefix(pool,tail) {
    let length=0, hits=[];
    for (const r of pool) for (const k of r.seg.split(/[/／]/)) {
        if(!k || k.length<length || !tail.startsWith(k)) continue;
        if(k.length>length){length=k.length;hits=[];}
        hits.push(r);
    }
    return {hits,segment:tail.slice(0,length)};
}
function matchIinTable(no,probe) {
    const d=digits(no), group=byIin[d.slice(0,8)]||[];
    const issuer=probe && issuers.get(probe.issuer);
    const rows=probe ? group : group.filter(r=>!r.status);
    // 机构代码只用于实读兜底，不能用未知卡号的尾部筛选另一家机构。
    function fromIssuer() {
        if(!issuer) return null;
        const row=issuer.tags.includes('人社') && !probe.human ? primary(byIin[issuer.iin]) : issuer;
        return Object.assign({},row,{matchedArea:row.area,matchedSeg:'',isFallback:false});
    }
    if(!rows.length) return fromIssuer();
    if(!rows.some(r=>!r.seg) && allCards.some(r=>r.iin===rows[0].iin && !rows.includes(r) && !r.seg)
        && !longestPrefix(rows,d.slice(8)).hits.length) return fromIssuer();
    const main=primary(rows), decision=probe?identity(rows,probe,d.slice(8)):{pool:rows.filter(r=>!r.catalogOnly),features:[]};
    function result(r,name,seg,unknown) {
        return Object.assign({},r,{name,matchedArea:r.area,matchedSeg:seg,isFallback:unknown,
            ids:decision.genericHuman?r.human:r.ids,extra:decision.genericHuman?r.humanExtra:r.extra});
    }
    if(decision.row) {
        const t=result(decision.row,decision.name,decision.segment||'',false);
        // 河北省内其他城市也适用原表的省级人社入口，不套用保定专属入口。
        if(decision.genericHuman && String(probe.issueAreaCode||'').startsWith('13')) {
            const regional=rows.filter(x=>x.tags.includes('人社') && x.area.startsWith('河北省'));
            for(const x of regional) t.ids=t.ids.concat(x.ids.filter(id=>sources[id].note.includes('仅限河北社保卡')&&!t.ids.includes(id)));
        }
        return t;
    }
    // 只有手输或特征无法唯一确定时，才进入细分号段匹配。
    const {hits,segment}=longestPrefix(decision.pool,d.slice(8));
    if(same(hits,r=>r.name)) return result(hits[0],hits[0].name,segment,false);
    if(issuer && !hits.length) return fromIssuer();
    const root=same(hits,r=>base(r.name))?base(hits[0].name):base(main.name);
    const fallback=rows.find(r=>r.name===root)||main;
    if(!probe) return result(fallback,root,segment,false);
    const pending=decision.features.reduce((s,t)=>s+'('+t+')',root);
    const r=rows.find(x=>x.name===pending && (!x.seg || x.seg.split(/[/／]/).some(k=>k && d.slice(8).startsWith(k))))||fallback;
    const match=result(r,pending+'-未定',segment,true);
    // 多个地区或卡种未消歧时，只提供所有候选共有的渠道。
    const possible=hits.length?hits:decision.pool;
    const common=possible.length?possible[0].ids.concat(possible[0].extra).filter(id=>
        possible.every(x=>x.ids.includes(id)||x.extra.includes(id))):[];
    match.ids=common;
    match.extra=[];
    return match;
}
function rowOf(r,id,seg) {
    const c=sources[id], ph=!c;
    const scope=seg || (r.isFallback?"":r.seg);
    const raw=scope?r.iin+'\n('+scope+')':(c&&c.iin.length===1?c.iinRaw:r.iin);
    const noteHead=(seg || r.matchedSeg!==undefined) && !r.isFallback && r.append?r.iin+seg+' 对应':'';
    const note=[c&&c.hint, c&&c.note,noteHead && noteHead+' '+r.area].filter(Boolean).join('；');
    return Object.assign({},c||{app:'无',min:'无',category:'无',renew:''},{
        id:r.index+'-'+id,sourceId:id,province:r.province,city:r.name,iin:[r.iin],iinRaw:raw,
        placeholder:ph,payTags:c?payTagsOf(c):[],isFallback:!!r.isFallback,segNoteHead:noteHead,
        segNoteArea:noteHead?r.area:'',note
    });
}
// 入口的限定号段只筛渠道，不得回写卡名。
function permits(id,t,d,probe) {
    const c=sources[id], tail=d.slice(8), n=c.note;
    if(tail && c.prefix.length && !c.prefix.some(x=>tail.startsWith(x)||x.startsWith(tail))) return false;
    if(c.deny.some(x=>tail.startsWith(x)) || c.blocked.some(x=>d.startsWith(x))) return false;
    if(!probe) return true;
    const marks=probe.marks||[];
    if(n.includes('仅限含岭南通应用') && !(n.includes('除广州外')&&t.iin==='31048703') && !marks.includes('岭南通')) return false;
    if(n.includes('仅限含深圳通应用') && !marks.includes('深圳通')) return false;
    if(n.includes('仅广州支持单标') && t.iin!=='31048703' && marks.includes('单标')) return false;
    if(!probe.housing && n.includes('仅限含住建部应用')) return false;
    if(probe.cardType==='13' && n.includes('卡类13除外')) return false;
    if(probe.virtual && /虚拟卡除外|虚拟卡暂时无法/.test(n)) return false;
    if(!probe.human && !probe.bank && marks.some(m=>['单标','双标'].includes(m)&&n.includes(m+'除外'))) return false;
    return true;
}
function faceName(no,probe) {
    const hit=matchIinTable(no,probe);
    if(!hit) return '';
    const row=byIin[hit.iin].find(r=>r.index===hit.index)||hit;
    const tail=digits(no).startsWith(hit.iin)?digits(no).slice(8):'';
    let face=row.face, length=0;
    for(const r of byIin[hit.iin]) if(r.name===row.name && (!r.status || probe)) {
        for(const key of r.seg.split(/[/／]/)) if(key.length>length && tail.startsWith(key)) {
            face=r.face; length=key.length;
        }
    }
    if(face && (!probe.human || row.tags.includes('人社'))) return face;
    const place=probe.human && probe.issueAreaName || base(row.name);
    return place+(probe.human?'居民服务一卡通':'交通一卡通');
}
function matchCardNo(no,probe) {
    const d=digits(no), t=matchIinTable(d,probe);
    if(!t) return [];
    const available=probe?[...new Set(t.ids.concat(t.extra))].sort((a,b)=>a-b):t.ids;
    const ids=available.filter(id=>permits(id,t,d.startsWith(t.iin)?d:t.iin,probe));
    return (ids.length?ids:[0]).map(id=>rowOf(t,id,t.matchedSeg));
}
function filterRows(list,o) {
    const pays=o.pays||[], cats=o.cats||[], mins=(o.mins||[]).map(k=>(MIN_TIERS[k]||{}).label || k);
    return list.filter(c=>(!pays.length||pays.some(k=>!!c[k])) &&
        (!cats.length||cats.includes(c.category)) && (!mins.length||mins.includes(tidy(c.min))));
}
function areaHit(r,key) { return r.aliases.some(a=>normalize(a)===key); }
function hasArea(province,area) {
    return cards.some(r=>(!province||normalize(r.province)===normalize(province))&&areaHit(r,normalize(area)));
}
// 反查得到的是 IIN 表行，不把原始渠道直接当作卡名结果。
const reverse=new Map();
cards.forEach(r=>r.ids.forEach(id=>{
    if(!reverse.has(id)) reverse.set(id,new Set());
    reverse.get(id).add(r.index);
}));
function resolveKeyword(pool,term,channelHits,directHits) {
    if(!term) return pool;
    const exact=pool.filter(r=>normalize(r.name)===term);
    if(exact.length) return exact;
    const numeric=/^\d+$/.test(term), amount=amounts.some(x=>normalize(x)===term);
    const direct=amount?[]:pool.filter(r=>normalize(r.name).includes(term)||areaHit(r,term)||
        (numeric && !r.catalogOnly && term.length>=4 && (r.iin+r.seg).includes(term)));
    direct.forEach(r=>directHits.add(r.index));
    const pay=PAY_METHODS.find(p=>[normalize(p.name),normalize(p.name.split('/')[0]),p.key==='union'?'云闪付':''].includes(term));
    const indices=new Set();
    for(const c of Object.values(sources)) {
        const hit=amount?normalize(c.min)===term:(pay && c[pay.key])||normalize(c.app+' '+c.other+' '+c.category).includes(term);
        if(hit && reverse.has(c.id)) {
            channelHits.add(c.id);
            reverse.get(c.id).forEach(index=>indices.add(index));
        }
    }
    return pool.filter(r=>directHits.has(r.index)||indices.has(r.index));
}
function searchChannels(opts) {
    const o=opts||{}, kw=normalize(o.keyword), p=normalize(o.province);
    if(kw==='114514') {
        if(!developerSession) return [];
        return filterRows(allCards.filter(r=>r.status).map(r=>Object.assign(rowOf(r,0,''),{
            city:r.name+'('+r.status+')',note:r.status, iinRaw:r.iin
        })),o);
    }
    const number=kw.replace(/-/g,'');
    if(o.cardno || /^\d{8,}$/.test(number)) return filterRows(matchCardNo(o.cardno||number,o.probe),o);
    let a=normalize(o.area),term=kw;
    if(kw && !a && !p && areas.has(kw)) {a=kw;term='';}
    let pool=cards.filter(r=>!p||normalize(r.province)===p);
    const district=o.district||'',county=o.countyName||'';
    // 表头第 8 条对文字输入和区县选择使用同一范围。
    const local=!(kw && pool.some(r=>normalize(r.name)===kw)) && (!p||p==='浙江') && /^(?:浙江省?)?(?:金华市?)?(婺城区?|金东区?|武义县?|浦江县?|磐安县?|兰溪市?|义乌市?|东阳市?|永康市?)$/.exec(kw||a);
    if(local) term='';
    const jin=local || p==='浙江' && county && (a==='金华市'||a==='金华'||o.parentCity==='金华市');
    if(jin) {
        const sub=/^(婺城|金东)区?$/.test(local?local[1]:county);
        pool=pool.filter(r=>r.iin==='31048805' && (['金华(人社)','金华(金华银行)'].includes(r.name) || (sub && ['金华(单标)','金华(双标)'].includes(r.name))));
    } else if(p==='重庆' && district) {
        const hits=pool.filter(r=>r.iin==='31049201' && r.seg && areaHit(r,normalize(district)));
        pool=hits.length?hits:pool.filter(r=>r.name==='重庆通卡');
    } else if(a) pool=pool.filter(r=>areaHit(r,a));
    const includeEmpty=(o.mins||[]).some(k=>k==='0'||k==='无');
    const result=[], seen=new Set(), channelHits=new Set(), directHits=new Set();
    for(const r of resolveKeyword(pool,term,channelHits,directHits)) {
        if(!r.ids.length && !includeEmpty && !kw && !a && !district && !jin) continue;
        for(const id of (r.ids.length?r.ids:[0])) {
            if(!directHits.has(r.index) && channelHits.size && !channelHits.has(id)) continue;
            const key=[r.iin,r.name,id].join('|');
            if(seen.has(key)) continue;
            seen.add(key);
            result.push(rowOf(r,id,''));
        }
    }
    return filterRows(result,o);
}
function getChannelById(id) {
    const parts=String(id).split('-');
    if(parts.length===2){const r=allCards[parts[0]];return r && !r.status ? rowOf(r,Number(parts[1]),'') : null;}
    const r=cards.find(c=>c.ids.includes(Number(id)));
    return r?rowOf(r,Number(id),''):null;
}
module.exports={PAY_METHODS,CATEGORIES,MIN_TIERS,sortMinTiers,getMinTiers:()=>MIN_TIERS,areaDisplayByCode,
    beginReader,knownIssuer,issuerName,transitAreas,getStats,hasArea,filterRows,faceName,matchIinTable,matchCardNo,matchByCardNo:matchCardNo,searchChannels,getChannelById,
    payTagsOf,categoryOf:c=>c.placeholder?'无':(meta[c.sourceId||c.id]||c).category};
