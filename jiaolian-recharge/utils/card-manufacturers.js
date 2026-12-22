const names = require('../data/card-manufacturers');
const unknown = () => ({card:'未知', chip:'未知'});

function resetHex(value) {
    if (typeof value === 'string') {
        const hex=value.trim().replace(/[\s:-]/g,'').toUpperCase();
        return /^(?:[0-9A-F]{2}){1,64}$/.test(hex) ? hex : '';
    }
    let bytes;
    if (value instanceof ArrayBuffer) bytes=new Uint8Array(value);
    else if (ArrayBuffer.isView(value)) bytes=new Uint8Array(value.buffer,value.byteOffset,value.byteLength);
    else if (Array.isArray(value) && value.every(b=>Number.isInteger(b)&&b>=0&&b<=255)) bytes=value;
    if(!bytes || !bytes.length || bytes.length>64) return '';
    return Array.from(bytes,b=>('0'+b.toString(16)).slice(-2)).join('').toUpperCase();
}

// If a runtime supplies a full ATS, only inspect its historical bytes, not TL/T0/TA/TB/TC.
function atsHistorical(value) {
    const hex=resetHex(value);
    if(hex.length<4 || parseInt(hex.slice(0,2),16)*2!==hex.length) return '';
    const t0=parseInt(hex.slice(2,4),16);
    if((t0&0x80) || (t0&0x0F)>8) return '';
    const start=4 + 2*[0x10,0x20,0x40].filter(b=>t0&b).length;
    return hex.slice(start);
}
function activationInfo(event) {
    for(const item of [event, event && event.tag]) {
        if(!item) continue;
        const reset=resetHex(item.historicalBytes)||resetHex(item.hiLayerResponse)||atsHistorical(item.ats);
        if(reset) return reset;
    }
    return '';
}
function resolve(value) {
    const hex=resetHex(value);
    const result=unknown();
    const size=hex.length/2, layout={8:[0,2],12:[2,4],13:[0,5],14:[2,6]}[size];
    if(!layout)return result;
    const used=[];
    function pick(role,pos){
        if(used.some(i=>Math.abs(i-pos)<2))return;
        const code=hex.slice(pos*2,pos*2+4);
        if(names[code] && /^(00|FF|86)/.test(code)){result[role]=code+' '+names[code];used.push(pos);}
    }
    pick('chip',layout[0]);pick('card',layout[1]);
    if(size===14){
        for(const pos of [5,4,2]) if(result.card==='未知')pick('card',pos);
        if(result.chip==='未知')pick('chip',0);
    }
    return result;
}
module.exports={resolve,activationInfo,atsHistorical,resetHex};
