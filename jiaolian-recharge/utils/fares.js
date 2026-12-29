const rules=require('../data/trip-monthly');
const regions=require('../data/transit-regions');
function currentDay(d=new Date()){
    return [d.getFullYear(),String(d.getMonth()+1).padStart(2,'0'),String(d.getDate()).padStart(2,'0')].join('');
}
function valid(s){
    return /^(19|20|21)\d{6}$/.test(s) && currentDay(new Date(+s.slice(0,4),+s.slice(4,6)-1,+s.slice(6)))===s;
}
function pass(file,serial,amount,today=currentDay()){
    if(!/^\d{16}$/.test(serial)||/^0+$/.test(serial)||file.slice(24,40)!==serial)return null;
    const a=file.slice(40,48),b=file.slice(48,56);
    const ok=valid(a)&&valid(b)&&a<=b;
    const count=/^[0-9a-f]{8}$/i.test(amount)?parseInt(amount,16):NaN;
    const state=!ok?'':today<a?'未生效':today>b?'已过期':'有效';
    return {title:'天府通次卡',expired:state==='已过期',
        body:'剩余次数  '+(count<65535?count+' 次':'未读到')+'\n有效期  '+(ok?a+'-'+b+'\n状态  '+state:'未读到'),
        raw:'1002 · SFI 0x15  '+file+'\n1002 · 805C  '+(amount||'未读到')};
}
function applicable(app,page,date=currentDay()){
    const local=(regions.local||{})[app];
    const city=String(page.nfcCityTitle||'').replace(/^\(\d{4}\)/,'').replace(/市$/,'') || (local&&local[1])||'';
    const kind=String(page.nfcCardType||'').split(/[（(]/)[0].replace(/^(未读到|—)$/,'');
    const org=(String(page.nfcIssuerCode||'').match(/^\d{8}/)||[])[0];
    const code=(String(page.nfcCityCode||'').match(/^\d{4}/)||[])[0];
    const number=String(page.nfcCardNo||'').replace(/\D/g,'');
    return rules.filter(r=>{
        const types=r.apps[app];
        if (!types || (!types.includes(kind)&&!types.includes('*')) || date<r.start || (r.end&&date>r.end))return false;
        if (app!=='transit')return app==='octopus'||city===r.name;
        return r.brands.some(b=>(number.startsWith(b.iin)||(number.length<8&&org===b.issuer)) &&
            (!org||org===b.issuer) && (!code||code==='0000'||code===r.city||code===b.issuer.slice(-4)));
    }).map(r=>({title:r.name+' · '+r.scope+(r.kind==='补贴'?'':' · '+r.kind),body:r.text,subsidy:r.kind==='补贴'}));
}
function walletLocal(app,page){
    const local=regions.local[app];
    const city=app==='octopus'?'香港':String(page.nfcCityTitle||'').replace(/^\(\d{4}\)/,'').replace(/市$/,'') || (local&&local[1])||'';
    const kind=String(page.nfcCardType||'').split(/[（(]/)[0].replace(/^(未读到|—)$/,'');
    return require('../data/trip-wallet-local').filter(r=>r.app===app && r.city===city &&
        (r.kind===null||r.kind===kind)).map(r=>({title:city+' · '+r.title,body:r.body}));
}
module.exports={pass,applicable,walletLocal};
