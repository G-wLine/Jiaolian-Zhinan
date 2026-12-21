const SELECT_PSE='00A404000E315041592E5359532E444446303100';
const name='315041592E5359532E4444463031';
const body=hex=>typeof hex==='string'&&hex.endsWith('9000')?hex.slice(0,-4):'';
function sfi(response,fields) {
    const fci=fields(body(response)).find(x=>x.tag==='6F');
    const tags=fci?fields(fci.value):[];
    if(!tags.some(x=>x.tag==='84'&&x.value===name)) return 0;
    const a5=tags.find(x=>x.tag==='A5');
    const v=a5&&fields(a5.value).find(x=>x.tag==='88');
    const n=v&&/^[0-9A-F]{2}$/.test(v.value)?parseInt(v.value,16):0;
    return n>=1&&n<=30?n:0;
}
function recordAids(response,fields) {
    const container=fields(body(response)).find(x=>x.tag==='70');
    if(!container) return [];
    return fields(container.value).filter(x=>x.tag==='61')
        .flatMap(x=>fields(x.value).filter(y=>y.tag==='4F'&&/^(?:[0-9A-F]{2}){5,16}$/.test(y.value)).map(y=>y.value));
}
function recordCommand(n,f) {
    const h=v=>v.toString(16).toUpperCase().padStart(2,'0');
    return '00B2'+h(n)+h((f<<3)|4)+'00';
}
module.exports={SELECT_PSE,sfi,recordAids,recordCommand};
