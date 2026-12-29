const KEY = 'jiaolian.pendingFeedback.v1';
const PHASE = 'final_pending';
const UUID4 = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;

function read() {
    try {
        const saved = wx.getStorageSync(KEY);
        if (saved === '' || saved === null || saved === undefined) return { receipt: null };
        if (!saved || typeof saved !== 'object' || saved.phase !== PHASE ||
            typeof saved.requestId !== 'string' || !UUID4.test(saved.requestId) ||
            Object.keys(saved).length !== 2) return { error: true };
        return { receipt: { requestId: saved.requestId, phase: PHASE } };
    } catch (_) { return { error: true }; }
}

// Fail closed if persistence is unavailable; never replace another request's receipt.
function begin(requestId) {
    if (!UUID4.test(requestId)) return false;
    const before = read();
    if (before.error) return false;
    if (before.receipt) return before.receipt.requestId === requestId;
    try {
        wx.setStorageSync(KEY, { requestId, phase: PHASE });
        const after = read();
        return !!after.receipt && after.receipt.requestId === requestId;
    } catch (_) { return false; }
}

function clear(requestId) {
    const before = read();
    if (before.error || !before.receipt || before.receipt.requestId !== requestId) return false;
    try {
        wx.removeStorageSync(KEY);
        const after = read();
        return !after.error && !after.receipt;
    } catch (_) { return false; }
}

module.exports = { read, begin, clear };
