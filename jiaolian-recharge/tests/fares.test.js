const assert=require('node:assert/strict');
const test=require('node:test');
const {pass,applicable}=require('../utils/fares');
const {indexFor}=require('../utils/log-focus');
test('1002 separate expiry, serial guard and read failure',()=>{
    const no='4880100240021828', file='00'.repeat(12)+no+'2026120120261231';
    const read=(amount,date='20261223')=>pass(file,no,amount,date);
    assert.match(read('00000000').body,/0 次/);
    assert.match(read('0000000C','20261130').body,/未生效/);
    assert.equal(read('0000000C','20270101').expired,true);
    assert.match(read('').body,/未读到/);
    assert.match(read('FFFFFFFF').body,/未读到/);
    assert.match(pass(file.slice(0,40),no,'00000001').body,/有效期  未读到/);
    assert.equal(pass(file,'1111111111111111','00000000'),null);
});
test('issuer and wallet are isolated',()=>{
    const p={nfcCardType:'01(普通卡)',nfcCityCode:'2900(上海)',nfcCardNo:'310477001123'};
    assert.equal(applicable('transit',p,'20261201').length,1);
    assert.equal(applicable('transit',p,'20261130').length,0);
    assert.equal(applicable('transit',{...p,nfcCityCode:'1000'},'20261201').length,0);
    assert.equal(applicable('transit',{...p,nfcCardType:'02'},'20261201').length,0);
    assert.equal(applicable('octopus',{})[0].subsidy,true);
    assert.equal(applicable('cd',{})[0].title.startsWith('成都'),true);
    assert.equal(applicable('my',{}).length,0);
    assert.equal(applicable('lingnan',{nfcCityTitle:'(5100)广州',nfcCardType:'0300(普通卡)'}).length,1);
});
test('log targets are exact, menu does not anchor',()=>{
    assert.equal(indexFor(['v1.0.390　test','v1.0.39　demo'],'1.0.39'),1);
    assert.equal(indexFor([{version:'v2.2'}],'2.2'),0);
    assert.equal(indexFor(['v1.0.39　demo'],undefined),-1);
});

test('local discounts stay within their own application and card type',()=>{
    const {walletLocal}=require('../utils/fares');
    assert.equal(walletLocal('metro',{nfcCityTitle:'武汉'}).length,0);
    assert.equal(walletLocal('cd',{nfcCardType:'02'}).length,0);
    assert.ok(walletLocal('cd',{nfcCardType:'—'}).length);
    assert.ok(walletLocal('cityUnion',{nfcCityTitle:'(2000)上海'}).some(r=>r.body.includes('120分钟')));
});
test('mock MF -> 1001 -> 1002 does not replace wallet balance or borrow expiry',async()=>{
    const no='4880100240021828',calls=[];
    const account=(start,end)=>'00'.repeat(12)+no+start+end;
    let fid='mf';
    const wallet=require('../utils/local-wallets').create((cmd,done)=>{
        calls.push(cmd);
        if(cmd==='00A40000023F00'){fid='mf';return done('9000');}
        if(/^00A4000002100[12]$/.test(cmd)){fid=cmd.slice(-4);return done('9000');}
        if(cmd==='00B0950000'){
            const data=fid==='mf'?'00'.repeat(20)+no+'000000'+'20241212':
                fid==='1001'?account('20241212','20341212'):account('20260601','20260630');
            return done(data+'9000');
        }
        if(cmd==='805C000204')return done((fid==='1002'?'00000000':'0000012C')+'9000');
        done('6A82');
    },()=>[]);
    await wallet.start();
    await wallet.fallback('31047800');
    const p=wallet.local.cd.page;
    assert.ok(calls.includes('00A40000021002'));
    assert.match(p.nfcPass.body,/0 次/);
    assert.match(p.nfcPass.body,/20260601-20260630/);
    assert.doesNotMatch(p.nfcPass.body,/20341212/);
    assert.match(p.nfcBalance,/3\.00/);
});
