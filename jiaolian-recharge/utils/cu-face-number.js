// CU 卡面号只按已确认的发卡城市（或邯郸发卡方代码）解释。
const RAW = new Set('1251 2260 3000 3120 3130 3180 3410 3500 3620 3622 3640 4511 4630 3150 3100 4100 9000 8300 7300 4620 1380'.split(' '));
const PREFIX = new Set('2142 2154 3160 3250 3511 3220'.split(' '));
const TAIL8 = new Set('2144 4111 5240 6710 7309 2300'.split(' '));
const WIDTH = {1100:9,2230:8,2253:12,3300:8,5720:8,7100:8,5230:8};
const isSerial = s=>/^[0-9A-F]{16}$/.test(s) && !/^(0+|F+)$/.test(s);
const validCity = c=>/^\d{4}$/.test(c) && c!=='0000';
function sakHex(v) {
    if(typeof v==='number' && Number.isInteger(v) && v>=0 && v<=255) return v.toString(16).toUpperCase().padStart(2,'0');
    const s=typeof v==='string' ? v.toUpperCase().replace(/^0X/,'') : '';
    return /^[0-9A-F]{1,2}$/.test(s)?s.padStart(2,'0'):'';
}
const decimal = h=>String(parseInt(h,16));
const little = h=>decimal(h.match(/../g).reverse().join(''));
function number(city,s,issuer='',shanghai=false,sak='') {
    if(!isSerial(s)) return '';
    if(issuer==='A000') return little(s.slice(0,8));
    const tail=s.slice(-8);
    if(city==='2000' || city==='2140') {
        if(city==='2000'&&!shanghai) return '';
        const digits=decimal(tail).padStart(10,'0').match(/../g).reverse().join('');
        const sum=[...digits].reduce((acc,c,i)=>{const x=Number(c)*(i%2?2:1);return acc+(x>9?x-9:x);},0);
        const hex=sakHex(sak);
        const letter=city!=='2000'?'':['13','33','53'].includes(hex)?'C':['20','28','38','58'].includes(hex)?'U':'';
        return letter+((10-sum%10)%10)+digits;
    }
    if(RAW.has(city)) return s;
    if(PREFIX.has(city)) return city+s;
    if(city==='2120'||city==='5300') return /^(3[0-9]){8}$/.test(s)?
        (city==='2120'?'3030':'1031')+s.match(/../g).map(x=>x[1]).join(''):'';
    if(TAIL8.has(city)) return tail;
    if(city==='3210') return s.startsWith('3210')?tail:'';
    if(city==='6430') return s.slice(-9);
    if(city==='4501') return s.slice(-10);
    if(Object.prototype.hasOwnProperty.call(WIDTH,city)) return decimal(tail).padStart(WIDTH[city],'0');
    switch(city) {
        case '1130': return 'A'+s.slice(-7);
        case '4120': return 'CA'+tail;
        case '4420': return s.slice(0,8)+little(tail).padStart(8,'0');
        case '1160': return '01000'+decimal(tail);
        case '1500': return 'C010000'+decimal(tail);
        case '4250': return '74600'+s.slice(-6);
        case '4500': return '6'+s.slice(-12)+'X';
        case '7190': return '71900101'+tail;
        case '2660': return s.startsWith('2660000100')?decimal(s.slice(-6)).padStart(8,'0'):'';
        default: return '';
    }
}
// Use the formatted card-face value, not the raw application serial.
function serial16(city,printed) {
    if(!validCity(city) || !printed) return '';
    let body=printed;
    if(city==='2000') body=body.replace(/^[CUJ]/,'');
    if(city==='1130') body=body.replace(/^A/,'');
    if(city==='4120') body=body.replace(/^CA/,'');
    if(city==='1500') body=body.replace(/^C/,'');
    if(city==='4500') body=body.replace(/^6([0-9A-F]{12})X$/,'$1');
    if(PREFIX.has(city) && body.length===20 && body.startsWith(city)) body=body.slice(4);
    // Known 16-character rules carry a four-character city/type slot.
    if(body.length===16 && (RAW.has(city)||PREFIX.has(city)||city==='4420'||city==='7190')) body=body.slice(4);
    if(!/^[0-9A-F]{1,12}$/.test(body)) return '';
    return city+body.padStart(12,'0');
}
function shanghaiDebitFace(city,printed,eligible) {
    return eligible && city==='2000' && /^[CU]?\d{11}$/.test(printed) ? 'J'+printed.slice(-11) : printed;
}
module.exports={isSerial,validCity,sakHex,number,serial16,shanghaiDebitFace};
