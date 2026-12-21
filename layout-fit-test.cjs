const {readFileSync}=require('node:fs');
const vm=require('node:vm');
const assert=require('node:assert/strict');
let page, bottom=800;
const expanded={transit:580,cityUnion:650,xm:620};
const wx={
  getStorageSync:()=>false,
  createSelectorQuery(){
    const self={select:()=>self,boundingClientRect:()=>self,exec:f=>{
      const mode=page.data.nfcShowMore||page.data.nfcMeasuringExpanded;
      f([{top:page.data.nfcDialogTop||40,height:(mode?expanded[page.data.nfcPage]:320)*page.data.nfcDialogScale},{top:bottom}]);
    }};
    return self;
  }
};
vm.runInNewContext(readFileSync(__dirname+'/jiaolian-recharge/pages/index/index.js','utf8'),{
  wx, Page:def=>page=def, require:(id)=> id.endsWith("/area.js") ? {columns:()=>[]} : id.endsWith("/search.js") ? {PAY_METHODS:[],CATEGORIES:[],MIN_TIERS:[],sortMinTiers:()=>[]} : id.endsWith("/history.js") ? {get:()=>[]} : {}, setTimeout, clearTimeout
});
page.setData=(props,f)=>{Object.assign(page.data,props); f?.();};
function results(bottomEdge) {
  bottom=bottomEdge;
  Object.assign(page.data,{nfcState:'idle',nfcDialogTop:0,nfcDialogScale:1,nfcMeasuringExpanded:false,nfcShowMore:false});
  page._nfcPages=Object.fromEntries(Object.entries(expanded).map(([k])=>[k,{nfcMatches:[],nfcCardName:k,nfcCityCode:"3100"}]));
  page.showNfcDetail('transit');
}
results(800);
assert.equal(page.data.nfcDialogTop,95);
assert.equal(page.data.nfcShowMore,false);
assert.equal(page.data.nfcDialogScale,1);
page.onNfcMore();
page.showNfcDetail('cityUnion');
assert.equal(page.data.nfcDialogTop,95);
assert.equal(page.data.nfcDialogScale,1);
results(555);
assert.equal(page.data.nfcDialogTop,40);
assert.equal(page.data.nfcDialogScale,1);
page.onNfcMore();
page.showNfcDetail('cityUnion');
assert.equal(page.data.nfcDialogTop,40);
assert.ok(page.data.nfcDialogScale<1);
assert.ok(40+page.data.nfcDialogScale*expanded.cityUnion<=555);
page.onNfcMore();
assert.equal(page.data.nfcDialogTop,40);
assert.equal(page.data.nfcDialogScale,1);
console.log('WeChat layout cases passed: longest page anchor, smaller viewport, fixed top, collapse/expand, and app switch');
