const regions=require('../data/transit-code-regions');
const normal=s=>String(s||'').replace(/[市省]$/,'').replace(/(?:壮族|回族|维吾尔)?自治区$/,'');
const shortPlace=s=>String(s||'').replace(/(?:特别行政区|(?:壮族|回族|维吾尔)?自治区|地区|盟|省|市|县)$/,'');
const pretty=(code,label)=>code?code+'('+(label||'未核实')+')':'未读到';
const provincesByPrefix=new Map();
for(const [code,values] of Object.entries(regions)) {
    const prefix=code.slice(0,2);
    if(!provincesByPrefix.has(prefix))provincesByPrefix.set(prefix,new Set());
    provincesByPrefix.get(prefix).add(values[0]);
}
function decode(res,issuerName,areas=[]) {
    const p=String(res.provinceCode||''),c=String(res.cityCode||'');
    const city=regions[c];
    // XX00 stores the two-digit province code padded with 00; keep the raw four digits in the display.
    const prefix=provincesByPrefix.get(p.slice(0,2));
    const province=/^[1-9][0-9]00$/.test(p) && prefix?.size===1?[...prefix][0]:regions[p]?.[0]||'';
    const expected=[...new Set(areas.map(a=>normal(a.province)))].filter(Boolean);
    const read=[province,city?.[0]].filter(Boolean).map(normal);
    const provinceMismatch=(read.length===2 && read[0]!==read[1]) ||
        (expected.length===1 && read.some(x=>x!==expected[0]));
    // Only compare recognized first-level city names against one unambiguous area.
    // A county or a city-code alias must not be reported as a mismatch just because its name differs.
    const cityMismatch=!!city && /^\d{3}0$/.test(c) && areas.length>0 &&
        areas.every(a=>a.city && a.city===areas[0].city) &&
        !city.slice(1).some(label=>areas.some(a=>a.area.includes(normal(label))));
    return {issuer:pretty(res.issuer,issuerName),province:pretty(p,shortPlace(province)),
        city:pretty(c,shortPlace(city?.[1])),mismatch:provinceMismatch||cityMismatch};
}
module.exports={decode,shortPlace};
