const ENDPOINT = 'https://jiaolian-feedback.gwline.workers.dev/v1/feedback';
const ISSUE_PREFIX = 'https://cnb.cool/G-wLine/Jiaolian-Zhinan/-/issues/';
const PLATFORM = 'wechat_mini';

function oneLine(value) {
    return String(value == null ? '' : value).replace(/[\r\n]+/g, ' ').trim().slice(0, 180);
}

function draft(channel, version, searchState) {
    channel = channel && !channel.placeholder ? channel : null;
    const source = channel ? 'recharge_channel' : 'search_results';
    const title = channel ? '充值渠道信息有误' : '补充充值渠道';
    const info = [];
    try {
        const release = wx.getAccountInfoSync().miniProgram.version;
        if (release) info.push('- 小程序版本：' + oneLine(release));
    } catch (_) { /* 未提供版本时不把基础库或数据版本当作应用版本。 */ }
    const context = channel || searchState || {};
    const region = [...new Set([oneLine(context.province), oneLine(channel ? context.city : context.areaName || context.area)].filter(Boolean))].join(' / ');
    if (region) info.push('- 地区：' + region);
    if (channel) {
        if (channel.app) info.push('- 充值入口：' + oneLine(channel.app));
        if (/^\d{1,8}(?:-\d{1,8})?$/.test(String(channel.id))) info.push('- 渠道 ID：' + channel.id);
    } else {
        // User-entered keyword and NFC/card-number data never prefill a public report.
        if (context.cardno || context.cardnoLabel) info.push('- 查询方式：卡号匹配（不含号码）');
        else if (context.keyword) info.push('- 查询方式：关键词搜索（不含输入内容）');
        for (const [key, label] of [['payNames', '支付方式'], ['catNames', '渠道分类'], ['minNames', '起充金额']]) {
            if (context[key]) info.push('- ' + label + '：' + oneLine(context[key]));
        }
    }
    const body = ['### 实际情况', '', '- 是否有替代办法：', '', '### 预期结果', '',
        '### 环境', '- 平台：微信小程序', '- 数据版本：' + (oneLine(version) || '未知')].concat(info).join('\n');
    return { title, body, source };
}

function start(channel, version, searchState) {
    const payload = draft(channel, version, searchState);
    wx.navigateTo({
        url: '/pages/feedback/feedback',
        success: function (result) {
            if (result.eventChannel) result.eventChannel.emit('issueDraft', payload);
        },
        fail: function () { wx.showToast({ title: '未能打开反馈页，请重试', icon: 'none' }); }
    });
}

function validate(title, body, publicId, contact, contactPlatform = '') {
    const control = /[\p{Cc}\p{Cf}\p{Cs}]/u;
    if (!title || [...title].length > 120 || control.test(title)) return '请输入 1～120 字的单行标题';
    if (!body || [...body].length > 24000 || control.test(body.replace(/[\r\n\t]/g, ''))) return '请输入 1～24000 字的反馈内容';
    if (!/^[\p{L}\p{Nd}_.-]{1,40}$/u.test(publicId)) return '公开 ID 须为 1～40 位字母、数字或 _.-';
    return validateContact(title,body,publicId,contact,contactPlatform);
}
function validateContact(title,body,publicId,contact,contactPlatform) {
    const control = /[\p{Cc}\p{Cf}\p{Cs}]/u;
    if ([...contactPlatform].length > 40 || control.test(contactPlatform)) return '联系方式平台须为单行且不超过 40 字';
    if (contactPlatform && !contact) return '已填平台，请填写账号或清空平台';
    const name=contactPlatform.normalize("NFKC").toLowerCase();
    if (["qq","qq号"].includes(name) && !/^[1-9][0-9]{4,11}$/.test(contact)) return '请输入有效的 QQ 号';
    if (["手机号","手机","电话","mobile","phone"].includes(name)) {
        const compact=contact.replace(/[ -]/g,"");
        if (!/^(?:1[3-9][0-9]{9}|\+[1-9][0-9]{6,14})$/.test(compact)) return '请输入有效的手机号（国际号码请带 + 区号）';
    }
    if (["邮箱","电子邮箱","email","e-mail"].includes(name) &&
        !/^[^\s@<>]+@[A-Za-z0-9](?:[A-Za-z0-9.-]*[A-Za-z0-9])?\.[A-Za-z]{2,63}$/.test(contact)) return '请输入有效的邮箱地址';
    if ([...contact].length > 200 || control.test(contact)) return '联系方式须为单行且不超过 200 字';
    const fold = value => value.normalize('NFKC').toLowerCase().replace(/[^\p{L}\p{Nd}]/gu, '');
    if (contact && [title, body, publicId].some(value => value.toLowerCase().includes(contact.toLowerCase()) ||
        (fold(contact) && fold(value).includes(fold(contact))))) return '联系方式出现在公开内容中，请从公开内容移除';
    return '';
}

function makeRequestId(done, fail) {
    if (typeof wx.getRandomValues !== 'function') return fail();
    try {
        wx.getRandomValues({
            length: 16,
            success: ({ randomValues }) => {
                if (!(randomValues instanceof ArrayBuffer) || randomValues.byteLength !== 16) return fail();
                const bytes = new Uint8Array(randomValues);
                bytes[6] = (bytes[6] & 15) | 64;
                bytes[8] = (bytes[8] & 63) | 128;
                const hex = Array.from(bytes, value => value.toString(16).padStart(2, '0')).join('');
                done([hex.slice(0, 8), hex.slice(8, 12), hex.slice(12, 16), hex.slice(16, 20), hex.slice(20)].join('-'));
            },
            fail
        });
    } catch (_) { fail(); }
}

module.exports = { ENDPOINT, ISSUE_PREFIX, PLATFORM, draft, start, validate, makeRequestId };
