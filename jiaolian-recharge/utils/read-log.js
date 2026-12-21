// Shared display/clipboard rules; mirrored in Android ReadLog.kt.
const COLORS={success:'#34A853', neutral:'#9AA0A6', restricted:'#F9AB00', failure:'#FF7043'};
const MISSING=new Set(['6A82','6A83','6A88']);
const RESTRICTED=new Set(['6982','6985','受限']);
function statusStyle(status) {
    status=String(status||'ERR').trim().toUpperCase();
    const direction=status==='→'||status==='←';
    const tone=status==='9000'?'success':direction||MISSING.has(status)?'neutral':
        RESTRICTED.has(status)||status.startsWith('受限 ')?'restricted':'failure';
    const flag=direction?'':{success:'✓', neutral:'–', restricted:'!', failure:'✗'}[tone];
    return {status:flag+status, statusColor:COLORS[tone], ok:tone==='success', statusCode:status};
}
function selectedAid(row) {
    if(row.isInfo || row.statusCode!=='9000' || row.cat==='PSE' || row.cat==='PPSE' || /SSSE/i.test(row.name||'')) return '';
    const cmd=String(row.command||'').toUpperCase();
    const m=/^00A40400([0-9A-F]{2})([0-9A-F]+)$/.exec(cmd);
    if(!m) return '';
    const length=parseInt(m[1],16)*2;
    return length>=10 && length<=32 && (m[2].length===length || m[2].length===length+2) ? m[2].slice(0,length) : '';
}
function summary(rows,ppse='') {
    const hits=new Map();
    for(const row of rows){
        const key=selectedAid(row);
        if(key && !hits.has(key)) hits.set(key,row);
    }
    const items=[...hits.values()],cats=[...new Set(items.map(r=>r.cat).filter(Boolean))];
    return [ppse,'命中项('+items.length+'): '+items.map(r=>r.name).join(', ')+' || 归类: '+cats.join(', ')].filter(Boolean).join('\n');
}
function clipboard(rows,header) {
    const text=rows.map(redact).map(r=>[[r.cat,r.name].filter(Boolean).join('  '),...(r.isInfo?[]:[r.status,r.send,r.recv])].filter(Boolean).join('\n'));
    return [header,...text].filter(Boolean).join('\n\n');
}
function redact(r){
    const safe={...r};
    if(r.isInfo && !/复位|historicalBytes/.test(r.name||'')) safe.name=(r.name||'').replace(/[0-9a-f]{10,}/gi,'[已隐藏]');
    if(r.recv && !r.recv.includes('[已隐藏]') && /[0-9a-f]{6,}/i.test(r.recv)) safe.recv='返回: [已隐藏]'+(r.recv.match(/[0-9a-f]{4}$/i)||[''])[0];
    if(r.cat==='FeliCa' && r.send) safe.send='发送: [已隐藏]';
    return safe;
}
module.exports={redact,statusStyle,selectedAid,summary,clipboard};
