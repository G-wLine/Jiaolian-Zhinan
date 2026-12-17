// 所有偏移均从响应正文起点按字节计算，不含状态字。
const regions = require('../data/transit-regions');
const AID = 'A00000000386980701';
const valid = value => !!value && !/^(0+|F+)$/.test(value);
const part = (s, i, j) => s && s.length >= 2*j ? s.slice(2*i, 2*j) : '';
const body = (r, bytes) => r && r.endsWith('9000') && (!bytes || r.length === bytes*2+4) ? r.slice(0,-4) : '';
const validBasic = value => valid(value) && /^[0-9A-F]{60}$/.test(value);
const money = (v, unit='¥') => (v<0?'-':'') + unit + (Math.abs(v)/100).toFixed(2);
function amount(balance, combined, init, transit=false) {
    const raw = body(balance,4), full = body(combined,16);
    const field = i => part(full,i,i+4);
    const usable = v => !!v && !/^F+$/.test(v);
    const limitHex = usable(field(12)) ? field(12) : part(body(init,15),6,9);
    const limit = usable(limitHex) ? parseInt(limitHex,16) : 0;
    let net = usable(raw) ? parseInt(raw,16) - (transit ? limit : 0) : null;
    // 综合查询分列实存及已透支。全零空响应不能覆盖有效的普通余额。
    if (transit && full && [0,4,8,12].every(i=>usable(field(i)))) {
        const [actual,max,used] = [0,4,8].map(i=>parseInt(field(i),16));
        if (used<=limit && actual<=max && (max>0 || net===null)) net=actual-used;
    }
    return net===null ? '—' : money(net) + (limit ? '(透支额度'+money(limit)+')' : '');
}
// 以十进制逐位运算，避免小程序 Number 丢失低位。超长值保留完整十进制序列号。
function decimal(hex) {
    const digits=[0];
    for (const digit of hex) {
        let carry=parseInt(digit,16);
        for(let i=0;i<digits.length;i++){
            const n=digits[i]*16+carry;
            digits[i]=n%10;
            carry=Math.floor(n/10);
        }
        while(carry){ digits.push(carry%10); carry=Math.floor(carry/10); }
    }
    return digits.reverse().join('');
}
function issuance(mf) {
    const dl = mf.length >= 60 && mf.startsWith('869800008600001160');
    const sh = mf.length >= 48 && mf.startsWith('869875902000');
    const special = sh || (mf.length >= 48 && mf.startsWith('86982153'));
    const code = dl ? '1160' : sh ? '2000' : part(mf,2,4);
    const serial = dl ? part(mf,6,14) : special ? part(mf,12,20) : part(mf,8,16);
    return {code,serial,sh,dl,kind:dl || special ? '' : part(mf,16,18)};
}
function parse(mf, selected, file, balance, init) {
    const main = selected || file || '';
    if (!main && (!body(balance,4) || body(balance,4) === 'FFFFFFFF')) return null;
    const issue = issuance(mf);
    const serial = part(main,12,20);
    const fileCode = part(file,2,4), code = part(main,2,4);
    const conflict = valid(fileCode) && valid(code) && code !== fileCode;
    const linked = !conflict && valid(issue.serial) && (!valid(serial) || issue.serial === serial)
        && (!valid(code) || code === issue.code) && (!main || issue.dl || part(mf,0,2) === part(main,0,2));
    const cityCode = conflict ? '' : valid(code) ? code : linked ? issue.code : '';
    const rawNo = valid(serial) ? serial : linked ? issue.serial : '';
    const region = (rawNo.startsWith(cityCode) && cityCode && regions.prefixes[rawNo.slice(0,6)]) || regions.cities[cityCode];
    const interCode = part(main,10,12);
    const inter = cityCode === interCode && regions.interop[interCode];
    const city = region && region[0];
    const brand = region && (region[1] || (inter && inter[0].split('-').pop()) || city+'城市一卡通');
    const tj = cityCode === '3000';
    const channelIin = region ? region[2] : '';
    const sh = cityCode==='2000' && valid(rawNo);
    // MF 05 和应用 9F0C/15 布局不同。序列号中段只作为上海原始参考码。
    const kind = linked && valid(issue.kind) ? issue.kind : sh ? part(rawNo,4,6) : '';
    const qd = cityCode==='2660' && /^2660000100[0-9A-F]{6}$/.test(rawNo);
    const number = qd ? '26600001'+decimal(rawNo.slice(-6)).padStart(8,'0') : rawNo;
    return {channelIin, cityCode,
        page:{nfcCardName:brand || '住建部城市一卡通', nfcCardNo:number || '—',
            nfcCardType:kind==='0001' ? '0001(普通卡)' : kind ? kind+'(未知卡种)' : '—', nfcBalance:amount(balance,'',init),
            nfcChannelsUnlisted:tj, nfcRemark:tj ? '天津住建部充值渠道与天津交联不同，暂未收录'
                : !city ? '未识别发卡城市，暂不匹配充值渠道'
                : channelIin ? '充值渠道参考'+city+'交联，以渠道实际支持为准' : city+'充值渠道暂未收录'}};
}
function verifyNumber(card, transitNo) {
    if (!card) return;
    if (card.cityCode==='3100' && /^31048801\d{10,12}$/.test(transitNo||'') && /^4880\d{12}$/.test(card.page.nfcCardNo))
        card.page.nfcCardNo='3100'+card.page.nfcCardNo.slice(4);
    if (card.cityCode==='2000' && /^31\d{16,18}$/.test(transitNo||'')) {
        card.page.nfcCardNo='20000'+transitNo.slice(-13);
        card.page.nfcPrinted=true;
    }
}
module.exports = {AID, valid, validBasic, body, part, money, amount, issuance, parse, verifyNumber};
