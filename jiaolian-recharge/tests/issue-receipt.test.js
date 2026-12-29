const assert = require('assert');
const store = require('../utils/issue-receipt');
const api = require('../utils/issue-feedback');
let spec, seq = 0, blockedStorage = false, modal;
const local = new Map(), calls = [];
global.Page = x => { spec = x; };
global.wx = {
    getStorageSync: key => local.has(key) ? structuredClone(local.get(key)) : '',
    setStorageSync: (key, value) => {
        if (blockedStorage) throw Error('blocked storage');
        local.set(key, structuredClone(value));
    },
    removeStorageSync: key => local.delete(key),
    getRandomValues: x => x.success({ randomValues: new Uint8Array(16).fill(++seq).buffer }),
    request: x => {
        if (x.method === 'POST') assert.strictEqual(store.read().receipt.requestId, x.data.requestId);
        calls.push(x);
    },
    showModal: x => { modal = x; },
    uploadFile: x => {
        assert.strictEqual(store.read().receipt, null);
        calls.push(x);
        return { abort() {} };
    },
};
require('../pages/feedback/feedback');
const makePage = () => Object.assign({},spec,{data:Object.assign({},spec.data),setData(x){Object.assign(this.data,x);}});
const input = (page, field, value) => page.onInput({ currentTarget: { dataset: { field } }, detail: { value } });
const prepare = page => {
    page.onLoad();
    input(page,'body','公开正文示例');
    input(page,'publicId','demo-id');
    input(page,'contact','demo@example.com');
    page.preview();
};
const response = (code, data) => calls.at(-1).success({statusCode:code,data});
const requestPage = makePage();
prepare(requestPage);
requestPage.submit();
assert.strictEqual(calls.length, 1);
const id = calls[0].data.requestId;
assert.deepStrictEqual(Array.from(local.values()),[{requestId:id,phase:'final_pending'}]);
assert(!JSON.stringify([...local.values()]).includes('demo@example.com'));
assert(!JSON.stringify([...local.values()]).includes('公开正文示例'));
response(201,{number:5,feedbackId:'wrong'});
assert.equal(requestPage.data.number, 0);
assert.equal(store.read().receipt.requestId,id);
requestPage.onUnload();
calls[0].fail({errMsg:'network timeout'});

const reopened = makePage();
reopened.onLoad();
assert.equal(reopened.data.receiptId,id);
assert(reopened.data.issueListUrl.endsWith('/issues'));
assert.equal(calls.length,1,'reopening never resubmits or polls automatically');
prepare(reopened);
reopened.submit();
assert.equal(calls.length,1,'a pending receipt blocks new submissions');
reopened.checkReceipt();
assert.equal(calls.at(-1).method,'GET');
assert.equal(calls.at(-1).url, api.ENDPOINT+'/status/'+id);
response(404,{});
assert.equal(reopened.data.receiptId,id);
reopened.checkReceipt();
response(200,{state:'created',number:17,feedbackId:'mismatch'});
assert.equal(reopened.data.number,0);
assert.equal(store.read().receipt.requestId,id);
reopened.checkReceipt();
response(200,{state:'created',number:17,feedbackId:id});
assert.equal(reopened.data.number,17);
assert(reopened.data.issueUrl.endsWith('/issues/17'));
assert.deepStrictEqual(store.read(),{receipt:null});

const warned = makePage();
prepare(warned);
warned.submit();
const pending = warned.data.receiptId;
calls.at(-1).fail({errMsg:'unknown'});
warned.clearAfterWarning();
assert.match(modal.content,/重复/);
modal.success({confirm:false});
assert.equal(store.read().receipt.requestId,pending);
warned.clearAfterWarning();
const before = calls.length;
modal.success({confirm:true});
assert.equal(calls.length,before,'clearing is not a retry');
assert.deepStrictEqual(store.read(),{receipt:null});
assert(!warned.data.confirmation);

const attachment = makePage();
prepare(attachment);
attachment.setData({files:[{path:'/tmp/photo.png',size:8,kind:'image'}]});
attachment.submit();
assert.strictEqual(store.read().receipt,null);
calls.at(-1).fail({errMsg:'upload timeout'});
assert.match(attachment.data.status,/附件/);
assert.strictEqual(store.read().receipt,null,'attachment failure is not an ambiguous submission');

const storageFailure = makePage();
blockedStorage = true;
prepare(storageFailure);
const outbound = calls.length;
storageFailure.submit();
assert(calls.length === outbound && storageFailure.data.status.includes('本次未发送'));
blockedStorage = false;
storageFailure.submit();
const failedId = storageFailure.data.receiptId;
response(400,{error:'invalid_body'});
assert.deepStrictEqual(store.read(),{receipt:null});
assert(!storageFailure.data.confirmation && failedId);

const rejecting = makePage();
prepare(rejecting);
rejecting.submit();
const rejected = rejecting.data.receiptId;
calls.at(-1).fail({errMsg:'timeout'});
const check = makePage();
check.onLoad();
check.checkReceipt();
response(200,{state:'rejected',feedbackId:rejected});
assert(!check.data.receiptId && check.data.status.includes('没有创建'));
assert.deepStrictEqual(store.read(),{receipt:null});

console.log('PASS: minimal preflight receipt, safe restart, no automatic replay, verified check, mismatch guard, explicit clear, storage failure, attachment separation');
