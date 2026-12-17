const assert = require('node:assert/strict');
const nfc = require('../jiaolian-recharge/utils/nfc');
const wallets = require('../jiaolian-recharge/utils/wallets');
const appy = '00A40400085041592E4150505900', ticl = '00A40400085041592E5449434C00';
const wallet = '00A4040008A00000063201010500';
const info = '00B0950046', balance = '805C000204', idm = '0102030405060708';
function file(place, code) {
    return '00'.repeat(11) + '0012345678' + '1234' + '00'.repeat(31) + place + '00'.repeat(8) + code + '9000';
}
function fake(replies, octopus, events) {
    let discover;
    const reply = (o, hex) => queueMicrotask(() => o.success({data:nfc.hexToBytes(hex).buffer}));
    const api = {
        onDiscovered(fn){discover=fn;}, offDiscovered(){}, stopDiscovery(){},
        startDiscovery(o){o.success();discover({techs:['nfcA','isoDep']});},
        getIsoDep(){return {
            connect(o){o.success();}, close(o){o.success?.();},
            transceive(o){
                const cmd = nfc.bytesToHex(o.data);
                events.push(cmd);
                reply(o, replies[cmd] || '6A82');
            }
        };},
        getNfcF(){
            events.push('F');
            return {
                connect(o){o.success();}, close(){},
                transceive(o){
                    const cmd=nfc.bytesToHex(o.data);
                    events.push(cmd);
                    if (!octopus) return o.fail();
                    if (cmd==='00060080080000') reply(o, '01'+idm+'0120'+'00'.repeat(6));
                    else if (cmd==='001006'+idm+'011701018000') reply(o,'1D07'+idm+'00000100000258'+'00'.repeat(12));
                    else o.fail();
                }
            };
        }
    };
    return { getSystemInfoSync:()=>({platform:'android'}), getNFCAdapter:()=>api };
}
module.exports = async function verifyLingnan(){
    const cases = {
        '01':'羊城通','11':'广佛通','25':'珠海通','30':'红海通','35':'五邑通','40':'肇庆通','42':'中山通',
        '48':'惠州通','50':'湛江通','51':'汕头','52':'韶州通','53':'河源粤支付','54':'漠江通','55':'清远市民卡',
        '56':'茂城通','57':'嘉应通','59':'榕江通','60':'岭云通','61':'潮州通','80':'','FF':''
    };
    const prevWx=global.wx, prevPage=global.Page;
    const both = {[appy]:'9000',[ticl]:'9000',[info]:file('01','0300'),[balance]:'0000092E9000'};
    const transit = '9F0C1C'+'00'.repeat(11)+'31048703123456789020260101203012319000';
    try {
        for (const [place, name] of Object.entries(cases)) {
            const events=[];
            global.wx=fake({...both,[info]:file(place,'5600')},false,events);
            const r = await nfc.readTransitWallet({});
            nfc.stop();
            const p=wallets.lingnanPage(r.lingnan);
            assert.equal(p.nfcCardName,name?'岭南通·'+name:'岭南通');
            assert.equal(p.nfcCardType,'5600(学生卡)');
            assert.equal(p.nfcCardNo,'0012345678');
            assert.equal(p.nfcBalance,'¥23.50');
            assert.equal(events[events.indexOf(appy)+1],info);
            assert.equal(events[events.indexOf(ticl)+1],balance);
            assert.ok(events.indexOf('F')>events.indexOf(wallet));
            assert.equal(r.octopus,false);
        }
        for (const [replies,no,type,money] of [
            [{[appy]:'9000',[info]:'6C3C','00B095003C':file('01','5900')},'0012345678','5900(旅游日票)','—'],
            [{[ticl]:'9000',[balance]:'000000009000'},'—','—','¥0.00'],
            [{...both,[info]:'00009000',[balance]:'FFFF9000'},'—','—','—'],
            [{...both,[info]:file('11','A100').replace('0012345678','00FF345678')},'—','—','¥23.50'],
            [{...both,[info]:file('11','A100'),[balance]:'FFFFFFFF9000'},'0012345678','A100(未知卡种)','—']
        ]) {
            const events=[];
            global.wx=fake(replies,false,events);
            const r=await nfc.readTransitWallet({});
            nfc.stop();
            const p=wallets.lingnanPage(r.lingnan);
            assert.deepEqual([p.nfcCardNo,p.nfcCardType,p.nfcBalance],[no,type,money]);
            assert.equal(events.filter(c=>c==='F').length,1);
        }
        let page;
        global.Page=p=>{page=p;};
        require('../jiaolian-recharge/pages/index/index.js');
        for(const [hasTransit,hasF] of [[false,false],[true,false],[false,true],[true,true]]){
            const events=[];
            global.wx=fake({...both,[wallet]:hasTransit?transit:'6A82'},hasF,events);
            page.setData = values=>Object.assign(page.data,values);
            page.onNfcTap();
            await new Promise(resolve=>setImmediate(resolve));
            assert.equal(page.data.nfcState,'found');
            assert.equal(page.data.nfcPage,hasF?'octopus':hasTransit?'transit':'lingnan');
            const size=events.length;
            assert.equal(page.data.nfcLinks.length,Number(hasF)+Number(hasTransit));
            if(hasF){
                assert.equal(page.data.nfcBalance,'HK$10.0(透支额度50)');
                assert.ok(page.data.nfcMatches.every(row=>row.city==='香港'));
                assert.equal(page.data.nfcUsable,1);
            }
            page.onNfcSwitch({currentTarget:{dataset:{page:'lingnan'}}});
            assert.equal(page.data.nfcCardType,'0300(普通卡)');
            assert.equal(page.data.nfcCardName,'岭南通·羊城通');
            assert.ok(page.data.nfcMatches.every(row=>row.city==='广州'));
            assert.equal(page.data.nfcUsable,7);
            if(hasTransit){
                page.showNfcDetail('transit');
                assert.equal(page.data.nfcCardNo,'310487031234567890');
            }
            assert.equal(events.length,size);
            page.onNfcClose();
            assert.equal(page._nfcPages,null);
        }
        console.log('PASS Lingnan regions 21, partial reads 5, page combinations 4');
    } finally {
        nfc.stop();
        global.wx=prevWx;
        global.Page=prevPage;
    }
};
module.exports.fake = fake;
