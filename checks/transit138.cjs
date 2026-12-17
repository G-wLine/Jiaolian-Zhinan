const assert=require('node:assert/strict');
const {fake}=require('./lingnan.cjs');
const search=require('../jiaolian-recharge/utils/search');
const city=require('../jiaolian-recharge/utils/city-union');
const nfc=require('../jiaolian-recharge/utils/nfc');
const signals=require('../jiaolian-recharge/utils/card-signals');
const records=require('../jiaolian-recharge/data/iin-table');
const find=keyword=>search.searchChannels({keyword});
const wallet='00A4040008A00000063201010500', union='00A4040008A00000033301010100';
const hz='01663310FFFFFFFF02010310488010024002182820261213207612130000';
module.exports=async function verify138(){
    const blocked=records.filter(r=>r.issuer==='114514');
    const unissued=records.filter(r=>r.issuer!=='114514' && r.seg==='114514');
    assert.equal(blocked.length,38);
    assert.equal(unissued.length,40);
    assert.ok(!search.knownIssuer('114514'));
    for(const r of [...blocked,...unissued]) {
        assert.ok(!find(r.iin).some(c=>c.city===r.name),r.name);
        assert.ok(!find(r.name).some(c=>c.city===r.name && c.iinRaw===r.iin),r.name);
    }
    for(const r of blocked) assert.notEqual(search.matchIinTable(r.iin,{})?.name,r.name);
    assert.equal(search.matchIinTable('310476044',{}).name,'海南州青海(黄南)');
    assert.equal(search.matchIinTable('31048918',{}).name,'舒兰');
    assert.equal(search.matchIinTable('',{issuer:'04882422'}).name,'舒兰');
    assert.equal(search.matchIinTable('31999999',{issuer:'01663310'}).name,'杭州');
    assert.equal(search.matchIinTable('31999999',{issuer:'1663310'}),null);
    assert.equal(search.matchIinTable('31048918',{issuer:'01663310'}).name,'舒兰');
    assert.equal(nfc.parseWalletFci('9F0C1E'+hz+'9000').issuer,'01663310');
    const sh=city.parse('86982000000000003B9C3F442927F9EC0001',
        '869820007590FFFF820320003B9C3F442927F9EC20230526202807151D00','','','');
    assert.equal(sh.page.nfcCardNo,'3B9C3F442927F9EC');
    assert.equal(sh.page.nfcCardType,'0001(普通卡)');
    city.verifyNumber(sh,'3104770000000000001');
    assert.equal(sh.page.nfcCardNo,'200000000000000001');
    for (const sw of ['ERR','err','6982','6985','6A82','9000']) {
        const result=signals.inspect({probes:[{cat:'金融',aid:'A000000333010101',sw,present:sw==='9000'}]});
        assert.equal(result.denied,!['6A82','9000'].includes(sw));
    }
    const prevWx=global.wx,prevPage=global.Page,storage={};
    try {
        let page;
        global.Page=p=>{page=p;};
        const path=require.resolve('../jiaolian-recharge/pages/index/index.js');
        delete require.cache[path];require(path);
        page.setData=x=>Object.assign(page.data,x);
        async function scan(keyword='',replies={}) {
            const events=[];
            global.wx=Object.assign(fake({[wallet]:'9F0C1E'+hz+'9000',...replies},false,events),{
                showToast(){}, getStorageSync:k=>storage[k],setStorageSync:(k,v)=>{storage[k]=v;}
            });
            page.setData({keyword});
            page.onNfcTap();
            await new Promise(resolve=>setImmediate(resolve));
            assert.equal(page.data.nfcState,'found');
            return events;
        }
        for(const kw of ['978','438']){
            await scan(kw);
            assert.equal(page.data.devMode,true);
            page.onNfcClose();
            await scan();
            assert.equal(page.data.devMode,false);
            assert.deepEqual(find('114514'),[]);
            page.onNfcClose();
        }
        const blank=hz.slice(0,20)+'0'.repeat(20)+hz.slice(40);
        const events=await scan('',{[wallet]:'9000','00B095001E':blank+'9000'});
        assert.ok(events.includes('00B095001E'));
        assert.equal(page.data.nfcCardName,'杭州');
        assert.equal(page.data.nfcCardNo,'—');
        assert.equal(page.data.nfcRemark,'仅供参考');
        page.onNfcFace();
        assert.equal(storage.cardFace,true);
        page.onNfcClose();
        for(const sw of ['6F','6F1884029000','6982']){
            await scan('',{[union]:sw,'00A4040008A00000033301010200':'6F'});
            assert.equal(page.data.nfcRemark,'仅供参考，银联部分请以实际为准');
            assert.equal(page.data.nfcShowingFace,true);
            page.onNfcClose();
        }
        assert.deepEqual(find('114514'),[]);
        await scan('114514');
        page.onNfcFace();
        page.onNfcClose();
        await scan();
        assert.equal(page.data.nfcShowingFace,false);
        assert.equal(page.data.devMode,true);
        assert.equal(page.data.nfcRemark,'仅供参考');
        const shown=find('114514');
        assert.equal(shown.length,78);
        assert.equal(shown.filter(r=>r.note==='未入网').length,38);
        assert.equal(shown.filter(r=>r.note==='未发卡').length,40);
        assert.deepEqual(find('舒兰'),[]);
        page.onNfcClose();
        const enginePath=require.resolve('../jiaolian-recharge/utils/search');
        delete require.cache[enginePath];
        assert.deepEqual(require(enginePath).searchChannels({keyword:'114514'}),[]);
    } finally {global.wx=prevWx;global.Page=prevPage;}
    console.log('PASS 138 issuer, visibility 38/40, Shanghai, preference, UnionPay ERR, NFC session');
};
