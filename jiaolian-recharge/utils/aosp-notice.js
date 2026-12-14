// 非AOSP设备提示：不再自动弹出（避免每次版本更新重复弹出）
// 适配说明仍保留在关于页/功能介绍页的「AOSP适用，截至2026年11月」
const AUTO_SHOW = false;
const KEY = 'aospNoticeDismissed';

function shouldShow() {
    if (!AUTO_SHOW) return false;
    try { return wx.getStorageSync(KEY) !== true; } catch (e) { return true; }
}

function dismiss() {
    try { wx.setStorageSync(KEY, true); } catch (e) {}
}

function undismiss() {
    try { wx.setStorageSync(KEY, false); } catch (e) {}
}

// 是否AOSP（安卓）设备：只有 platform==='android' 算 AOSP
// platform 合法值：ios/android/ohos/ohos_pc/windows/mac/devtools
function isAosp() {
    try {
        const p = String((wx.getSystemInfoSync().platform || '')).toLowerCase();
        return p === 'android';
    } catch (e) { return false; }
}

module.exports = { KEY: KEY, shouldShow: shouldShow, dismiss: dismiss, undismiss: undismiss, isAosp: isAosp };
