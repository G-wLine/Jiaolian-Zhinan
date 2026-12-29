// 隐私政策同意状态：按「隐私政策内容版本」绑定，不随小程序版本号变化。
// 只有隐私政策内容实际更新时，才手动改 CONTENT_VERSION 触发重新同意弹窗。
const KEY = 'privacyAgreedVersion';
const CONTENT_VERSION = '20261228-feedback-1';

function isAgreed() {
    try { return wx.getStorageSync(KEY) === CONTENT_VERSION; } catch (e) { return false; }
}

function agree() {
    try { wx.setStorageSync(KEY, CONTENT_VERSION); } catch (e) {}
}

function revoke() {
    try { wx.removeStorageSync(KEY); } catch (e) {}
}

module.exports = { KEY: KEY, CONTENT_VERSION: CONTENT_VERSION, isAgreed: isAgreed, agree: agree, revoke: revoke };
