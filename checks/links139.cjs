const assert = require('node:assert/strict');
const assets = '../jiaolian-android/app/src/main/assets/';
const wechat = require(assets+'mini-links.json');
const alipay = require(assets+'alipay-links.json');
const union = require(assets+'uni-links.json');
const external = require('../jiaolian-recharge/data/platform-links.js');
const channels = Object.values(require(assets+'rules.json').meta);

module.exports = function verifyLinks() {
    assert.deepEqual(external, {...alipay, ...union});
    const platforms = [
        ['微信小程序', wechat, 61, /^(wx[0-9a-f]{16}|#小程序:\/\/\S+\/\S+)$/],
        ['支付宝小程序', alipay, 34, /^alipays:\/\/platformapi\/startapp\?appId=\d+(&\S+)?$/],
        ['云闪付小程序', union, 2, /^upwallet:\/\/applet\?encryptAppId=[0-9a-f]+$/i],
    ];
    const prevWx = global.wx, prevPage = global.Page;
    const path = require.resolve('../jiaolian-recharge/pages/detail/detail.js');
    let page;
    try {
        global.Page = p => { page = p; };
        delete require.cache[path];
        require(path);
        for (const [category, links, count, format] of platforms) {
            const keys = new Set();
            const prefix = category === '微信小程序' ? /^\s*微信\s*[|/]\s*/ : new RegExp('^\\s*'+category.slice(0,-3)+'\\s*\\|\\s*');
            for (const c of channels.filter(c=>c.category===category)) {
                const name = c.app.replace(prefix,'').trim();
                keys.add(name);
                const expected = links[name];
                assert.match(expected, format, name);
                let target, copied;
                global.wx = {
                    navigateToMiniProgram: p => { target = p.appId || p.shortLink; },
                    openURL: p => { target = p.url; },
                    setClipboardData: p => { copied = p.data; },
                };
                if (category === '微信小程序') {
                    page._doJumpWechatMini(c);
                    delete global.wx.navigateToMiniProgram;
                    page._doCopyApp(c);
                    assert.equal(copied, name.split('-')[0].trim(), name);
                }
                else {
                    page._doCopyApp(c);
                    delete global.wx.openURL;
                    page._doCopyApp(c);
                    assert.equal(copied, expected, name);
                }
                assert.equal(target, expected, name);
            }
            assert.equal(keys.size, count, category);
            assert.deepEqual(new Set(Object.keys(links)), keys);
        }
    } finally {
        global.wx = prevWx;
        global.Page = prevPage;
        delete require.cache[path];
    }
    console.log('PASS 139 platform links, WeChat 61, Alipay 34, UnionPay 2');
};
