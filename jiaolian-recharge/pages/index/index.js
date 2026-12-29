const {regionFromCityTitle}=require('../../utils/city-union');
const {lingnanTitle:lingnanCityTitle,macauNumberUi}=require('../../utils/local-wallets');
const search = require('../../utils/search.js');
const areaUtil = require('../../utils/area.js');
const cloudData = require('../../utils/cloud-data.js');
const selection = require('../../utils/selection.js');
const history = require('../../utils/history.js');
const nfc = require('../../utils/nfc.js');
const readLog = require('../../utils/read-log.js');
const cardMakers = require('../../utils/card-manufacturers.js');
const {shanghaiDebitFace}=require('../../utils/cu-face-number.js');
const {numberUi:cuNumberUi}=require('../../utils/city-union.js');
const wallets = require('../../utils/wallets.js');
const transitName=require('../../utils/transit-name.js');
const transitCodes=require('../../utils/transit-codes.js');
// APDU状态字含义（读不到时显示状态字+含义）
const SW_DESC = {
    '6A82': '文件未找到', '6A86': '参数错误', '6A80': '数据错误',
    '6A88': '数据未找到', '6A81': '功能不支持', '6985': '条件不满足',
    '6700': '长度错误', '6D00': '指令不支持', '6E00': '类不支持', 'ERR': '读取失败'
};
function swText(v) {
    if (!v) return '';
    const d = SW_DESC[String(v).toUpperCase()];
    return d ? v + '(' + d + ')' : v;
}
// 卡种类型映射(JT/T 978.2-2023 表A.1)
const CARD_TYPES = { '01': '普通卡', '02': '学生卡', '03': '老人卡', '04': '爱心卡', '05': '军人卡', '96': '巡检卡' };
function cardTypeText(v) {
    if (!v) return '';
    if (v.length !== 2) return swText(v);
    if (CARD_TYPES[v]) return v + '(' + CARD_TYPES[v] + ')';
    const n = parseInt(v, 16);
    if (n >= 0x97 && n <= 0xC8) return v + '(自定义)';
    return v + '(未知卡)';
}
function interchangeText(v) {
    if (!v) return '';
    if (v === '0001') return '0001(互通卡)';
    if (v === '0000') return '0000(非互通卡)';
    return v;
}
function cardStatusText(v) {
    if (!v) return '';
    if (v === '00') return '00(未启用)';
    if (v === '01') return '01(已启用)';
    return v;
}
const privacy = require('../../utils/privacy.js');
const aospNotice = require('../../utils/aosp-notice.js');
const signals = require('../../utils/card-signals.js');

// 起充金额自适配换行：顺序为 ≤20元 → >20元人民币 → 外币（与结果页一致）
function buildMinGroups(tiers) {
    // 自适配换行：显示顺序与结果页一致（无+≤20元 → 大数字 → 外币）
    return search.sortMinTiers(tiers).map(function (t) {
        return { key: t.key, label: t.label, selected: !!t.selected };
    });
}

// 渠道分类卡片（图标 + 名称，小程序作为本体右半列竖排文字）
// key 与 search.CATEGORIES 一致，用于多选筛选
function buildCatCards() {
    return [
        { key: '官方APP', label: '官方APP', mainText: '官方', mainEn: 'APP', logo: '', selected: false, mini: { key: '其他APP', label: '其他APP', miniText: '其他', miniEn: 'APP', cls: 'cat-mini-other', selected: false } },
        { key: '云闪付', label: '云闪付', logo: '/images/pay/pay-union.png', selected: false, mini: { key: '云闪付小程序', label: '小程序', cls: 'cat-mini-union', selected: false } },
        { key: '支付宝', label: '支付宝', logo: '/images/pay/pay-alipay.png', selected: false, mini: { key: '支付宝小程序', label: '小程序', cls: 'cat-mini-alipay', selected: false } },
        { key: '微信', label: '微信', logo: '/images/pay/pay-wechat.png', selected: false, mini: { key: '微信小程序', label: '小程序', cls: 'cat-mini-wechat', selected: false } },
    ];
}

function catSource() {
    return search.CATEGORIES.map(function (name) { return { key: name, label: name, selected: false }; });
}

Page({
    data: {
        keyword: '',
        stats: {},
        areaIndex: [0, 0, 0],
        areaColumns: areaUtil.columns([0, 0, 0]),
        areaLabel: '全国',
        payMethods: search.PAY_METHODS.map(function (m) {
            return { key: m.key, label: m.label, name: m.name, shortName: m.name.replace('/云闪付', ''), cls: m.cls, logo: m.logo };
        }),
        minGroups: buildMinGroups(search.MIN_TIERS),
        selectedMins: [],
        catCards: buildCatCards(),
        selectedCats: [],
        searchHistory: history.get(),
        showHistory: false,    // 聚焦搜索框时才显示历史
        showMenu: false,        // 右上角下拉菜单
        nfcState: 'idle',      // idle | scanning | found | error
        nfcUid: '',
        nfcMatches: [], nfcUsable: 0, nfcPage:'', nfcLinks:[], nfcBalance:'',
        nfcError: '',
        nfcCardNo: '',         // 读出的交通卡卡号
        nfcIssueDate: '',      // 签发日期
        nfcExpiryDate: '',     // 有效期至
        nfcInputNo: '',        // 手动输入的号段
        nfcExpired: false,      // 有效期是否早于当前日期
        nfcDialogTop:0, nfcDialogScale:1, nfcMeasuringExpanded:false, nfcShowMore:false, nfcIssuerCode:'', nfcProvinceCode:'', nfcCityCode:'',
        nfcCardName: '',        // 匹配到的卡名（省份+城市）
        nfcIos: false,
        nfcCanRetry: true,
        nfcReport: '', nfcTestResult: '', nfcTesting: false,
        nfcRemark: '',          // 读卡成功页应用类型备注(逗号前)
        nfcRemarkExtra: '',     // 第5类备注逗号后部分(换行显示)
        nfcRemarkIsFallback: false, // 是否第5类备注(决定竖排布局)
        nfcOtherApps: '',       // 读卡成功页：其他应用（除交通部外所有应用）
        nfcAlgorithm: '',       // 读卡成功页：密钥版本（00(国际)/01(国密)/02(双算法)）
        nfcAlgMark: '',         // 读卡成功页：算法标识（原始2位hex）
        nfcECash: '',           // 读卡成功页：电子现金（有/无）
        nfcCardType: '',        // 卡种类型(DF11字节20)
        nfcCardStatus: '',      // 卡状态字(DF11字节21)
        nfcInterchange: '',     // 互通卡种(DF11字节30-31)
        nfcNoUnionRemark: '',   // 无交联时的失败提示
        devMode: false,         // 开发者模式：搜索框输入978后点NFC才显示APDU按钮
        probeVisible: false,    // APDU调试窗是否展开（对齐APP：点击才显示）
        nfcProbe: [],           // 读卡调试日志，含系统行
        nfcApduCount: 0,        // 不含系统提示和归类信息
        nfcProbeSummary: '',    // 调试窗统计信息（pseAids与命中应用）
        nfcProgress: 0,         // 读卡进度百分比（按探测项推进）
        nfcProgressStyle: 'background: conic-gradient(#1a73e8 0%, #e8f0fe 0%)',
        privacyVer: privacy.CONTENT_VERSION, // 隐私政策明文版本号
        showPrivacy: false,     // 首次进入显示隐私政策弹窗
        privacyCountdown: 10,   // 隐私政策同意倒计时（秒），结束后才能同意
        showDuck: false,        // 彩蛋：烤鸭飞上天动画
        showAospNotice: false,  // 非AOSP设备提示弹窗
        aospNoRemind: false,    // 提示弹窗「不再提示」勾选状态
    },

    stopFareTap(){},
    openFares(){this.setData({fareOpen:true,showPassRaw:false});},
    closeFares(){this.setData({fareOpen:false});},
    togglePassRaw(){this.setData({showPassRaw:!this.data.showPassRaw});},
    fareFeedback(e){
        const title=e.currentTarget.dataset.title||'优惠信息';
        const api=require('../../utils/issue-feedback');
        const draft=api.draft(null,this.data.stats.version);
        draft.source='fare_info';
        draft.title='优惠信息反馈';
        draft.body='### 反馈范围\n'+title+'\n\n'+draft.body;
        wx.navigateTo({url:'/pages/feedback/feedback',success:r=>r.eventChannel.emit('issueDraft',draft)});
    },
    showTripRecords(){if(this.data.nfcTrips?.length)this.setData({tripOpen:true});},
    closeTripRecords(){this.setData({tripOpen:false});},
    onWithdrawnInfo(){ wx.showModal({title:'已退网',content:'请注意长春城联已退网',showCancel:false}); },
    onLoad: function () {
        const page = this;
        // 隐私政策按内容版本绑定：只有政策内容更新才重新同意(见 utils/privacy.js CONTENT_VERSION)
        const agreed = privacy.isAgreed();
        page.setData({ showPrivacy: !agreed, privacyCountdown: 10 });
        if (!agreed) {
            page._privacyTimer = setInterval(function () {
                const left = page.data.privacyCountdown - 1;
                if (left <= 0) {
                    clearInterval(page._privacyTimer);
                    page._privacyTimer = null;
                    page.setData({ privacyCountdown: 0 });
                } else {
                    page.setData({ privacyCountdown: left });
                }
            }, 1000);
        }
        page.setData({ stats: search.getStats() });
        // 非AOSP设备提示：隐私弹窗优先，隐私已同意时才显示AOSP提示（两弹窗不叠加）
        if (agreed) page.maybeShowAospNotice();
        cloudData.ensureLoaded().then(function () {
            page.setData({
                stats: search.getStats(),
                minGroups: buildMinGroups(search.getMinTiers()),
                selectedMins: [],
                catCards: buildCatCards(),
                selectedCats: [],
            });
        });
    },

    // 非AOSP设备提示：非安卓且未勾选「不再提示」时才弹（隐私弹窗关闭后调用）
    maybeShowAospNotice: function () {
        if (!aospNotice.isAosp() && aospNotice.shouldShow()) {
            this.setData({ showAospNotice: true });
        }
    },

    // 非AOSP提示：点弹窗内部不关闭
    onAospPanelTap: function () {},

    // 非AOSP提示：勾选「不再提示」状态切换
    onAospNoRemindTap: function () {
        const next = !this.data.aospNoRemind;
        this.setData({ aospNoRemind: next });
        if (next) aospNotice.dismiss();
        else aospNotice.undismiss();
    },

    // 关闭非AOSP提示：勾选则本地记住不再弹
    onAospNoticeClose: function () {
        this.setData({ showAospNotice: false });
    },

    // 同意隐私政策：倒计时结束后才可点，本地记住并关闭弹窗
    onPrivacyAgree: function () {
        if (this.data.privacyCountdown > 0) return;
        if (this._privacyTimer) { clearInterval(this._privacyTimer); this._privacyTimer = null; }
        privacy.agree();
        this.setData({ showPrivacy: false });
        // 隐私弹窗关闭后，再显示非AOSP提示（不叠加）
        this.maybeShowAospNotice();
    },

    // 不同意并退出：退出小程序（基础库 2.3.0+，低版本回退为提示）
    onPrivacyExit: function () {
        if (this._privacyTimer) { clearInterval(this._privacyTimer); this._privacyTimer = null; }
        if (wx.exitMiniProgram) {
            wx.exitMiniProgram({
                fail: function () {
                    wx.showModal({ title: '提示', content: '当前环境无法退出，请手动关闭小程序。', showCancel: false });
                },
            });
        } else {
            wx.showModal({ title: '提示', content: '请手动关闭小程序。', showCancel: false });
        }
    },

    // 隐私弹窗：点击遮罩/面板空白处不做处理，必须明确点按钮
    onPrivacyMaskTap: function () {},
    onPrivacyPanelTap: function () {},

    // 对齐APP：点击展开/收起APDU调试窗
    onToggleProbe: function () {
        if (this.data.devMode && this.data.nfcProbe.length) this.setData({ probeVisible: !this.data.probeVisible });
    },

    nfcLogText: function () {
        const rows=this.data.nfcProbe || [];
        return rows.length ? readLog.clipboard(rows,this.data.nfcProbeSummary || readLog.summary(rows)) : '';
    },

    onCopyProbe: function () {
        const text=this.nfcLogText();
        if (!text) return;
        wx.setClipboardData({
            data: text,
            success: function () { wx.showToast({ icon: 'none', title: 'APDU 记录已复制' }); },
        });
    },

    onShareProbe: function () {
        const text=this.nfcLogText();
        if(!text || this._sharingProbe) return;
        const shareFailure=()=>wx.showToast({icon:'none',title:'无法分享，请先复制日志'});
        if(typeof wx.shareFileMessage!=='function' || typeof wx.getFileSystemManager!=='function' || !wx.env || !wx.env.USER_DATA_PATH) {
            shareFailure();
            return;
        }
        this._sharingProbe=true;
        const finish=()=>{this._sharingProbe=false;};
        try {
            wx.showModal({
                title:'分享读卡日志',
                content:'日志可能包含卡号等卡片信息。请确认接收对象，或先取消并长按复制需要的片段。',
                confirmText:'继续分享',
                success:res=>{
                    if(!res.confirm) {finish();return;}
                    const filePath=wx.env.USER_DATA_PATH+'/jiaolian-nfc-share.txt';
                    let fs;
                    let cleaned=false;
                    const cleanup=()=>{
                        if(cleaned) return;
                        cleaned=true;
                        try { fs.unlinkSync(filePath); } catch (_) {}
                        finish();
                    };
                    try {
                        fs=wx.getFileSystemManager();
                        fs.writeFileSync(filePath,text,'utf8');
                        wx.shareFileMessage({
                            filePath, fileName:'交联指南读卡日志.txt',
                            fail:err=>{ if(!/cancel|取消/i.test(String(err && (err.errMsg || err.message) || ''))) shareFailure(); },
                            complete:cleanup
                        });
                    } catch (_) {cleanup();shareFailure();}
                },
                fail:finish
            });
        } catch (_) {finish();shareFailure();}
    },

    onHide: function () { if (this.data.nfcState !== 'idle') this.onNfcClose(); },
    onUnload: function () {
        this.cancelNfcTest();
        this._scan = (this._scan || 0)+1;
        this._stopProgressTimer(); nfc.stop(); clearTimeout(this._duckTimer);
        if (this._privacyTimer) { clearInterval(this._privacyTimer); this._privacyTimer = null; }
    },

    onShow: function () {
        // 从结果页返回时刷新搜索历史
        this.setData({ searchHistory: history.get() });
    },

    onInput: function (e) {
        this.setData({ keyword: e.detail.value, showHistory: true });
    },

    onSearchFocus: function () {
        this.setData({ showHistory: true });
    },

    // 点击页面其他区域关闭历史框；搜索框区域(history的上级)用catchtap阻止冒泡，点输入法不触发页面tap故不关闭
    onPageTap: function () {
        if (this.data.showHistory || this.data.showMenu) this.setData({ showHistory: false, showMenu: false });
    },
    onSearchAreaTap: function () {
        // 搜索框与历史框区域内点击不关闭（由各自handle处理）
    },

    onSearch: function () {
        const kw = this.data.keyword.trim();
        // 彩蛋：输入含「烤鸭」时触发烤鸭飞上天动画，不跳转
        if (kw.indexOf('烤鸭') >= 0) {
            this.setData({ showDuck: true });
            this.setData({ keyword: '' });
            const page = this;
            clearTimeout(this._duckTimer);
            this._duckTimer = setTimeout(function () { page.setData({ showDuck: false }); }, 3000);
            return;
        }
        const digits = kw.replace(/[\s-]/g,'');
        if (/^\d{8,}$/.test(digits)) {
            this.setData({ keyword:'', showHistory:false });
            this.openMatches(search.matchCardNo(digits),true);
            return;
        }
        const url = '/pages/result/result?keyword=' + encodeURIComponent(kw);
        if (kw && kw!=='114514') history.add(kw, url);
        if (/\d{8,}/.test(kw.replace(/[\s-]/g,''))) this.setData({keyword:''});
        this.setData({ searchHistory: history.get(), showHistory: false });
        wx.navigateTo({ url: url });
    },

    onDuckTap: function () {
        clearTimeout(this._duckTimer);
        this.setData({ showDuck: false });
    },

    onPayTap: function (e) {
        const pay = e.currentTarget.dataset.pay;
        const payMap = { digital: '数字人民币', union: '银联/云闪付', alipay: '支付宝', wechat: '微信', other: '其他渠道' };
        const url = '/pages/result/result?pay=' + encodeURIComponent(pay);
        history.add('支付方式：' + (payMap[pay] || pay), url);
        this.setData({ searchHistory: history.get() });
        wx.navigateTo({ url: url });
    },

    onAllProvinces: function () {
        wx.navigateTo({
            url: '/pages/result/result?all=1',
        });
    },

    // 行政区划三级联动
    onAreaColumnChange: function (e) {
        const next = areaUtil.onColumnChange(this.data.areaIndex, e.detail.column, e.detail.value);
        this.setData({
            areaIndex: next,
            areaColumns: areaUtil.columns(next),
        });
    },

    onAreaChange: function (e) {
        const idx = e.detail.value;
        this.setData({
            areaIndex: idx,
            areaLabel: areaUtil.describe(idx).label,
        });
    },

    onAreaSearch: function () {
        const q = areaUtil.queryOf(this.data.areaIndex);
        const params = [];
        if (q.province) params.push('province=' + encodeURIComponent(q.province));
        if (q.area) params.push('area=' + encodeURIComponent(q.area));
        params.push('areaLabel=' + encodeURIComponent(q.label));
        if (q.subCities) params.push('subCities=1');
        if (q.countyName) params.push('countyName=' + encodeURIComponent(q.countyName));
        if (q.selectedDistrict) params.push('district=' + encodeURIComponent(q.selectedDistrict));
        if (!q.province && !q.area) params.push('all=1');
        const url = '/pages/result/result?' + params.join('&');
        if (q.province || q.area) history.add('地区：' + q.label, url);
        this.setData({ searchHistory: history.get() });
        wx.navigateTo({ url: url });
    },

    // 按起充金额查找（多选，分组）
    onMinTierTap: function (e) {
        const key = e.currentTarget.dataset.key;
        const list = this.data.minGroups.map(function (t) {
            return t.key === key ? { key: t.key, label: t.label, selected: !t.selected } : t;
        });
        const selected = list.filter(function (t) { return t.selected; }).map(function (t) { return t.key; });
        this.setData({ minGroups: list, selectedMins: selected });
    },

    onMinSearch: function () {
        const selected = this.data.selectedMins;
        if (selected.length === 0) {
            wx.showToast({ icon: 'none', title: '请先选择起充金额' });
            return;
        }
        this.applyFilters();
    },

    applyFilters: function () {
        const d=this.data, args=[], labels=[];
        if (d.selectedCats.length) {
            args.push('cats='+encodeURIComponent(d.selectedCats.join(',')));
            labels.push('分类：'+d.selectedCats.join('/'));
        }
        if (d.selectedMins.length) {
            args.push('mins='+encodeURIComponent(d.selectedMins.join(',')));
            labels.push('起充：'+d.minGroups.filter(t=>t.selected).map(t=>t.label).join('/'));
        }
        const url='/pages/result/result?'+args.join('&');
        history.add(labels.join(' '),url);
        this.setData({searchHistory:history.get(),showHistory:false});
        wx.navigateTo({url});
    },

    // 按渠道分类查找（多选，本体与小程序均可点，同步更新卡片高亮）
    onCatTap: function (e) {
        const key = e.currentTarget.dataset.key;
        const selected = this.data.selectedCats.slice();
        const idx = selected.indexOf(key);
        if (idx === -1) selected.push(key);
        else selected.splice(idx, 1);
        const cards = this.data.catCards.map(function (c) {
            const row = {
                key: c.key, label: c.label, logo: c.logo,
                mainText: c.mainText, mainEn: c.mainEn,
                selected: selected.indexOf(c.key) !== -1,
                mini: c.mini,
            };
            if (c.mini) {
                row.mini = {
                    key: c.mini.key, label: c.mini.label, cls: c.mini.cls,
                    miniText: c.mini.miniText, miniEn: c.mini.miniEn,
                    selected: selected.indexOf(c.mini.key) !== -1,
                };
            }
            return row;
        });
        this.setData({ catCards: cards, selectedCats: selected });
    },

    onCatSearch: function () {
        const selected = this.data.selectedCats;
        if (selected.length === 0) {
            wx.showToast({ icon: 'none', title: '请先选择渠道分类' });
            return;
        }
        this.applyFilters();
    },

    // 搜索历史
    onHistoryTap: function (e) {
        const url = e.currentTarget.dataset.url;
        this.setData({ showHistory: false });
        if (url) wx.navigateTo({ url: url });
    },

    onHistoryRemove: function (e) {
        const label = e.currentTarget.dataset.label;
        this.setData({ searchHistory: history.remove(label), showHistory: true });
    },

    onClearHistory: function () {
        history.clear();
        this.setData({ searchHistory: [] });
        wx.showToast({ icon: 'none', title: '已清空搜索历史' });
    },

    // NFC 读卡：选择交通部电子钱包应用，读取卡号与有效期
    // 读卡进度：由 onProbe(贴卡探测)驱动，每完成一项把进度目标+约3%，分3次每次+1%动画追过去。
    // 点开弹层不走进度（只转圈等待贴卡）。
    _bumpProgress: function () {
        const pct = Math.min(99, (this.data.nfcProgress || 0) + 1);
        this.setData({
            nfcProgress: pct,
            nfcProgressStyle: 'background: conic-gradient(#1a73e8 ' + pct + '%, #e8f0fe ' + pct + '%)',
        });
    },
    _stopProgressTimer: function () {
        (this._progressTimers || []).forEach(function (t) { clearTimeout(t); });
        this._progressTimers = [];
    },

    onNfcTap: function () {
        this.cancelNfcTest();
        const page = this;
        const scan = this._scan = (this._scan || 0) + 1;
        // 978=您已进入开发者模式 / 438=欢迎您莅临讨事集团 / 114514=你是一个一个一个啊
        const DEV_PASSWORDS = {
            '978': '您已进入开发者模式',
            '438': '欢迎您莅临讨事集团',
            '114514': '你是一个一个一个啊',
        };
        const kw = String(this.data.keyword || '').trim();
        const devTip = Object.prototype.hasOwnProperty.call(DEV_PASSWORDS,kw) && DEV_PASSWORDS[kw];
        const dev = search.beginReader(kw);
        if (devTip) {
            wx.showToast({ title: devTip, icon: 'none', duration: 1500 });
            this.setData({ keyword: '' });
        }
        this._devMode = dev;
        this._nfcApps = null;
        this._nfcPages = null;
        this._nfcLayout = null;
        this._stopProgressTimer();
        // 先强制停掉残留的NFC扫描/连接(上次读卡失败的stopDiscovery可能是异步的)，
        // 否则紧接着startDiscovery会报13021「NFC扫描已启动」，点“重新读取”直接失败。
        try { nfc.stop(); } catch (e) {}
        const env = nfc.runtime();
        page.setData({
            nfcReport:'', nfcTestResult:'', nfcTesting:false,
            nfcState: 'scanning', nfcUid: '', nfcMatches: [], nfcError: '',
            nfcCardNo: '', nfcIssueDate: '', nfcExpiryDate: '', nfcInputNo: '',
            nfcDialogTop:0, nfcDialogScale:1, nfcMeasuringExpanded:false, nfcShowMore:false, nfcExpired: false, nfcCardName: '', nfcIos: env.ios, nfcCanRetry:true,
            nfcRemark: '', nfcRemarkExtra: '', nfcRemarkIsFallback: false, nfcNoUnionRemark: '', nfcProbe: [], nfcApduCount: 0, nfcProbeSummary: '', devMode: dev, probeVisible: false,
            nfcOtherApps: '', nfcAlgorithm: '', nfcAlgMark: '', nfcECash: '', nfcCardType: '', nfcCardStatus: '', nfcInterchange: '',
            nfcProgress: 0, nfcProgressStyle: 'background: conic-gradient(#1a73e8 0%, #e8f0fe 0%)',
        });
        if (env.reason) {
            page.setData({ nfcState:'error', nfcCanRetry:false, nfcError:env.reason + '可直接输入卡面号段查询。' });
            return;
        }
        nfc.readTransitWallet({
            runtime: env,
            // 每条APDU：分类/含义行 + 发送行 + 返回行；PSE入口探测不显示（PPSE显示）。所有APDU都显示，含FeliCa未用上的也显示并标注。
            onApdu: function (apdu, resp, err, meta) {
                if (scan !== page._scan) return;
                const apduText = String(apdu || '').toUpperCase();
                if (scan !== page._scan || !page._devMode) return; // 非开发者模式不记录APDU
                const rows = page.data.nfcProbe.slice();
                if (meta && meta.info) {
                    rows.push({ cat: meta.cat || '', name: meta.name || '', status: '', ok: false, send: '', recv: '', isInfo: true });
                    page.setData({ nfcProbe: rows });
                    return;
                }
                // FeliCa(八达通)等辅助探测：即使本次未用上也显示，标注说明
                const auxTip = (meta && meta.cat === '八达通') ? ' [FeliCa辅助探测，可能未用于本次匹配]' : '';
                // 保留原调试窗格式：9000=成功(绿色✓9000)，其他=实际状态字/错误(区分显示)
                const respText = String(resp || '');
                const denied=err && /securityexception|access denied|permission denied|not allowed|forbidden|权限|禁止访问|拒绝访问|无权访问/i.test((err.errMsg || err.message || ''));
                const sw = (meta && meta.logStatus) ||
                    (err ? (denied ? '受限' : 'ERR') : respText.slice(-4).toUpperCase());
                rows.push({
                    cat: (meta && meta.cat) || '', name: ((meta && meta.name) || '') + auxTip,
                    ...readLog.statusStyle(sw),
                    command: apduText,
                    send: apduText ? '发送: ' + apduText : '',
                    recv: err ? '返回: 失败 ' + (err.errMsg || err.message || err.errCode || '未知') : (respText ? '返回: ' + respText : ''),
                    isApdu: true,
                });
                page.setData({ nfcProbe: rows.map(readLog.redact), nfcApduCount: rows.filter(r=>!r.isInfo).length, nfcProbeSummary:readLog.summary(rows) });
            },
            onProbe: function (row) {
                if (scan !== page._scan) return;
                // 不再把AID探测分组行push到调试窗，只保留进度驱动
                for (let s = 1; s <= 3; s++) {
                    const t = setTimeout(function () { if(scan===page._scan && page.data.nfcState==="scanning") page._bumpProgress(); }, s * 50);
                    (page._progressTimers || (page._progressTimers = [])).push(t);
                }
            },
        }).then(function (res) {
            if (scan !== page._scan) return;
            const probe = signals.classify(res, search.areaDisplayByCode);
            page.setData({nfcProbeSummary:readLog.summary(page.data.nfcProbe,probe.ppse.log)});
            const hasTransit=!!res.cardNo || search.knownIssuer(probe.issuer);
            if (!hasTransit && !res.lingnan && !res.octopusPage && !res.cityUnion && !Object.keys(res.local || {}).length) {
                const names = probe.apps.slice();
                if (probe.human) names.push(probe.issueAreaName + '社保卡');
                const list = names.length>1?names.slice(0,-1).join('、')+'和'+names[names.length-1]:names[0];
                page._stopProgressTimer();
                page.setData({
                    nfcState:'error', nfcProgress:0, nfcError:'无法读取交联应用',
                    nfcNoUnionRemark:env.ios ? '未读到交通联合卡号，请保持贴卡或手动输入号段。' :
                        '该卡不存在交联应用'+(list?'，可能是'+list:'')+'。',
                });
                return;
            }
            // 有效期为 YYYY-MM-DD，按字符串比较即可判断早于今天
            const now = new Date();
            const today = now.getFullYear() + '-'
                + String(now.getMonth() + 1).padStart(2, '0') + '-'
                + String(now.getDate()).padStart(2, '0');
            const expired = !res.expiryDateConflict && /^[0-9]{4}-[0-9]{2}-[0-9]{2}$/.test(res.expiryDate||'') && res.expiryDate < today;
            // 先判定卡名，再按渠道限制筛选
            return cloudData.ensureLoaded().then(function () {
                if (scan !== page._scan) return;
                const pages = {};
                const hasTransitApp=hasTransit || (res.probes||[]).some(p=>p.present &&
                    /^(A000000632010105|A000000632010106)$/.test(p.subAid || p.aid || ''));
                for (const id of Object.keys(res.local || {})) {
                    const entry = res.local[id];
                    pages[id] = Object.assign({}, entry.page,
                        id==='mac'?macauNumberUi(entry.page.nfcCardNo,hasTransitApp):
                            (hasTransit && ['my','cd'].includes(id)) ? {nfcFaceNumber:'',nfcFaceNumberReason:'有交通部应用的卡，不显示地方钱包卡面卡号。'}:{}, {
                        nfcMatches: entry.channelIin ? search.matchCardNo(entry.channelIin) : []
                    });
                }
                if (res.cityUnion) {
                    const {page: detail, channelIin, cityCode} = res.cityUnion;
                    const dual=hasTransitApp;
                    const printed=shanghaiDebitFace(cityCode,detail.nfcFaceNumber,!dual&&probe.ppse.shanghaiDebitOnly);
                    pages.cityUnion=Object.assign({},detail,cuNumberUi(detail,dual,printed),{
                        nfcMatches:channelIin ? search.matchCardNo(channelIin) : []
                    });
                }
                if (res.lingnan) {
                    pages.lingnan = wallets.lingnanPage(res.lingnan);
                    pages.lingnan.nfcPrinted = !!res.lingnan.number;
                    pages.lingnan.nfcCityTitle=lingnanCityTitle(res.lingnan.place);
                    pages.lingnan.nfcMatches = search.matchCardNo('31048703');
                }
                if (res.octopusPage) {
                    pages.octopus = res.octopusPage;
                    pages.octopus.nfcMatches = search.matchCardNo('31048500');
                }
                if (hasTransit) {
                    const alg = res.algorithm || '';
                    const tone=(value,ok,red)=>{
                        if(!value || value.length!==ok.length || !/^[0-9A-F]+$/.test(value) || value===ok) return '';
                        return !red||value===red?'nfc-value-expired':'nfc-value-yellow';
                    };
                    const matches = search.matchCardNo(res.cardNo, probe);
                    const cardName = (matches[0] && matches[0].city) || '';
                    const isFallback = !!(matches[0] && matches[0].isFallback);
                    // 读卡成功页备注说明：未定时按表头要求在逗号后换行。
                    // 第5类(兜底/未定)："该卡无法判断具体卡名，请根据实际卡面确定"；
                    // 默认备注只用于没有其他说明的情况。
                    let remark;
                    const segHead = matches[0] && matches[0].segNoteHead;
                    const segArea = matches[0] && matches[0].segNoteArea;
                    if (!isFallback && segHead && segArea) {
                        remark = segHead + ' ' + segArea;
                    } else {
                        remark = isFallback ? '该卡无法判断具体卡名，\n请根据实际卡面确定' : '仅供参考';
                    }
                    const remarkExtra = '';
                    const codes=transitCodes.decode(res,search.issuerName(res.issuer),search.transitAreas(res.cardNo));
                    pages.transit = {
                        nfcIssuerCode:codes.issuer,nfcProvinceCode:codes.province,nfcCityCode:codes.city,
                        nfcRemark: remark,
                        nfcRemarkExtra: remarkExtra,
                        nfcRemarkIsFallback: isFallback,
                        nfcTrips:res.trips||[], nfcBalance: res.balance || '—',
                        nfcAlgorithm: transitName.keyVersion(alg),
                        nfcAlgMark: transitName.algorithmMark(res.df69) || swText(res.df69) || '—',
                        nfcECash: probe.ppse.cash,
                        nfcFace: search.faceName(res.cardNo,probe) || '',
                        nfcWithdrawn:(search.matchIinTable(res.cardNo,probe)?.iin==='31048904' || (!search.matchIinTable(res.cardNo,probe) && res.issuer==='01802410')),
                        nfcTypeTone:tone(res.cardType,'01','00'),
                        nfcInterTone:res.managementError?'':tone(res.interchangeType,'0001','0000'),
                        nfcAlgTone:tone(res.df69,'00'),
                        nfcCardType: (SW_DESC[String(res.cardType || '').toUpperCase()] ? swText(res.cardType) : (cardTypeText(res.cardType) || '—')),
                        nfcCardStatus: cardStatusText(res.cardStatus) || '—',
                        nfcInterchange: (res.managementError ? swText(res.interchangeType) : (interchangeText(res.interchangeType) || '—')),
                        nfcCardNo: res.cardNo || '—',
                        nfcIssueDate: res.issueDate || '—',
                        nfcExpiryDate: res.expiryDate || '—',
                        nfcIssueDateConflict:res.issueDateConflict||'', nfcExpiryDateConflict:res.expiryDateConflict||'',
                        nfcExpired: expired,
                        nfcCardName: transitName.displayName(cardName,search.matchIinTable(res.cardNo,probe),probe,{...res,regionMismatch:codes.mismatch}),
                        nfcMatches: matches,
                    };
                }
                const makers=cardMakers.resolve(res.resetInfo);
                for(const key of Object.keys(pages)) {
                    const detail=pages[key];
                    detail.nfcCardMaker=makers.card;
                    detail.nfcChipMaker=makers.chip;
                    if(key!=='transit') detail.nfcMatches=detail.nfcMatches.filter(c=>!c.placeholder);
                    const pse=new Set(res.pseDirectoryAids||[]);
                    const selectAids=key==='transit'?['A000000632010105']:key==='cityUnion'?['A00000000386980701']:
                        key==='lingnan'?(res.probes||[]).filter(p=>p.cat==='羊城通'&&p.present).map(p=>p.aid):(detail.nfcIsoAids||[]);
                    const directories=[...(detail.nfcOwnDirectories||[]),...(selectAids.some(a=>pse.has(a))?['PSE']:[])];
                    detail.nfcPpse=key==='transit'?probe.ppse.text:directories.join('、')||'无';
                    detail.nfcPpseSegments=key==='transit'?[
                        ...probe.ppse.segments.map(segment=>({
                            text:segment.text,css:segment.tone==='error'?'nfc-value-expired':segment.tone==='warn'?'nfc-value-yellow':''
                        })),
                        ...directories.map(text=>({text,css:''}))
                    ]:[{text:detail.nfcPpse,css:''}];
                    const transit=key==='transit';
                    const banks=[...new Set([...probe.ppse.unreadUnion,...probe.unidentifiedUnion])];
                    const cash={'假':'假电子现金','无':'无电子现金','空':'空电子现金','—':'电子现金未读到'};
                    detail.nfcExpired=!detail.nfcExpiryDateConflict && /^(19|20|21)\d{2}-\d{2}-\d{2}$/.test(detail.nfcExpiryDate||'') && detail.nfcExpiryDate<today;
                    detail.nfcRemark=[detail.nfcRemark,transit && cash[probe.ppse.cash],...banks.map(b=>'未识别'+b),
                        (probe.ppse.denied||banks.length)?'银联部分请以实际为准':''].filter(Boolean).join('，');
                }
                page._nfcApps = probe.apps.slice();
                page._nfcPages = pages;
                page._stopProgressTimer();
                page.showNfcDetail(pages.octopus ? 'octopus' : (pages.transit ? 'transit' : (pages.lingnan ? 'lingnan' : pages.cityUnion ? 'cityUnion' : Object.keys(pages)[0])));
            });
        }).catch(function (err) {
            if (scan !== page._scan) return;
            page._stopProgressTimer();
            // 用户主动取消读卡：不弹错误层（nfc.stop() 已 reject 并标记 cancelled）
            if (err && err.cancelled) return;
            const blocked = nfc.discoveryRejected(err);
            page.setData({
                nfcReport: blocked ? nfc.discoveryReport(env,err) : '',
                nfcState: 'error',
                nfcProgress: 0,
                nfcCanRetry: !blocked && !(env.ios && err && (err.unavailable || err.errCode === 13000)),
                nfcError: nfc.errorInfo(err, env.ios),
            });
        });
    },

    // 只验证 startDiscovery，直接在点击事件内调用。不订阅标签，不连接或读卡。
    onNfcStartTest: function () {
        if (this._nfcTest || !this.data.nfcReport || this.data.nfcState !== 'error') return;
        const test = this._nfcTest = {};
        const done = (message, success) => {
            if (this._nfcTest !== test) return;
            this._nfcTest = null;
            clearTimeout(test.watch);
            if (success && test.adapter) { try { test.adapter.stopDiscovery({}); } catch (e) {} }
            this.setData({ nfcTesting:false, nfcTestResult:message, nfcCanRetry:success });
        };
        const failed = err => {
            const code = err && typeof err.errCode === 'number' ? ' (' + err.errCode + ')' : '';
            const detail = typeof err === 'string' ? err : err && (err.errMsg || err.message);
            if (nfc.discoveryRejected(err)) {
                done('独立测试  startDiscovery:fail function cannot run on service' + code, false);
            } else if (/cancel|取消/i.test(detail || '')) {
                done('独立测试  已取消', false);
            } else {
                done('独立测试  启动失败' + code, false);
            }
        };
        try {
            test.adapter = wx.getNFCAdapter();
            test.adapter.startDiscovery({
                success: () => {
                    if (this._nfcTest !== test) {
                        if (!this._nfcTest && this.data.nfcState !== 'scanning') {
                            try { test.adapter.stopDiscovery({}); } catch (e) {}
                        }
                        return;
                    }
                    done('独立测试  微信已接受启动请求，测试已结束。可点“重新读取”验证读卡。', true);
                },
                fail: failed,
            });
        } catch (e) { failed(e); }
        if (this._nfcTest === test) {
            this.setData({ nfcTesting:true, nfcTestResult:'', nfcCanRetry:false });
            test.watch = setTimeout(() => {
                if (this._nfcTest !== test) return;
                this.cancelNfcTest();
                this.setData({ nfcTesting:false, nfcTestResult:'独立测试  等待扫描启动超时' });
            }, 60000);
        }
    },

    cancelNfcTest: function () {
        const test = this._nfcTest;
        if (!test) return;
        this._nfcTest = null;
        clearTimeout(test.watch);
        try { test.adapter.stopDiscovery({}); } catch (e) {}
    },

    onCopyNfcReport: function () {
        const { nfcReport, nfcTestResult } = this.data;
        if (!nfcReport) return;
        wx.setClipboardData({ data:[nfcReport,nfcTestResult].filter(Boolean).join('\n') });
    },

    onNfcManual: function () {
        this._scan = (this._scan || 0) + 1;
        this._stopProgressTimer();
        nfc.stop();
        this.setData({ nfcState:'error', nfcProgress:0, nfcError:'', nfcNoUnionRemark:'', nfcCanRetry:true });
    },

    onNfcFace: function () {
        const transit=this.data.nfcPage==='transit';
        if (!(transit?this.data.nfcFace:this.data.nfcCityTitle)) return;
        const show=!this.data.nfcShowingFace;
        this.setData({nfcShowingFace:show},()=>this.fitNfcResult());
        try { wx.setStorageSync(transit?'cardFace':'localCardName',show); } catch (_) {}
    },
    onNfcFaceNumber: function () {
        if(this.data.nfcFaceNumberReason) {
            wx.showModal({title:'不能切换卡号',content:this.data.nfcFaceNumberReason,showCancel:false});
            return;
        }
        if (!this.data.nfcFaceNumber) return;
        const show=!this.data.nfcShowingFaceNumber;
        this.setData({nfcShowingFaceNumber:show},()=>this.fitNfcResult());
        try { wx.setStorageSync(this.data.nfcPage==='mac'?'macFaceNumber':'cuFaceNumber',show); } catch (_) {}
    },
    onNfcDateInfo: function (e) {
        const content=e.currentTarget.dataset.reason;
        if(content) wx.showModal({title:'日期来源不一致',content,showCancel:false});
    },
    onNfcMore: function () {
        if(this.data.nfcState!=='found' || this.data.nfcMeasuringExpanded) return;
        try { wx.setStorageSync('readExpanded', !this.data.nfcShowMore); } catch (_) {}
        this.setData({nfcShowMore:!this.data.nfcShowMore},()=>this.fitNfcResult());
    },
    onNfcSwitch: function (e) {
        this.showNfcDetail(e.currentTarget.dataset.page);
    },
    anchorNfcResult: function () {
        const pages=this._nfcPages;
        const layout=this._nfcLayout;
        if(!pages || !layout || layout.pages!==pages || this.data.nfcState!=='found' ||
            !this.data.nfcMeasuringExpanded || this._nfcAnchorPending===layout) return;
        this._nfcAnchorPending=layout;
        const finish=panels=>{
            clearTimeout(timeout);
            if(this._nfcAnchorPending!==layout) return;
            this._nfcAnchorPending=null;
            if(this._nfcPages!==pages || this._nfcLayout!==layout || this.data.nfcState!=='found') return;
            const [rect,bottom]=panels || [];
            if(rect && bottom && Number.isFinite(rect.height) && Number.isFinite(bottom.top)) {
                layout.height=Math.max(layout.height,rect.height);
                layout.top=rect.top;
                layout.bottom=bottom.top;
            }
            const next=layout.queue.shift();
            if(next) return this.showNfcDetail(next);
            this._nfcLayout=null;
            const top=layout.top+Math.max(0,Math.floor((layout.bottom-layout.top-layout.height)/2));
            this.showNfcDetail(layout.original,top);
        };
        const timeout=setTimeout(()=>finish(null),300);
        this.measureNfcResult(finish);
    },
    measureNfcResult: function (finish) {
        try {
            const query=wx.createSelectorQuery();
            query.select('.nfc-panel-found').boundingClientRect();
            query.select('.nfc-result-bottom').boundingClientRect();
            query.exec(finish);
        } catch (_) { finish(null); }
    },
    fitNfcResult: function () {
        if(this.data.nfcState!=='found' || this.data.nfcMeasuringExpanded) return;
        const fit=(this._nfcFitEpoch || 0)+1;
        this._nfcFitEpoch=fit;
        const pages=this._nfcPages;
        const current=this.data.nfcDialogScale || 1;
        this.measureNfcResult(results=>{
            if(this._nfcFitEpoch!==fit || pages!==this._nfcPages || this.data.nfcState!=='found') return;
            const [rect,bottom]=results || [];
            if(!rect || !bottom || rect.height<=0) return;
            const scale=Math.min(1,Math.floor(Math.max(0,bottom.top-rect.top) * current / rect.height * 10000)/10000);
            if(scale>0 && scale!==current) this.setData({nfcDialogScale:scale});
        });
    },
    showNfcDetail: function (key, settledTop) {
        const pages = this._nfcPages;
        if (!pages || !pages[key]) return;
        const names = {transit:'交通部', cityUnion:'住建部', lingnan:'岭南通', octopus:'八达通'};
        const keys = Object.keys(pages);
        const display=s=>s.replace(/（/g,'(').replace(/）/g,')');
        const label = k => display(names[k] || pages[k].nfcCardName);
        const first=this.data.nfcState!=='found';
        if(first) this._nfcLayout={pages,original:key,queue:keys.filter(k=>k!==key),top:0,bottom:0,height:0};
        let showFace=false,showFaceNumber=false;
        const transit=key==='transit';
        try {
            showFace=!!(transit?pages[key].nfcFace:pages[key].nfcCityTitle) && wx.getStorageSync(transit?'cardFace':'localCardName')===true;
            showFaceNumber=!pages[key].nfcFaceNumberReason && !!pages[key].nfcFaceNumber && wx.getStorageSync(key==='mac'?'macFaceNumber':'cuFaceNumber')===true;
        } catch (_) {}
        for (const field of Object.keys(pages[key])) {
            if (typeof pages[key][field]==='string') pages[key][field]=display(pages[key][field]);
        }
        const links = keys.filter(k => k !== key).map(k => ({key:k, name:label(k)}));
        const shown = new Set(keys.map(label));
        if (keys.some(k => ['cityUnion','xm','metro','ru','cq'].includes(k))) shown.add('住建部');
        const apps=this._nfcApps || [];
        if(shown.has('住建部') || apps.includes('住建部')) shown.add('其他住建部');
        const extra = apps
            .filter((s,i,arr) => !shown.has(s) && arr.indexOf(s) === i).join('、');
        const detail=Object.assign({
            nfcState:'found', nfcPage:key, nfcShowMore:first ? wx.getStorageSync('readExpanded')===true : this.data.nfcShowMore, nfcMeasuringExpanded:first || this.data.nfcMeasuringExpanded, nfcFace:'', nfcShowingFace:showFace, nfcCityTitle:'', nfcFaceNumber:'', nfcFaceNumberReason:'', nfcShowingFaceNumber:showFaceNumber, nfcLinks:links, nfcPrinted:false, nfcNumberLabel:"卡序列号",
            // Fields missing on the newly selected application must not inherit the last page's values or colors.
            nfcIssuerCode:'未读到', nfcProvinceCode:'未读到', nfcCityCode:'未读到',
            nfcAlgorithm:'—', nfcAlgMark:'—', nfcCardStatus:'—', nfcIssueDate:'—', nfcExpiryDate:'—',
            nfcInterchangeLabel:'互通卡种', nfcInterchange:'—', nfcCardType:'—', nfcCardNo:'—', nfcTrips:[],tripOpen:false,fareOpen:false,nfcPass:null,nfcFares:[],nfcLocalOffers:[],nfcSubsidies:[],nfcBalance:'—', nfcRemark:'—',
            nfcIssueDateConflict:'', nfcExpiryDateConflict:'', nfcExpired:false, nfcWithdrawn:false, nfcTypeTone:'', nfcInterTone:'', nfcAlgTone:'', nfcECash:'',
            nfcRemarkExtra:'', nfcRemarkIsFallback:false,
            nfcOtherApps:display(extra || '') || (links.length ? '' : '未读到'), nfcInputNo:'', nfcChannelsUnlisted:false,
            nfcProgress:100, nfcProgressStyle:'background: conic-gradient(#1a73e8 100%, #e8f0fe 100%)',
            nfcUsable: pages[key].nfcMatches.filter(c => !c.placeholder && !c.closed).length,
        }, pages[key]);
        const fares=require('../../utils/fares').applicable(key,detail);
        detail.nfcFares=fares.filter(row=>!row.subsidy);
        detail.nfcLocalOffers=require('../../utils/fares').walletLocal(key,detail).concat(detail.nfcFares);
        detail.nfcSubsidies=fares.filter(row=>row.subsidy);
        const fields=['nfcAlgorithm' ,'nfcAlgMark','nfcCardStatus','nfcInterchange',
            'nfcIssueDate','nfcExpiryDate','nfcCardType','nfcCardNo','nfcBalance'];
        for (const field of fields) {
            if(!detail[field] || detail[field]==='—') detail[field]='未读到';
        }
        if(!transit) {
            detail.nfcCityCode=detail.nfcCityCode==='未读到' || !detail.nfcCityCode
                ? regionFromCityTitle(detail.nfcCityTitle) || '未读到' : detail.nfcCityCode;
            detail.nfcCityTitle=String(detail.nfcCityTitle||'').replace(/^\([0-9]{4}\)/,'');
        }
        const compactDate=s=>/^\d{4}-\d{2}-\d{2}$/.test(s)?s.replace(/-/g,''):s;
        detail.nfcIssueCompact=compactDate(detail.nfcIssueDate);
        detail.nfcExpiryCompact=compactDate(detail.nfcExpiryDate);
        const missing=s=>!s || s==='—' || s==='未读到';
        const pair=(a,b,colorA='',colorB='')=>missing(a)&&missing(b)
            ? [{key:'first',text:'未读到',css:''}]
            : [{key:'first',text:missing(a)?'未读到':a,css:colorA},{key:'second',text:missing(b)?'未读到':b,css:colorB}];
        detail.nfcRegionPair=transit?pair(detail.nfcProvinceCode,detail.nfcCityCode):
            [{key:'city',text:missing(detail.nfcCityCode)?'未读到':detail.nfcCityCode}];
        if(detail.nfcAlgMark?.endsWith('(异常)'))detail.nfcAlgTone='nfc-value-expired';
        detail.nfcAlgorithmPair=pair(detail.nfcAlgMark,detail.nfcCardStatus,detail.nfcAlgTone);
        detail.nfcTypePair=pair(detail.nfcCardType,detail.nfcInterchange,detail.nfcTypeTone,detail.nfcInterTone);
        if(!detail.nfcRemark || detail.nfcRemark==='—') detail.nfcRemark='无';
        if(typeof settledTop==='number') Object.assign(detail,{nfcDialogTop:settledTop,nfcMeasuringExpanded:false,nfcDialogScale:1});
        this.setData(detail,()=>this.data.nfcMeasuringExpanded ? this.anchorNfcResult() : this.fitNfcResult());
    },
    onNfcViewMatches: function () {
        this.openMatches(this.data.nfcMatches);
    },
    openMatches: function (rows, manual) {
        selection.giveMatches(rows);
        this.onNfcClose();
        wx.navigateTo({url:'/pages/result/result?scanned=1'+(manual?'&manual=1':''),fail:()=>selection.takeMatches()});
    },
    onNfcClose: function () {
        this._nfcApps = null;
        this._nfcPages = null;
        this._nfcLayout = null;
        this.cancelNfcTest();
        this._scan=(this._scan||0)+1;
        this._stopProgressTimer();
        nfc.stop();
        this._devMode = false;
        this.setData({fareOpen:false,tripOpen:false,nfcPass:null,nfcFares:[],nfcLocalOffers:[],nfcSubsidies:[],nfcState:'idle',nfcPage:'',nfcDialogTop:0,nfcDialogScale:1,nfcMeasuringExpanded:false,nfcShowMore:false,nfcLinks:[],nfcBalance:'',nfcCardType:'',nfcReport:'',nfcTestResult:'',nfcTesting:false,devMode:false,nfcApduCount:0,nfcUsable:0,nfcOtherApps:'',nfcRemark:'',probeVisible:false,nfcProbe:[],nfcMatches:[],nfcInputNo:'',
            nfcCardName:'',nfcUid:'',nfcCardNo:'',nfcProbeSummary:'',nfcIssueDate:'',nfcExpiryDate:''});
    },

    onNfcPanelTap: function () {},

    onNfcCardNoInput: function (e) {
        this.setData({ nfcInputNo: e.detail.value });
    },

    onNfcMatchCardNo: function () {
        const page = this;
        const scan = this._scan;
        const raw = this.data.nfcInputNo.trim();
        const digits = raw.replace(/[^\d]/g, '');
        // 交通联合卡 IIN 前两位为 31，卡号前 8 位为发卡机构识别码；至少 8 位、310 开头
        if (!/^310\d{5,}/.test(digits)) {
            wx.showToast({ icon: 'none', title: '请输入 310 开头的卡面IIN（号段）至少 8 位' });
            return;
        }
        cloudData.ensureLoaded().then(function () {
            if (scan !== page._scan) return;
            const matches = search.matchCardNo(digits);
            if (matches.length === 0) {
                page.setData({ nfcMatches: [] });
                wx.showToast({ icon: 'none', title: '未匹配到对应渠道' });
                return;
            }
            page.openMatches(matches,true);
        });
    },

    onToggleMenu: function () {
        this.setData({ showMenu: !this.data.showMenu, showHistory: false });
    },

    onMenuPanelTap: function () {
        // 点菜单空白处不关闭（由页面tap关闭）
    },

    onMenuTap: function (e) {
        const key = e.currentTarget.dataset.key;
        this.setData({ showMenu: false });
        const routes = {
            privacy: '/pages/privacy/privacy',
            about: '/pages/about-tool/about-tool',
            feature: '/pages/feature/feature',
            notice: '/pages/notice/notice',
            thanks: '/pages/thanks/thanks',
            appLog: '/pages/app-log/app-log',
            dataLog: '/pages/data-log/data-log',
        };
        const target = e.currentTarget.dataset.target;
        if (routes[key]) wx.navigateTo({ url: routes[key] + (target ? '?target='+encodeURIComponent(target) : '') });
    },

    goAbout: function () {
        wx.navigateTo({ url: '/pages/about/about' });
    },

    goPrivacy: function () {
        wx.navigateTo({ url: '/pages/privacy/privacy' });
    },

    onShareAppMessage: function () {
        return {
            title: '交联指南 - 全国交通一卡通充值渠道速查',
            path: '/pages/index/index',
        };
    },
});
