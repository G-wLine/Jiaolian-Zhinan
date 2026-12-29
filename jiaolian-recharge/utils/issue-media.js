const { ENDPOINT } = require('./issue-feedback');
const MAX_FILES = 4;
const MAX_BYTES = { image: 8 * 1024 * 1024, video: 20 * 1024 * 1024 };

function identify(buffer) {
    const data = new Uint8Array(buffer);
    const magic = (offset, bytes) => bytes.every((b, i) => data[offset + i] === b);
    const chars = (offset, count) => Array.from(data.subarray(offset, offset + count), b => String.fromCharCode(b)).join('');
    if (magic(0, [255, 216, 255]) || magic(0, [137, 80, 78, 71, 13, 10, 26, 10]) ||
        ['GIF87a', 'GIF89a'].includes(chars(0, 6)) ||
        (chars(0, 4) === 'RIFF' && chars(8, 4) === 'WEBP')) return 'image';
    if (chars(4, 4) === 'ftyp' && /^(?:isom|iso[2-9]|mp4[12]|avc1|dash|M4V |MSNV|cmfc|mp71)$/.test(chars(8, 4))) return 'video';
    return '';
}

function inspect(file) {
    const path = file && file.tempFilePath;
    const size = file && file.size;
    if (typeof path !== 'string' || !path || !Number.isSafeInteger(size) || size <= 0 ||
        size > MAX_BYTES.video || (file.fileType === 'image' && size > MAX_BYTES.image)) return Promise.resolve(null);
    return new Promise(resolve => {
        try {
            wx.getFileSystemManager().readFile({
                filePath: path, position: 0, length: Math.min(16, size),
                success: ({ data }) => {
                    const kind = data instanceof ArrayBuffer ? identify(data) : '';
                    resolve(kind && size <= MAX_BYTES[kind] ? { path, size, kind } : null);
                },
                fail: () => resolve(null)
            });
        } catch (_) { resolve(null); }
    });
}

function upload(requestId, slot, file, handlers) {
    return wx.uploadFile({
        url: ENDPOINT + '/attachments/' + requestId + '/' + slot,
        filePath: file.path, name: 'file', timeout: 60000,
        success: response => {
            let body;
            try { body = JSON.parse(response.data); } catch (_) { body = null; }
            if ([200, 201].includes(response.statusCode) && body &&
                typeof body.attachmentId === 'string' && /^[0-9a-f]{32}$/.test(body.attachmentId)) {
                handlers.done(body.attachmentId);
            } else if ([400, 413, 415, 422].includes(response.statusCode)) {
                handlers.reject();
            } else {
                handlers.retry('附件上传结果未确认。');
            }
        },
        fail: error => handlers.retry(/domain|域名/i.test(String(error && error.errMsg || ''))
            ? '微信未允许该反馈服务的上传域名。' : '附件上传失败或尚未确认。')
    });
}

module.exports = { MAX_FILES, MAX_BYTES, identify, inspect, upload };
