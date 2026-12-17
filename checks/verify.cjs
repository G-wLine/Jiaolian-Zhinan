const fs=require('fs'),m=require('path').join(__dirname,'../jiaolian-recharge'),n=require(m+'/utils/nfc'),f=require(m+'/utils/card-signals');
async function test({label,replies}){
 const cmds=[];
 let discover;
 const api={
  onDiscovered(fn){discover=fn},offDiscovered(){},stopDiscovery(){},
  startDiscovery(o){o.success();discover({techs:['isoDep']})},
  getIsoDep(){return {connect(o){o.success()},close(o){if(o.success)o.success()},transceive(o){
     const key=n.bytesToHex(o.data);cmds.push(key);
     const value=replies[key]||'6A82';
     queueMicrotask(()=>value==='FAIL'?o.fail({errMsg:'mock read failed'}):o.success({data:n.hexToBytes(value).buffer}))
  }}}
 };
 global.wx={getSystemInfoSync:()=>({platform:'android'}),getNFCAdapter:()=>api};
 const log=[];const r=await n.readTransitWallet({onApdu:(a,h,e,u)=>{if(u.cat==='金融')log.push(h)}});require('assert')(log.every(x=>x.length<=12));n.stop();
 const p=f.classify(r,s.areaDisplayByCode);
 const rows=s.matchCardNo(r.cardNo,p);
 return ([label,rows[0]?.city,rows.map(x=>x.id.split('-')[1]),p.apps,p.bank,p.human,r.cardType,r.df69,cmds]);
}

const assert = require('node:assert/strict'),crypto = require('node:crypto');
function lines(name){return fs.readFileSync(__dirname+'/'+name,'utf8').trim().split(/\r?\n/)}
let s;
async function main(){
 const assets = __dirname+'/../jiaolian-android/app/src/main/assets/';
 for(const key of ['channels','iin-table','rules','areas','mini-links','update-log','bank-bins','transit-regions']){
   const android = JSON.parse(fs.readFileSync(assets+key+'.json','utf8'));
   const mini = JSON.parse(JSON.stringify(require(m+'/data/'+key+'.js')));
   assert.deepEqual(mini,android,key);
 }
 console.log('PASS shared data');
 require('./links139.cjs')();
 s=require(m+'/utils/search');
 for(const mode of ['manual','nfc','extra']){
   const examples=require('./'+mode+'.json'),expected=lines(mode+'.sha256');
   assert.equal(examples.length,expected.length);
   examples.forEach(([cat,o],i)=>{
     const rows=mode==='nfc'?s.matchCardNo(o.no,o.probe):s.searchChannels(o);
     const res=rows.map(c=>[c.city,c.app,c.min,c.category,c.province,c.iinRaw,c.note,''+c.id,!!c.placeholder,c.renew,!!c.closed,!!c.isFallback,c.payTags.map(t=>t.name)].map(x=>x??''));
     const hash=crypto.createHash('sha256').update(JSON.stringify(res)).digest('hex');
     assert.equal(hash,expected[i],mode+' #'+(i+1)+' '+cat);
   });
   console.log('PASS',mode,examples.length);
 }
 const checks=lines('mock.in').map(JSON.parse),expected=lines('mock.expected').map(JSON.parse);
 assert.equal(checks.length,expected.length);
 for(const [i,item] of checks.entries())assert.deepEqual(await test(item),expected[i],item.label);
 console.log('PASS simulated NFC',checks.length);
 await require('./octopus.cjs')();
 await require('./lingnan.cjs')();
 await require('./city-union.cjs')();
 await require('./transit136.cjs')();
 await require('./transit137.cjs')();
 await require('./transit138.cjs')();
}
main().catch(e=>{console.error(e);process.exitCode=1});
