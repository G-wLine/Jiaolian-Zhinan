const assert = require('assert');
const fs = require('fs');
const media = require('../utils/issue-media');
const api = require('../utils/issue-feedback');
const png = Uint8Array.from([137,80,78,71,13,10,26,10,0,0,0,0,0,0,0,0]).buffer;
const jpeg = Uint8Array.from([255,216,255,60,0,0,0,0,0,0,0,0,0,0,0,0]).buffer;
const ascii = s => Uint8Array.from(Buffer.from(s)).buffer;
const mp4 = ascii('\0\0\0\x18ftypisom\0\0\0\0');
const heic = ascii('\0\0\0\x18ftypheic\0\0\0\0');
const files = { '/tmp/photo.png': png, '/tmp/video.mp4': mp4, '/tmp/no.heic': heic,
    '/tmp/large.png': png, '/tmp/photo.jpg': jpeg };
let spec, picker, viewer, entropy = 0, aborted = 0;
const uploads = [], requests = [];
global.Page = value => { spec = value; };
const local = new Map();
global.wx = {
    getStorageSync: key => local.has(key) ? structuredClone(local.get(key)) : '',
    setStorageSync: (key,value) => local.set(key, structuredClone(value)),
    removeStorageSync: key => local.delete(key),
    getFileSystemManager: () => ({ readFile: arg => {
        assert.strictEqual(arg.position, 0);
        assert(arg.length <= 16);
        arg.success({ data: files[arg.filePath] });
    } }),
    chooseMedia: arg => { picker = arg; },
    previewMedia: arg => { viewer = arg; },
    uploadFile: arg => { uploads.push(arg); return { abort: () => aborted++ }; },
    request: arg => { requests.push(arg); },
    getRandomValues: arg => arg.success({ randomValues: new Uint8Array(16).fill(++entropy).buffer }),
    setClipboardData: () => { throw Error('not expected'); }
};
require('../pages/feedback/feedback');
const makePage = () => Object.assign({}, spec, {
    data: Object.assign({}, spec.data), setData(value) { Object.assign(this.data, value); }
});
const input = (p, field, value) => p.onInput({ currentTarget: { dataset: { field } }, detail: { value } });
const choose = (name, size, fileType) => ({ tempFilePath: '/tmp/' + name, size, fileType });
const indexAt = index => ({ currentTarget: { dataset: { index } } });
const prepare = page => { page.onLoad(); input(page, 'publicId', 'test-1'); input(page, 'body', '反馈测试'); };
const nextTick = () => new Promise(resolve => setImmediate(resolve));
const item1 = '1234567890abcdef1234567890abcdef';
const item2 = 'abcdef1234567890abcdef1234567890';

(async function () {
    const p = makePage();
    prepare(p);
    assert.strictEqual(media.identify(png), 'image');
    assert.strictEqual(media.identify(jpeg), 'image');
    assert.strictEqual(media.identify(ascii('GIF89a-----')), 'image');
    assert.strictEqual(media.identify(ascii('RIFFxxxxWEBP')), 'image');
    assert.strictEqual(media.identify(heic), '');
    assert.strictEqual(media.identify(mp4), 'video');
    p.addMedia();
    assert.deepStrictEqual(picker.mediaType, ['image','video']);
    assert.strictEqual(picker.count, 4);
    picker.success({ tempFiles: [
        choose('photo.png', media.MAX_BYTES.image, 'image'),
        choose('video.mp4', media.MAX_BYTES.video, 'video'),
        choose('no.heic', 16, 'image'),
        choose('large.png', media.MAX_BYTES.image + 1, 'image')
    ] });
    await nextTick();
    assert.strictEqual(p.data.files.length, 2);
    assert.match(p.data.status, /超过/);
    p.previewMedia(indexAt(1));
    assert.strictEqual(viewer.current, 1);
    assert.strictEqual(viewer.sources[1].type, 'video');
    assert.strictEqual(viewer.sources[1].url, '/tmp/video.mp4');
    p.removeMedia(indexAt(1));
    assert.strictEqual(p.data.files.length, 1);
    p.addMedia();
    assert.strictEqual(picker.count, 3);
    picker.success({ tempFiles: [choose('video.mp4', 16, 'video')] });
    await nextTick();
    p.preview();
    p.removeMedia(indexAt(0));
    assert.strictEqual(p.data.files.length, 2, 'final preview is immutable');
    assert.strictEqual(uploads.length, 0, 'picking and preview are local');
    assert.strictEqual(requests.length, 0);

    p.submit();
    const requestId = p._submission.requestId;
    assert.strictEqual(uploads.length, 1);
    assert.strictEqual(uploads[0].name, 'file');
    assert.strictEqual(uploads[0].url, api.ENDPOINT + '/attachments/' + requestId + '/0');
    uploads[0].success({ statusCode: 201, data: JSON.stringify({ attachmentId: item1 }) });
    assert.strictEqual(uploads.length, 2);
    assert.strictEqual(uploads[1].url, api.ENDPOINT + '/attachments/' + requestId + '/1');
    uploads[1].fail({ errMsg: 'uploadFile:fail timeout' });
    assert(p.data.retry && !p.data.busy);
    p.edit();
    assert(p.data.confirmation);
    p.submit();
    assert.strictEqual(uploads.length, 3);
    assert.strictEqual(uploads[2].url, uploads[1].url, 'retry same request/slot');
    uploads[2].success({ statusCode: 200, data: JSON.stringify({ attachmentId: item2 }) });
    assert.strictEqual(requests.length, 1);
    assert.deepStrictEqual(requests[0].data.attachments, [item1,item2]);
    assert.strictEqual(requests[0].data.requestId, requestId);
    assert(!JSON.stringify(requests[0].data).includes('/tmp/'));
    requests[0].fail({ errMsg: 'timeout' });
    p.submit();
    assert.strictEqual(uploads.length, 3, 'successful attachment uploads not repeated');
    assert.deepStrictEqual(requests[1].data, requests[0].data, 'final retry payload is identical');
    requests[1].success({ statusCode: 201, data: { number: 4, feedbackId: requestId } });
    assert.strictEqual(p.data.number, 4);
    assert.deepStrictEqual(p.data.files, []);

    const reject = makePage();
    prepare(reject);
    reject.addMedia();
    picker.success({ tempFiles: [choose('photo.jpg', 16, 'image')] });
    await nextTick();
    reject.preview();
    reject.submit();
    const blocked = uploads[3];
    blocked.success({ statusCode: 415, data: JSON.stringify({ error: 'bad format' }) });
    assert(!reject.data.busy && !reject.data.confirmation && !reject._submission);
    assert.strictEqual(requests.length, 2, 'rejected media never submits final report');
    reject.removeMedia(indexAt(0));
    reject.preview();
    reject.submit();
    assert.strictEqual(uploads.length, 4);
    assert(!('attachments' in requests[2].data), 'no attachments member for text-only feedback');
    requests[2].success({ statusCode: 201, data: { number: 5, feedbackId: requests[2].data.requestId } });

    const leave = makePage();
    prepare(leave);
    leave.addMedia();
    picker.success({ tempFiles: [choose('photo.jpg', 16, 'image')] });
    await nextTick();
    leave.preview();
    leave.submit();
    leave.onUnload();
    uploads[4].success({ statusCode: 201, data: JSON.stringify({ attachmentId: item1 }) });
    assert.strictEqual(aborted, 1);
    assert.strictEqual(requests.length, 3, 'leaving before uploads finish stops the final POST');

    const wxml = fs.readFileSync(require.resolve('../pages/feedback/feedback.wxml'), 'utf8');
    assert(wxml.includes('添加照片或 MP4 录屏') && wxml.includes('附件会公开'));
    assert.strictEqual(require('../project.config.json').setting.urlCheck, true);
    console.log('PASS: native media picker, local preview/removal, formats and limits, public consent, ordered uploads, retries, leave/reject handling; no network');
})().catch(err => { console.error(err); process.exitCode = 1; });
