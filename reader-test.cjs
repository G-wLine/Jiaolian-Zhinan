'use strict';
const assert=require('node:assert/strict');
const {create}=require('./jiaolian-recharge/utils/local-wallets');
const {inspect,classify}=require('./jiaolian-recharge/utils/card-signals');
const {displayName}=require('./jiaolian-recharge/utils/transit-name');
const {clipboard}=require('./jiaolian-recharge/utils/read-log');
const {bankOfPan}=require('./jiaolian-recharge/data/bank-bins');
const search=require('./jiaolian-recharge/utils/search');
const reader=send=>create((cmd,cb)=>cb(send(cmd)),()=>[],'8050','');
async function test(){
    const serial='1234567812345678',mf='00006210'+'00'.repeat(16)+serial+'00123420250101';
    const app='00006210'+'00'.repeat(8)+serial+'2025010120350101';
    for(const face of [true,false]){
        let main=true;
        const r=reader(cmd=>{
            switch(cmd){
                case '00A40000023F00':main=true;return '9000';
                case '00A40000021001':main=false;return '9000';
                case '00B0950000':return (main?mf:app)+'9000';
                case '00B0940000':return face?'00'.repeat(28)+'12349000':'6A82';
                case '805C000204':return '000000649000';
                default:return '6A82';
            }
        });
        await r.start();await r.fallback('31047808');
        const page=r.local.my.page;
        assert.equal(page.nfcCardNo,serial);
        assert.equal(page.nfcFaceNumber,face?'123412345678':'');
        assert.equal(page.nfcBalance,'¥1.00');
    }
    let purse=0;
    const xm=reader(cmd=>{
        if(cmd==='00A40000023F00') return '9000';
        if(cmd==='00B0850000') return '4000'+'00'.repeat(18)+'80100000000000019000';
        if(cmd==='00A4040009A0000000038698070100'){purse=1;return '9000';}
        if(cmd==='00A4040009A0000000038698070200'){purse=2;return '9000';}
        return cmd==='805C000204'?(purse===1?'000000649000':'000000C89000'):'6A82';
    });
    await xm.start();await xm.fallback('31050608');
    assert.equal(xm.local.xm.page.nfcBalance,'¥1.00 / 专用¥2.00');
    assert.equal(xm.city,null);
    const probe={marks:['双标'],standards:['住建部'],ppse:inspect({cardNo:'31048312',probes:[{cat:'PPSE',sw:'6A82'}]})};
    const hit=search.matchIinTable('3104831290000000000',probe);
    assert.equal(hit.name,'无锡江阴');
    assert.match(search.matchIinTable('3104831280000000000',probe).name,/宜兴/);
    assert.match(probe.ppse.text,/6A82/);
    assert.match(displayName('卡面',hit,probe,{}),/卡面-双标住建部-PPSE未找到/);
    assert.equal(bankOfPan('6228060000000000'),'');
    for(const bin of ['621225','621226']) assert.equal(bankOfPan(bin+'0000000000'),'工行');
    assert(!clipboard([{recv:'返回: '+serial+'9000',cat:'地方钱包'}],'').includes(serial));
    console.log('PASS 地方钱包、卡面切换与匹配、PPSE、BIN、日志');
}
test().catch(e=>{console.error(e);process.exitCode=1});
