// Display only. No card identity, BIN result or recharge channel is changed.
const keys={'00':'国际','01':'国密','02':'双算法'};
const byte=v=>typeof v==='string' && /^[0-9A-F]{2}$/.test(v);
function keyVersion(raw) {
    if(!raw?.trim() || raw==='未读到' || raw==='—') return '未读到(国际)';
    return byte(raw)?raw+'('+(keys[raw]||'未知')+')':raw;
}
function algorithmMark(raw) {
    return byte(raw)?raw+(raw==='00'?'(正常)':'(异常)'):'';
}
function displayName(name,table,probe,res) {
    let base=(name||'未知').trim().replace(/（/g,'(').replace(/）/g,')');
    const suffix=[];
    const tagged=tag=>(table?.tags||[]).includes(tag) || (!table?.isFallback && base.includes('('+tag+')'));
    const addTag=(tag,text)=>{
        if(!tag || tagged(tag))return;
        if(table?.isFallback)base=base.replace('('+tag+')','');
        suffix.push(text);
    };
    const mark=(probe.marks||[]).find(x=>['单标','双标','三标'].includes(x));
    const standards=probe.standards||[];
    if(mark && mark!=='单标' && standards.length) addTag(mark,mark+standards.join('+'));
    if(probe.ppse.tone) suffix.push(probe.ppse.missingDirectory?'PPSE未找到':'PPSE异常');
    if(byte(res.algorithm) && res.algorithm!=='00') {
        const label=keys[res.algorithm];
        if(label) addTag(label,label);
        else suffix.push('密钥版本'+res.algorithm);
    }
    if(byte(res.df69) && res.df69!=='00') suffix.push('算法标识'+res.df69);
    if(byte(res.cardStatus) && res.cardStatus!=='01') suffix.push(res.cardStatus==='00'?'启用00':'启用其他');
    if(res.issueDateConflict || res.expiryDateConflict) suffix.push('有效期不一致');
    if(res.regionMismatch) suffix.push('省市代码错误');
    if(!res.managementError) {
        if(/^[0-9A-F]{4}$/.test(res.interchangeType||'') && res.interchangeType!=='0001')
            suffix.push(res.interchangeType==='0000'?'非互通':'互通异常');
        if(byte(res.cardType) && res.cardType!=='01') suffix.push('卡类'+res.cardType);
    }
    return [base,...new Set(suffix)].join('-');
}
module.exports={displayName,keyVersion,algorithmMark};
