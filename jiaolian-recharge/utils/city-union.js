const {shortPlace}=require('./transit-codes');
// 所有偏移均从响应正文起点按字节计算，不含状态字。
const regions = require('../data/transit-regions');
const face = require('./cu-face-number');
const AID = 'A00000000386980701';
const JINHUA_CARD_FACE_REASON='金华市民卡·八婺通住建部不印卡号';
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
const serialKind = serial => /^[0-9A-F]{16}$/.test(serial) && valid(serial) ? serial.slice(0,4) : '';
// Public CU data (CJ/T 331-2016 table 5; cross-checked with TrafArch).
// Use actual Gregorian dates, not just strings of eight BCD digits.
function publicDate(value) {
    if (!/^[0-9]{8}$/.test(value)) return '';
    const y=Number(value.slice(0,4)), m=Number(value.slice(4,6)), d=Number(value.slice(6));
    const leap=y%4===0 && (y%100!==0 || y%400===0);
    const days=[31,leap?29:28,31,30,31,30,31,31,30,31,30,31];
    return y>0 && m>=1 && m<=12 && d>=1 && d<=days[m-1]
        ? value.slice(0,4)+'-'+value.slice(4,6)+'-'+value.slice(6) : '';
}
function datePair(value,startOffset,endOffset) {
    const startRaw=part(value,startOffset,startOffset+4), expiryRaw=part(value,endOffset,endOffset+4);
    const start=publicDate(startRaw), expiry=publicDate(expiryRaw);
    const shown=(raw,date)=>date || (!raw?'未读到':/^(00000000|FFFFFFFF)$/.test(raw)?raw:'未核实');
    return start && expiry && start>expiry
        ? {nfcIssueDate:'未核实',nfcExpiryDate:'未核实'} : {nfcIssueDate:shown(startRaw,start),nfcExpiryDate:shown(expiryRaw,expiry)};
}
function detailReadStatus(response) {
    const sw=(response||'').slice(-4);
    const meanings={'6A82':'文件未找到','6A83':'记录未找到','6982':'安全状态不满足','6985':'使用条件不满足'};
    if (/^[0-9A-F]{4}$/.test(sw) && sw!=='9000') return '未读到('+sw+(meanings[sw]?' '+meanings[sw]:'')+')';
    return sw==='9000' && response.length>4 ? '未核实' : '未读到';
}
function walletDateConflict(first,second,offset,label) {
    const left=publicDate(part(first,offset,offset+4)), right=publicDate(part(second,offset,offset+4));
    return left && right && left!==right ? label+'不一致：9F0C 为 '+left+'；SFI 0x15 为 '+right+'。' : '';
}
const cityTitle=(code,name)=>face.validCity(code) && name ? '('+code+')'+name : '';
function localCityTitle(name) {
    const rows=Object.entries(regions.cities).filter(([code,row])=>face.validCity(code) && row[0]===name);
    return rows.length===1?cityTitle(rows[0][0],name):'';
}
function cuInterchangeText(code) {
    if (!valid(code)) return code;
    const entry=regions.interop[code];
    if (!entry) return code;
    const status=({'互通状态正常':'互通','非互通机构':'非互通','已退出互通':'已退出互通'})[entry[1]];
    const place=regions.cities[code]?.[0] || entry[0];
    return status && place ? code+'('+place+status+')' : code;
}
function parse(mf, selected, file, balance, init, sak='',publicReply='') {
    const main = selected || file || '';
    if (!main && (!body(balance,4) || body(balance,4) === 'FFFFFFFF')) return null;
    const issue = issuance(mf);
    const serial = part(main,12,20);
    const fileCode = part(file,2,4), code = part(main,2,4);
    const conflict = valid(fileCode) && valid(code) && code !== fileCode;
    const linked = !conflict && valid(issue.serial) && (!valid(serial) || issue.serial === serial)
        && (!valid(code) || code === issue.code) && (!main || issue.dl || part(mf,0,2) === part(main,0,2));
    const issueLinked=!conflict && face.isSerial(issue.serial) && (!face.isSerial(serial)||issue.serial===serial)
        && (!main||issue.dl||part(mf,0,2)===part(main,0,2));
    const issuer=part(main,0,2)==='A000'||issueLinked&&part(mf,0,2)==='A000'?'A000':'';
    const issuedCity=issueLinked&&face.validCity(issue.code)?issue.code:'';
    const cityCode=conflict?'':issuedCity || (issuer==='A000'?'0560':face.validCity(code)?code:'');
    const rawNo=face.isSerial(serial)?serial:issueLinked?issue.serial:'';
    const region = (rawNo.startsWith(cityCode) && cityCode && regions.prefixes[rawNo.slice(0,6)]) || regions.cities[cityCode];
    const interCode = part(main,10,12);
    const inter = cityCode === interCode && regions.interop[interCode];
    const city = region ? region[0] : cityCode==='9000' ? '济南' : '';
    const brand = region && (region[1] || (inter && inter[0].split('-').pop()) || city+'城市一卡通');
    const tj = cityCode === '3000';
    const isJinhua = cityCode==='3210';
    const isSuzhou = cityCode==='2150';
    const inferredKind = conflict ? '' : serialKind(rawNo);
    const jinhuaKind = isJinhua ? inferredKind : '';
    const jinhuaUnprinted=jinhuaKind==='0080';
    const displayBrand = isJinhua ? (jinhuaUnprinted?'金华市民卡':'金华公交集团城市一卡通') :
        isSuzhou ? (rawNo[4]==='1'?'吴江市民卡':'苏州·市民卡') : brand;
    const channelIin = isJinhua ? (jinhuaKind==='0080' ? '31048805' : '') : region ? region[2] : '';
    const sh = cityCode==='2000' && valid(rawNo);
    // MF 05 和应用 9F0C/15 布局不同。序列号中段只作为上海原始参考码。
    const shKind = sh ? part(rawNo,4,6) : '';
    const kind = linked && issue.kind.length===4 ? issue.kind : valid(shKind) ? shKind : '';
    const faceNumber=conflict?'':face.number(issuedCity,rawNo,issuer,issueLinked&&issue.sh,sak);
    // 金华卡即使没有印刷号，也有独立的 16 位显示规则：保留后 12 位。
    const display=face.isSerial(rawNo) && cityCode && (rawNo.startsWith(cityCode) || cityCode==='3100' && rawNo.startsWith('4880')) ? rawNo : face.serial16(cityCode,faceNumber) ||
        (isJinhua && !faceNumber && face.isSerial(rawNo) ? cityCode+rawNo.slice(4) : '');
    const mismatchedPrefix=face.validCity(cityCode)&&face.isSerial(rawNo)&&!rawNo.startsWith(cityCode);
    const number=display || (!faceNumber ? rawNo : '');
    const displayKindCode=(isJinhua||mismatchedPrefix) ? inferredKind : (kind||inferredKind);
    const suzhouOrdinary=isSuzhou && linked && (part(mf,16,17)==='02'||issue.kind==='0002');
    const hangzhouLinkedCard=cityCode==='3100' && inferredKind==='4880';
    const displayKind=hangzhouLinkedCard?'4880(交通部卡)':suzhouOrdinary?'02(普通卡)':displayKindCode ? displayKindCode+'('+(jinhuaUnprinted?'八婺通':displayKindCode==='0001'?'普通卡':'未知卡种')+')' : '—';
    const faceReason=faceNumber?'':conflict?'住建部发卡城市信息不一致，无法计算卡面卡号。':
        !rawNo?'本次未读到有效的应用序列号。':
        jinhuaUnprinted?JINHUA_CARD_FACE_REASON:
        sh&&!issue.sh?'本次未核实上海发卡信息，无法计算卡面卡号。':
        !issuedCity&&issuer!=='A000'?'本次未核实发卡城市，无法计算卡面卡号。':
        isJinhua&&!rawNo.startsWith('3210')?'暂不支持识别这类金华卡的卡面卡号。':
        '本次读到的数据未命中该城市或卡种的卡面卡号规则。';
    // Prefer the actual public file; do not infer dates from MF or copy the TU wallet.
    const fileSerial=part(file,12,20);
    const mixed=face.isSerial(serial) && face.isSerial(fileSerial) && serial!==fileSerial;
    const publicInfo=!conflict && !mixed ? [file,selected].find(validBasic)||'' : '';
    const enabled=part(publicInfo,8,9);
    const publicMissing=conflict || mixed || (!publicInfo && (file || selected))
        ? '未核实' : detailReadStatus(publicReply);
    const dates=publicInfo ? datePair(publicInfo,20,24) :
        {nfcIssueDate:publicMissing,nfcExpiryDate:publicMissing};
    const conflictDate=(offset,label)=>{
        if (!validBasic(selected) || !validBasic(file)) return '';
        return walletDateConflict(selected,file,offset,label);
    };
    const issueDateConflict=conflictDate(20,'启用日期'), expiryDateConflict=conflictDate(24,'有效日期');
    const interop=part(publicInfo,10,12);
    const shownBalance=amount(balance,'',init);
    // Reuse the successful 15-byte 8050 response already used for overdraft.
    const purchase=body(init,15);
    const keyVersion=part(purchase,9,10), algorithm=part(purchase,10,11);
    return {channelIin, cityCode,
        page:{nfcCardName:displayBrand || '住建部城市一卡通', nfcCardNo:number || '—', nfcNumberLabel:'卡序列号', nfcStandardNumber:display, jinhuaUnprinted,
            nfcCityTitle:cityTitle(cityCode,city), nfcIssuerCode:cuPublicIssuer(selected,file,issueLinked?mf:''),
            nfcCityCode:conflict?'未核实':issuingRegion(cityCode,city), nfcFaceNumber:faceNumber, nfcFaceNumberReason:faceReason,nfcOwnDirectories:issueLinked?['MF']:[],
            nfcCardType:displayKind, nfcBalance:shownBalance==='—'?detailReadStatus(balance):shownBalance,
            nfcCardStatus:enabled==='00'?'00(未启用)':enabled==='01'?'01(已启用)':enabled||publicMissing,
            nfcIssueDate:issueDateConflict?'未核实':dates.nfcIssueDate, nfcExpiryDate:expiryDateConflict?'未核实':dates.nfcExpiryDate,
            nfcIssueDateConflict:issueDateConflict, nfcExpiryDateConflict:expiryDateConflict,
            nfcInterchange:cuInterchangeText(interop)||publicMissing,
            nfcAlgorithm:keyVersion||detailReadStatus(init), nfcAlgMark:algorithm==='00'?'00(正常)':algorithm?algorithm+'(异常)':detailReadStatus(init),
            nfcChannelsUnlisted:tj || (isJinhua && !channelIin), nfcRemark:isJinhua ? (channelIin?'仅匹配金华市民卡充值渠道':'无渠道') : tj ? '天津住建部充值渠道与天津交联不同，暂未收录'
                : !city ? '未识别发卡城市，暂不匹配充值渠道'
                : channelIin ? '充值渠道参考'+city+'交联，以渠道实际支持为准' : city+'充值渠道暂未收录'}};
}
function numberUi(detail,dual,printed=detail.nfcFaceNumber) {
    if(!dual) return {nfcCardNo:detail.nfcCardNo,nfcFaceNumber:printed,nfcFaceNumberReason:detail.nfcFaceNumberReason||''};
    const standard=detail.nfcStandardNumber;
    return {nfcCardNo:standard||(face.isSerial(detail.nfcCardNo)||detail.nfcFaceNumber?'未核实':'未读到'),nfcFaceNumber:'',
        nfcFaceNumberReason:detail.jinhuaUnprinted?JINHUA_CARD_FACE_REASON:'有交通部应用的卡，卡面通常不印住建部卡号。'};
}
module.exports = {AID, valid, validBasic, body, part, money, amount, issuance, parse, displayNumber:face.serial16, serialKind, localCityTitle, numberUi, datePair, walletDateConflict};

function cuPublicIssuer(selected,file,mf='') {
    const read=[file,selected].filter(validBasic).map(x=>part(x,0,2)).filter(v=>/^[0-9A-F]{4}$/.test(v) && valid(v));
    if(new Set(read).size>1) return '未核实';
    const value=read[0]||part(mf,0,2);
    return value.length===4 && valid(value)?value+'(未核实)':'';
}
function issuingRegion(code,name) {
    return face.validCity(code)?code+'('+(shortPlace(name)||'未核实')+')':'';
}
function regionFromCityTitle(title) {
    const m=/^\(([0-9]{4})\)(.+)$/.exec(title||'');
    return m?issuingRegion(m[1],m[2]):'';
}
function localPublicRegion(file,selected,title) {
    const expected=/^\(([0-9]{4})\)/.exec(title||'')?.[1];
    if(!expected) return {};
    const data=[file,selected].filter(validBasic);
    const own=data.filter(x=>part(x,2,4)===expected && face.isSerial(part(x,12,20)));
    if(!own.length) return {};
    if(data.some(x=>face.validCity(part(x,2,4)) && part(x,2,4)!==expected) ||
        new Set(own.map(x=>part(x,12,20))).size>1) return {nfcIssuerCode:'未核实',nfcCityCode:'未核实'};
    return {nfcIssuerCode:cuPublicIssuer(own[1]||'',own[0]), nfcCityCode:regionFromCityTitle(title)};
}
module.exports.regionFromCityTitle=regionFromCityTitle;
module.exports.localPublicRegion=localPublicRegion;
