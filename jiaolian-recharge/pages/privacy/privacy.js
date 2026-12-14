const search = require('../../utils/search.js');
const privacy = require('../../utils/privacy.js');

Page({
    data: {
        privacyAgreed: false,
        privacyVer: privacy.CONTENT_VERSION,
        stats: {},
    },

    onLoad: function () {
        const page = this;
        const agreed = privacy.isAgreed(search.getStats().appVersion);
        page.setData({ privacyAgreed: agreed, stats: search.getStats() });
    },

    // 撤销同意：清除本地版本标记（下次进入首页重新弹窗），确认后退出小程序
    onRevokePrivacy: function () {
        const page = this;
        wx.showModal({
            title: '撤销同意',
            content: '撤销后，下次进入首页将重新显示隐私政策。是否继续？',
            success: function (res) {
                if (!res.confirm) return;
                privacy.revoke();
                page.setData({ privacyAgreed: false });
                if (wx.exitMiniProgram) {
                    wx.exitMiniProgram({
                        fail: function () {
                            wx.showToast({ icon: 'none', title: '已撤销，请手动关闭小程序' });
                        },
                    });
                } else {
                    wx.showToast({ icon: 'none', title: '已撤销，请手动关闭小程序' });
                }
            },
        });
    },
});
