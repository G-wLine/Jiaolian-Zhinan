const issueFeedback = require('../../utils/issue-feedback');
const selection = require('../../utils/selection');
const search = require('../../utils/search.js');
const cloudData = require('../../utils/cloud-data.js');
// 微信小程序跳转链接（按渠道 id，逐步录入；无链接时回退为复制名称）
const miniLinks = require('../../data/mini-links.js');
// 支付宝和云闪付小程序的外部链接
const platformLinks = require('../../data/platform-links.js');

// 规范化 app 名为 platformLinks 的 key：去平台前缀、去换行、合并空格；保留 -功能 后缀
function platformAppKey(app) {
    return String(app || '').replace(/\s*\n\s*/g, '').replace(/^\s*(微信|支付宝|云闪付)\s*[|/]\s*/, '').trim();
}

// 微信和支付宝存在同名入口，复制名称时也要按平台区分。
function externalLink(c) {
    const link = platformLinks[platformAppKey(c.app)] || '';
    if (c.category === '支付宝小程序' && /^(alipays:|https:\/\/ur\.alipay\.com\/)/.test(link)) return link;
    if (c.category === '云闪付小程序' && link.startsWith('upwallet:')) return link;
    return '';
}

// 支付方式 key → 图标
const PAY_LOGO = {
    digital: '/images/pay/pay-digital.png',
    union: '/images/pay/pay-union.png',
    alipay: '/images/pay/pay-alipay.png',
    wechat: '/images/pay/pay-wechat.png',
    other: '/images/pay/pay-other.png',
};

// 渠道分类 → 图标（小程序沿用本体图标）
const CAT_LOGO = {
    '官方APP': '/images/logo-about.png',
    '其他APP': '/images/pay/pay-other.png',
    '云闪付': '/images/pay/pay-union.png',
    '云闪付小程序': '/images/pay/pay-union.png',
    '支付宝': '/images/pay/pay-alipay.png',
    '微信': '/images/pay/pay-wechat.png',
    '支付宝小程序': '/images/pay/pay-alipay.png',
    '微信小程序': '/images/pay/pay-wechat.png',
};

Page({
    openFeedback: function () {
        issueFeedback.start(this.data.channel, this.data.version);
    },

    data: {
        channel: null,
        catLogo: '',
        isWechatMini: false,
        copyText: '一键复制入口名称',
        renewText: '',
        version: '',
    },

    onLoad: function (options) {
        const page = this;
        cloudData.ensureLoaded().then(function () {
            const passed = selection.takeDetail();
            const id = decodeURIComponent(options.id || '');
            const c = passed && String(passed.id) === id ? passed : search.getChannelById(id);
            let renewText = '—';
            let catLogo = '';
            let isWechatMini = false;
            let copyText = '一键复制入口名称';
            if (c) {
                isWechatMini = c.category === '微信小程序' && !!miniLinks[String(c.app || '').replace(/^微信\s*[|/]/, '').trim()] && !!wx.navigateToMiniProgram;
                if (c.category === '微信小程序') copyText = '复制名称，去微信搜索';
                // 有直达 scheme 的入口复制链接到浏览器打开；无链接回退复制名称去搜索
                if (c.category === '支付宝小程序' || c.category === '云闪付小程序') {
                    const platform = c.category.replace('小程序','');
                    copyText = !externalLink(c) ? '复制名称，去' + platform + '搜索'
                        : typeof wx.openURL === 'function' ? '打开' + c.category : '复制链接，去浏览器打开';
                }
                else if (c.category === '官方APP' || c.category === '其他APP') copyText = '一键复制入口名称';
                // 给支付方式标签附加图标
                (c.payTags || []).forEach(function (t) {
                    t.logo = PAY_LOGO[t.key] || PAY_LOGO.other;
                });
                catLogo = CAT_LOGO[c.category] || PAY_LOGO.other;
            }
            if (c) {
                const r = c.renew;
                if (r === '〇') renewText = '续期情况见备注 (〇)';
                else if (r === '×') renewText = '不可续期 (×)';
                else if (r) renewText = r;
            }
            page.setData({
                channel: c,
                isRmb: !!c && /^\d+(?:\.\d+)?$/.test(c.min),
                catLogo: catLogo,
                isWechatMini: isWechatMini,
                copyText: copyText,
                renewText: renewText,
                version: search.getStats().version,
            });
            if (c) {
                wx.setNavigationBarTitle({ title: c.city || c.province || '渠道详情' });
            }
        });
    },

    // 微信小程序入口：有链接则一键跳转，未录入链接则复制名称引导搜索
    onJumpWechatMini: function () {
        const c = this.data.channel;
        if (!c || c.placeholder || c.closed) return;
        const that = this;
        // 对齐APP：跳转前弹窗确认（照搬APP文案）
        wx.showModal({
            title: '跳转微信小程序',
            content: '将打开「' + String(c.app || '').replace(/^微信\s*[|/]\s*/, '').trim() + '」相关的微信小程序，是否继续？',
            confirmText: '确定', cancelText: '取消',
            success: function (r) { if (r.confirm) that._doJumpWechatMini(c); }
        });
    },

    _doJumpWechatMini: function (c) {
        // 按小程序名称查链接（同名多渠道共用一条），兼容「微信|」「微信 | 」「微信/」
        const appName = String(c.app || '').replace(/^微信\s*[|/]/, '').trim();
        const link = miniLinks[appName];
        if (link && wx.navigateToMiniProgram) {
            // 以 wx 开头的是 appid，其余按 shortLink 处理
            const params = /^wx[0-9a-f]{16}$/.test(link)
                ? { appId: link, envVersion: 'release' }
                : { shortLink: link, envVersion: 'release' };
            const fallback = () => wx.setClipboardData({
                data: link.startsWith('#小程序://') ? link : appName.split('-')[0],
                success: () => wx.showToast({ icon: 'none', title: '已复制，请到微信搜索' }),
            });
            params.fail = fallback;
            try { wx.navigateToMiniProgram(params); } catch (_) { fallback(); }
            return;
        }
        const name = appName.replace(/-NFC充值$/, '').trim();
        wx.setClipboardData({
            data: name || c.app,
            success: function () {
                wx.showToast({ icon: 'none', title: '已复制，请在微信顶部搜索框粘贴搜索' });
            },
        });
    },

    // 非微信小程序：一键复制入口名称，便于前往对应 App / 平台搜索
    onCopyApp: function () {
        const c = this.data.channel;
        if (!c || c.placeholder || c.closed) return;
        const that = this;
        // 对齐APP：复制/跳转前弹窗确认（照搬APP文案）
        wx.showModal({
            title: that.data.copyText,
            content: String(c.app || '').replace(/\n/g, ' ') + '，是否继续？',
            confirmText: '确定', cancelText: '取消',
            success: function (r) { if (r.confirm) that._doCopyApp(c); }
        });
    },

    _doCopyApp: function (c) {
        const cat = c.category;
        const scheme = externalLink(c);

        if (scheme) {
            const copy = () => this._copyScheme(scheme, cat);
            if (typeof wx.openURL !== 'function') return copy();
            try { wx.openURL({url:scheme, fail:copy}); }
            catch (_) { copy(); }
            return;
        }

        // 无 scheme：回退复制名称去对应平台搜索
        let name = String(c.app || '').trim();
        const miniPrefix = name.match(/^\s*(微信|支付宝|云闪付)\s*\|\s*/);
        if (miniPrefix) {
            name = name.slice(miniPrefix[0].length);
        } else {
            const bar = name.indexOf('|');
            if (bar >= 0) name = name.slice(0, bar);
        }
        const dash = name.indexOf('-');
        if (dash >= 0) name = name.slice(0, dash);
        name = name.trim();
        const tip = cat === '支付宝小程序' ? '名称已复制，请到支付宝搜索'
            : cat === '云闪付小程序' ? '名称已复制，请到云闪付搜索'
            : '入口名称已复制';
        wx.setClipboardData({
            data: name || c.app,
            success: function () { wx.showToast({ icon: 'none', title: tip }); },
        });
    },

    // 复制直达 scheme 到剪贴板，提示到浏览器打开
    _copyScheme: function (scheme, cat) {
        wx.setClipboardData({
            data: scheme,
            success: function () {
                const tip = cat === '支付宝小程序' ? '链接已复制，请用浏览器打开支付宝'
                    : cat === '云闪付小程序' ? '链接已复制，请用浏览器打开云闪付'
                    : '链接已复制，请用浏览器打开';
                wx.showToast({ icon: 'none', title: tip });
            },
        });
    },

    goBack: function () {
        wx.navigateBack();
    },

    onShareAppMessage: function () {
        const c = this.data.channel;
        return {
            title: c ? (c.city + ' · ' + c.app + ' 充值入口') : '交联指南',
            path: '/pages/index/index',
        };
    },
});
