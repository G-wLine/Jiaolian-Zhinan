const assert = require('node:assert/strict');
const nfc = require('../jiaolian-recharge/utils/nfc');
const {fake} = require('./lingnan.cjs');
const select = '00A4040009A00000000386980701', read = '00B095001E', balance = '805C000204';
const init = '805001020B01000000000000000000000F';
const basic = '869820007590FFFF820320003B9C3F442927F9EC20230526202807151D00';
const fci = '6F328409A00000000386980701A5259F0801029F0C1E' + basic + '9000';
const sample = '00000320002B0003200100AF202D9B9000';
const replies = {[select]:fci, [read]:basic+'9000', [balance]:'000000009000', [init]:sample};
const file = code => '8698' + code + basic.slice(8) + '9000';

module.exports = async function verifyCityUnion() {
    const prevWx = global.wx, prevPage = global.Page;
    async function scan(changes) {
        const events = [], log = [];
        global.wx = fake({...replies, ...changes}, false, events);
        const result = await nfc.readTransitWallet({onApdu:(cmd,resp)=>log.push([cmd,resp])});
        nfc.stop();
        assert.ok(!events.includes('F'));
        return {card:result.cityUnion, events, log};
    }
    try {
        const {card, events, log} = await scan({});
        const pos = events.indexOf(select);
        assert.deepEqual(events.slice(pos, pos+4), [select,read,balance,init]);
        assert.equal(events.filter(c=>c===init).length, 1);
        assert.deepEqual(log.find(row=>row[0]===init), [init,'[已隐藏]9000']);
        assert.equal(card.page.nfcCardNo, '3B9C3F442927F9EC');
        assert.equal(card.page.nfcCardType, '2927(未知卡种)');
        assert.equal(card.page.nfcBalance, '¥0.00(透支额度¥8.00)');
        assert.equal(card.channelIin, '31047700');
        for (const response of ['6A82','00009000',sample.replace('2B000320','2B000000'),sample.replace('2B000320','2BFFFFFF')]) {
            const r = await scan({[init]:response,[balance]:'0000007B9000'});
            assert.equal(r.card.page.nfcBalance, '¥1.23');
        }
        assert.equal((await scan({[balance]:'6A82'})).card.page.nfcBalance, '—');
        assert.deepEqual((await scan({[read]:'6A82'})).card, card);
        assert.equal((await scan({[read]:file('1500')})).card.channelIin, '');
        assert.equal((await scan({[select]:'9000',[read]:file('9999')})).card.channelIin, '');
        for (const change of [{[select]:fci.replace('86980701','86980702')},
            {[select]:'6A82',[select.slice(0,-2)+'02']:'9000'},
            {[select]:'9000',[read]:'00009000',[balance]:'FFFFFFFF9000'}]) {
            const r = await scan(change);
            assert.equal(r.card, null);
            assert.ok(!r.events.includes(init));
        }
        let page;
        global.Page = p=>{page=p;};
        const path = require.resolve('../jiaolian-recharge/pages/index/index.js');
        delete require.cache[path];
        require(path);
        page.setData = values => Object.assign(page.data, values);
        const wallet = '00A4040008A00000063201010500';
        const transit = '9F0C1C'+'00'.repeat(11)+'31048703123456789020260101203012319000';
        for (const [code, city, name, count, dual] of [
            ['2000','上海','上海公共交通卡',2], ['2660','青岛','琴岛通',5],
            ['3300','南昌','洪城一卡通',3], ['1500','哈尔滨','哈尔滨城市通',2],
            ['3000','天津','天津公交',0], ['9999','','住建部城市一卡通',0],
            ['2000','上海','上海公共交通卡',2,true], ['3000','天津','天津公交',0,true],
        ]) {
            const commands = [];
            const transitNo = (code === '3000' ? '31049102' : '31048703') + '1234567890';
            const transitFci = transit.replace('310487031234567890', transitNo);
            global.wx = fake({...replies,[select]:'9000',[read]:file(code),[wallet]:dual?transitFci:'6A82'}, false, commands);
            page.onNfcTap();
            await new Promise(resolve=>setImmediate(resolve));
            assert.equal(page.data.nfcPage, dual?'transit':'cityUnion');
            const size = commands.length;
            const originalMatches = page.data.nfcMatches.slice();
            if (dual) {
                assert.equal(page.data.nfcCardNo, transitNo);
                assert.equal(page.data.nfcLinks[0].name,'住建部');
                page.onNfcSwitch({currentTarget:{dataset:{page:'cityUnion'}}});
            }
            assert.equal(page.data.nfcCardName, name);
            assert.equal(page.data.nfcCardNo, code==='2000' && dual?'20000'+transitNo.slice(-13):'3B9C3F442927F9EC');
            assert.equal(page.data.nfcUsable, count, city);
            assert.ok(page.data.nfcMatches.every(row=>row.city===city));
            assert.equal(page.data.nfcChannelsUnlisted, code === '3000');
            if (code === '3000') {
                assert.equal(page.data.nfcRemark, '天津住建部充值渠道与天津交联不同，暂未收录');
                assert.deepEqual(page.data.nfcMatches, []);
            } else if (city) {
                assert.equal(page.data.nfcRemark, '充值渠道参考' + city + '交联，以渠道实际支持为准');
            }
            if (dual) {
                page.showNfcDetail('transit');
                assert.equal(page.data.nfcChannelsUnlisted, false);
                if (code === '3000') {
                    assert.equal(page.data.nfcUsable, 3);
                    assert.equal(page.data.nfcCardName, '天津(双标)-未定');
                    assert.deepEqual(page.data.nfcMatches, originalMatches);
                    page.showNfcDetail('cityUnion');
                    assert.equal(page.data.nfcUsable, 0);
                    assert.deepEqual(page.data.nfcMatches, []);
                    page.showNfcDetail('transit');
                }
                assert.equal(page.data.nfcCardNo, transitNo);
            }
            assert.equal(commands.length, size);
            page.onNfcClose();
        }
        console.log('PASS city wallet sample 1, fallbacks 11, pages 8');
    } finally {
        nfc.stop();
        global.wx = prevWx;
        global.Page = prevPage;
    }
};
