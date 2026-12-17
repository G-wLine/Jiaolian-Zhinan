const assert = require('node:assert/strict');
const {fake} = require('./lingnan.cjs');
const nfc = require('../jiaolian-recharge/utils/nfc');
const city = require('../jiaolian-recharge/utils/city-union');
const wallets = require('../jiaolian-recharge/utils/local-wallets');
const regions = require('../jiaolian-recharge/data/transit-regions');
const zeros = n=>'00'.repeat(n);
const aid = s=>Buffer.from(s).toString('hex').toUpperCase();
const hex = s=>Number(s).toString(16).toUpperCase().padStart(16,'0');
const select = '00A4040009'+city.AID, read='00B095001E', balance='805C000204';
const init='805001020B01000000000000000000000F', amount='00000320002B0003200100AF202D9B9000';
const tu='00A4040008A00000063201010500', sz='00A40400075041592E535A5400';
const mf='00A40000023F00', file='00B0850000', b='00B0950000';
const transit = no=>'9F0C1C'+zeros(11)+no+'20260101203012319000';
const basic='847531000000000000003100488010024002123420261213207612130000';
const issuance='84753100000005DC48801002400212341700202608310000000000000001010720261213000000000000000000000000';
const fci='6F328409A00000000386980701A5259F0801029F0C1E'+basic+'9000';
const szData=zeros(16)+'7B000000'+zeros(8)+'9000';

module.exports = async function test136(){
    assert.equal(Object.keys(regions.cities).length,364);
    assert.equal(Object.keys(regions.interop).length,90);
    assert.equal(city.amount('0000007B9000',zeros(12)+'000003E89000',amount),'¥1.23(透支额度¥10.00)');
    assert.equal(city.amount('0000007B9000',zeros(16)+'9000',amount),'¥1.23');
    assert.equal(city.amount('FFFFFFFF9000','',amount),'—');
    assert.equal(city.parse('',basic,basic,'','').page.nfcCardType,'—');
    assert.equal(city.parse(issuance.replace('1234','4321'),basic,basic,'','').page.nfcCardType,'—');
    assert.equal(city.parse(issuance,basic,basic.replace('3100','2000'),'','').channelIin,'');
    const no='3104770012345678901', suffix=no.slice(-13);
    const sh=(serial,extra=zeros(6))=>city.parse('869875902000'+extra+serial+'20260101',
        '869820007590FFFF82032000'+serial+'20260101203001010000','','','');
    for(const dual of [no,'']){
        const card=sh(hex(suffix));
        city.verifyNumber(card,dual);
        assert.equal(card.page.nfcCardNo,dual?'20000'+suffix:hex(suffix));
        assert.equal(!!card.page.nfcPrinted,!!dual);
    }
    const wrong=sh(hex(suffix));
    city.verifyNumber(wrong,no.slice(0,-1)+'0');
    assert.equal(wrong.page.nfcCardNo,'20000'+suffix.slice(0,-1)+'0');
    const long=sh('EC7D0999950CA2A8',hex(suffix).slice(-12));
    city.verifyNumber(long,'');
    assert.equal(long.page.nfcCardNo,'EC7D0999950CA2A8');
    city.verifyNumber(long,no);
    assert.equal(long.page.nfcCardNo,'20000'+suffix);
    assert.ok(wallets.needsF({cardNo:'310487040260987654'}));
    assert.ok(!wallets.needsF({cardNo:'310487040261987654'}));
    const prevWx=global.wx, prevPage=global.Page;
    const replies={[mf]:'9000',[file]:issuance+'9000',[select]:fci,[read]:basic+'9000',
        [balance]:'0000007B9000',[init]:amount,'00A40000021001':fci,
        [select.slice(0,-2)+'02']:'9000',[tu]:transit('310487040260987654'),[sz]:'9000',[b]:szData};
    try {
        let page;
        global.Page=p=>{page=p;};
        const entry=require.resolve('../jiaolian-recharge/pages/index/index.js');
        delete require.cache[entry]; require(entry);
        page.setData=v=>Object.assign(page.data,v);
        for(const [data,first] of [[replies,'octopus'],[{[tu]:replies[tu]},'octopus'],
            [{[sz]:'9000',[b]:szData},'sz'],[{[tu]:transit('310487040261987654')},'transit']]){
            const events=[];
            global.wx=fake(data,first==='octopus',events);
            page.onNfcTap();
            await new Promise(resolve=>setImmediate(resolve));
            assert.equal(page.data.nfcPage,first);
            assert.equal(events.includes('F'),first!=='transit');
            if(data===replies){
                assert.equal(events.filter(c=>c===init).length,2);
                const size=events.length;
                for(const key of ['transit','sz','cityUnion','octopus']){
                    assert.ok(page.data.nfcLinks.some(x=>x.key===key));
                    page.onNfcSwitch({currentTarget:{dataset:{page:key}}});
                    assert.equal(page.data.nfcPage,key);
                    assert.equal(page.data.nfcLinks.length,3);
                    assert.ok(!page.data.nfcLinks.some(x=>x.key===key));
                    assert.ok(!page.data.nfcOtherApps.includes('住建部'));
                    if(key==='transit') assert.equal(page.data.nfcBalance,'-¥6.77(透支额度¥8.00)');
                    if(key==='sz') assert.equal(page.data.nfcCardNo,'123');
                    if(key==='cityUnion'){
                        assert.equal(page.data.nfcCardName,'杭州通');
                        assert.equal(page.data.nfcCardType,'1700(未知卡种)');
                        assert.equal(page.data.nfcUsable,2);
                    }
                }
                assert.equal(events.length,size);
            }
            page.onNfcClose();
        }
    } finally {nfc.stop();global.wx=prevWx;global.Page=prevPage;}
    // 独立构造文件与目录，未匹配的指令一律返回找不到文件。
    const seen=new Set();
    async function check(key,app,files,expected){
        const mock={[balance]:'000000649000','805C000104':'000000649000',...files};
        const reader=wallets.create((cmd,done)=>done(Array.isArray(mock[cmd]) ? mock[cmd].shift() : mock[cmd]||'6A82'),()=>[],init);
        await reader.start();
        if(app) await reader.application('9000',app);
        else await reader.fallback();
        const hit=reader.local[key];
        assert.ok(hit,key);
        assert.equal(hit.page.nfcCardName,regions.local[key][0]);
        assert.equal(hit.page.nfcCardNo,expected,key);
        if(key!=='df' && key!=='yz') assert.equal(hit.page.nfcBalance,(key==='mac'?'MOP$':'¥')+'1.00');
        seen.add(key);
    }
    const serial='1234567890123456', base={[mf]:'9000','00A40000021001':'9000'};
    await check('sz',aid('PAY.SZT'),{[b]:'6C1C','00B095001C':szData},'123');
    await check('szsu',aid('SUXIN.DDF01'),{[b]:serial+'C4'+zeros(19)+'9000'},serial);
    await check('cz',aid('MOT.INTERCITY01'),{[b]:zeros(10)+'1100'+serial+zeros(10)+'9000'},'1100'+serial);
    await check('mac','B0C4C3C5CDA8C7AEB0FC',{[b]:zeros(35)+'12345678909000'},'1234567890');
    await check('wh',aid('AP1.WHCTC'),{'00B08A0000':'12345678909000'},'1234567890');
    await check('ali',aid('ABCY01'),{[b]:zeros(12)+serial+'9000'},serial);
    await check('nj',aid('Nj-adf1'),{'00B0810000':zeros(23)+serial+'9000'},serial);
    const special=(key,value,no,info=basic)=>check(key,city.AID,{...base,[file]:value+'9000',[read]:info+'9000'},no);
    await special('metro','00000027','—');
    await special('ru',aid('NFCOSRuubyPay'),'12345678901234','7275'+zeros(9)+'12345678901234'+zeros(12));
    await special('xm','4000'+zeros(18)+'8014567890123456','8014567890123456');
    await special('cq',zeros(12)+'400056789012345620260101'+zeros(7)+'20300101','4000567890123456');
    await check('bj','',{...base,'00B0840000':serial+zeros(16)+'20260101203001019000'},serial);
    await check('etc','',{...base,[b]:zeros(7)+'0101001234'+serial+'2026010120300101'+zeros(22)+'9000'},serial);
    const cd=[zeros(20)+serial+'001234202601019000',zeros(12)+serial+'202601019000'];
    await check('cd','',{...base,[b]:cd.slice()},serial);
    await check('my','',{...base,[b]:cd.slice(),'00B09A0000':zeros(28)+'12349000'},'123490123456');
    for(const key of ['df','yz']){
        await check(key,'',{'906A000000':'010000'+(key==='yz'?'085A59':'084A4E')+'9100',
            '905A00000301000000':'9100','906F000000':'0F9100','90F50000010F00':'009100',
            '90BD0000070F00000000000000':zeros(23)+serial+'9100'},serial);
    }
    assert.deepEqual(seen,new Set(Object.keys(regions.local)));
    console.log('PASS 136 city/Shanghai/amounts, 4 NFC sessions, local profiles',seen.size);
};
