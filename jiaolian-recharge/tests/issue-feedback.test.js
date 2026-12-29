const assert = require('assert');
const fs = require('fs');
const path = require('path');
const root = path.join(__dirname, '..');
const read = route => fs.readFileSync(path.join(root, route), 'utf8');
const api = require('../utils/issue-feedback');

let nav, feedback, event, spec, requests = [], entropyCalls = 0;
const local = new Map();
global.wx = {
    getStorageSync: key => local.has(key) ? structuredClone(local.get(key)) : '',
    setStorageSync: (key,value) => local.set(key, structuredClone(value)),
    removeStorageSync: key => local.delete(key),
    navigateTo: arg => { nav = arg; },
    showToast: () => { throw Error('Unexpected toast'); },
    request: arg => { requests.push(arg); },
    getRandomValues: arg => {
        entropyCalls++;
        assert.strictEqual(arg.length, 16);
        const buffer = new Uint8Array(arg.length).fill(entropyCalls);
        arg.success({ randomValues: buffer.buffer });
    },
    setClipboardData: () => { throw Error('Feedback must not use the clipboard'); }
};
global.Page = data => { spec = data; };
require('../pages/feedback/feedback');
const makePage = () => Object.assign({}, spec, {
    data: Object.assign({}, spec.data),
    setData(v) { Object.assign(this.data,v); },
    getOpenerEventChannel() { return { on: (name, cb) => { if (name === event.name) cb(event.data); } }; }
});
const input = (page,field,value) => page.onInput({ currentTarget: { dataset: { field } }, detail: { value } });
const last = () => requests[requests.length - 1];
const sent = (statusCode, data) => last().success({statusCode, data});
const info = api.draft({ province:'浙江省', city:'金华市', app:'公开渠道', id:'1-4', note:'不可泄露', cardno:'980901234567890', logs:'AABB' },'v1');
assert(info.body.includes('浙江省 / 金华市') && info.body.includes('1-4'));
assert.strictEqual(info.source, 'recharge_channel');
assert(!/980901|AABB|不可泄露/.test(info.body));

const searchDraft = api.draft({ placeholder:true, app:'临时号段' },'v1',{
    areaName:'义乌市', payNames:'微信', catNames:'官方APP', minNames:'10元', keyword:'980901234567890', cardno:'3333333333333333'
});
assert.strictEqual(searchDraft.source,'search_results');
assert(searchDraft.body.includes('义乌市') && searchDraft.body.includes('卡号匹配') && searchDraft.body.includes('10元'));
assert(!/980901|333333|临时号段/.test(searchDraft.body));
assert(!api.draft({ id:'980901234567890' },'v1').body.includes('980901'));

api.start({ app:'公开渠道' }, 'v1');
assert.strictEqual(nav.url, '/pages/feedback/feedback');
nav.success({ eventChannel: { emit: (name, data) => { event = { name,data }; } } });
assert.strictEqual(event.name,'issueDraft');
feedback = makePage();
feedback.onLoad();
feedback.submit();
assert.strictEqual(requests.length,0);

input(feedback,'publicId','测试-01');
input(feedback,'contact','abcd@example.com');
input(feedback,'body','问题正文');
feedback.preview();
assert(feedback.data.confirmation);
assert.strictEqual(requests.length,0);
feedback.submit();
assert.strictEqual(requests.length,1);
assert.strictEqual(last().method,'POST');
assert.strictEqual(last().url,'https://jiaolian-feedback.gwline.workers.dev/v1/feedback');
assert.strictEqual(last().header['content-type'],'application/json');
const initial = {...last().data};
assert.deepStrictEqual(Object.keys(initial).sort(), ['body','contact','platform','publicId','requestId','source','title']);
assert.strictEqual(initial.platform,'wechat_mini');
assert.strictEqual(initial.source,'recharge_channel');
assert.strictEqual(initial.contact,'abcd@example.com');
assert.strictEqual(initial.publicId,'测试-01');
assert.match(initial.requestId,/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/);
feedback.submit();
assert.strictEqual(requests.length,1, 'No duplicate while pending.');
last().fail({ errMsg:'request:fail url not in domain list' });
assert(feedback.data.status.includes('域名'));
feedback.edit();
assert(feedback.data.confirmation, 'Ambiguous state cannot be edited and accidentally create another issue.');
input(feedback,'body','改动');
feedback.submit();
assert.strictEqual(requests.length,2);
assert.deepStrictEqual(last().data,initial);
assert.strictEqual(entropyCalls,1);
sent(201,{number:27,feedbackId:'different-id'});
assert(feedback.data.retry, 'Mismatched response is not success.');
feedback.submit();
assert.deepStrictEqual(last().data,initial);
sent(201,{number:27,feedbackId:initial.requestId});
assert.strictEqual(feedback.data.number,27);
assert(feedback.data.issueUrl.endsWith('/issues/27'));
assert(!feedback._submission && feedback.data.contact === '' && feedback.data.body === '');

api.start(null, 'v2', {province:'浙江省'});
nav.success({eventChannel:{emit: (name,data)=>{ event={name,data}; }}});
const missing = makePage();
missing.onLoad();
input(missing,'publicId','demo');
input(missing,'contact','secret@example.com');
input(missing,'body','公开文本 secret@example.com');
missing.preview();
assert(!missing.data.confirmation && missing.data.status.includes('公开'));
input(missing,'body','补充渠道详情');
missing.preview();
missing.submit();
assert.strictEqual(last().data.source,'search_results');
sent(400,{ error:'invalid_body' });
assert(!missing.data.confirmation && !missing._submission && missing.data.body.includes('渠道详情'));

const wxml = read('pages/feedback/feedback.wxml');
assert(!wxml.includes('复制') && !wxml.includes('web-view'));
assert(!wxml.includes('{{contact}}') || wxml.includes('value="{{contact}}"'));
assert(!wxml.includes('{{contact}}</text>'));
const routes = JSON.parse(read('app.json')).pages;
assert(routes.includes('pages/feedback/feedback') && !routes.some(r=>r.includes('feedback-web')));
assert.strictEqual(JSON.parse(read('project.config.json')).setting.urlCheck, true);
for (const key of ['result','detail']) {
    const entry = read('pages/'+key+'/'+key+'.wxml');
    assert(!entry.includes('open-type="feedback"') && entry.includes('bindtap="openFeedback"'));
}
console.log('OK: preview/consent, platform/source, privacy, fixed URL, duplicate prevention, retry, explicit rejection, no clipboard; offline mock only');
