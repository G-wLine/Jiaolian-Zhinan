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
    const hits=[];
    for(let i=0;i+4<=hex.length;i+=2) {
        const code=hex.slice(i,i+4);
        if(/^(00|FF|86)/.test(code) && Object.prototype.hasOwnProperty.call(names,code))
            hits.push({i,code});
    }
    const format=h=>h.code+' '+names[h.code];
    if(hits.length===1) {
        const h=hits[0];
        result[h.code.startsWith('86')?'card':'chip']=format(h);
    } else if(hits.length>1) {
        const first=hits[0],last=hits[hits.length-1];
        // An overlapping pair could be an accidental hit across fields.
        if(last.i>=first.i+4) {
            result.chip=format(first);
            result.card=format(last);
        }
    }
    return result;
}
module.exports={resolve,activationInfo,atsHistorical,resetHex};
