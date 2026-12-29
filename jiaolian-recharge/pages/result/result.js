const issueFeedback = require('../../utils/issue-feedback');
const selection = require('../../utils/selection');
const search = require('../../utils/search.js');
const cloudData = require('../../utils/cloud-data.js');

// 支付方式 key → 图标（与详情页一致）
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
    openFeedback: function (e) {
        const id = e.currentTarget.dataset.id;
        const channel = id == null ? null : (this._list || []).find(c => String(c.id) === String(id));
        issueFeedback.start(channel, search.getStats().version, this.data);
    },

    data: {
        keyword: '',
        province: '',
        area: '',
        areaName: '',
        subCities: false,
        countyName: '',
        district: '',
        pay: '',
        payName: '',
        cardno: '',
        cardnoLabel: '',
        mins: [],
        minTiers: [],
        minNames: '',
        showMinPanel: false,
        pays: [],
        payTiers: [],
        payNames: '',
        showPayPanel: false,
        cats: [],
        catTiers: [],
        catNames: '',
        showCatPanel: false,
        allMode: false,
        total: 0, visible: [],
        groups: [],
        groupMode: false,
        showInput: false,
        inputFocus: false,
        hasFilter: false,
    },

    onLoad: function (options) {
        this._matches = options.scanned === '1' ? (selection.takeMatches() || []) : null;
        let keyword = options.keyword ? decodeURIComponent(options.keyword) : '';
        let province = options.province ? decodeURIComponent(options.province) : '';
        const area = options.area ? decodeURIComponent(options.area) : '';
        const areaName = options.areaLabel ? decodeURIComponent(options.areaLabel) : '';
        const pay = options.pay ? decodeURIComponent(options.pay) : '';
        let mins = options.mins ? decodeURIComponent(options.mins).split(',').filter(Boolean) : [];
        let pays = options.pays ? decodeURIComponent(options.pays).split(',').filter(Boolean) : [];
        let cats = options.cats ? decodeURIComponent(options.cats).split(',').filter(Boolean) : [];
        const cardno = options.cardno ? decodeURIComponent(options.cardno) : '';
        const cardnoLabel = this._matches ? (options.manual === '1' ? '手输号段' : '本次读卡') : options.cardnoLabel ? decodeURIComponent(options.cardnoLabel) : cardno;
        const allMode = options.all === '1';
        const subCities = options.subCities === '1';
        const countyName = options.countyName ? decodeURIComponent(options.countyName) : '';
        const district = options.district ? decodeURIComponent(options.district) : '';

        let payName = '';
        const payMap = { digital: '数字人民币', union: '银联/云闪付', alipay: '支付宝', wechat: '微信', other: '其他渠道' };
        if (pay) payName = payMap[pay] || pay;

        const minTiers = search.sortMinTiers(search.MIN_TIERS).map(function (t) {
            return { key: t.key, label: t.label, selected: mins.indexOf(t.key) !== -1 };
        });
        const minNames = minTiers.filter(function (t) { return t.selected; })
            .map(function (t) { return t.label; }).join('、');
        const payDefs = search.PAY_METHODS.map(function (m) {
            return { key: m.key, label: m.name };
        }).concat([{ key: 'other', label: '其他渠道' }]);
        const payList = pays.slice();
        if (pay && payList.indexOf(pay) === -1) payList.push(pay);
        const payTiers = payDefs.map(function (t) {
            return { key: t.key, label: t.label, selected: payList.indexOf(t.key) !== -1 };
        });
        const payNames = payTiers.filter(function (t) { return t.selected; })
            .map(function (t) { return t.label; }).join('、');
        const catTiers = search.CATEGORIES.map(function (name) {
            return { key: name, label: name, selected: cats.indexOf(name) !== -1 };
        });
        const catNames = catTiers.filter(function (t) { return t.selected; })
            .map(function (t) { return t.label; }).join('、');

        this.setData({
            keyword: keyword,
            province: province,
            area: area,
            areaName: areaName,
            subCities: subCities,
            countyName: countyName,
            district: district,
            pay: pay,
            payName: payName,
            cardno: cardno,
            cardnoLabel: cardnoLabel,
            mins: mins,
            minTiers: minTiers,
            minNames: minNames,
            showMinPanel: mins.length > 0,
            pays: payList,
            payTiers: payTiers,
            payNames: payNames,
            showPayPanel: payList.length > 0,
            cats: cats,
            catTiers: catTiers,
            catNames: catNames,
            showCatPanel: cats.length > 0,
            allMode: allMode,
        }, function () {
            wx.setNavigationBarTitle({
                title: cardnoLabel ? '卡号匹配' : (allMode ? '全部地区' : (catNames ? '分类 ' + catNames : (minNames ? '起充 ' + minNames : (areaName || keyword || '充值渠道')))),
            });
            this.refresh();
        }.bind(this));
    },

    refresh: function () {
        const page = this;
        return cloudData.ensureLoaded().then(function () {
            const d = page.data;
            const opts = Object.assign({},d,{ includeSubCities:d.subCities });
            const list = page._matches ? search.filterRows(page._matches,opts) : search.searchChannels(opts);
            // 给卡片附加分类与支付方式图标（小 logo）
            list.forEach(function (c) {
                c.categoryLogo = CAT_LOGO[c.category] || PAY_LOGO.other;
                (c.payTags || []).forEach(function (t) {
                    t.logo = PAY_LOGO[t.key] || PAY_LOGO.other;
                });
            });
            // 数据加载后金额选项可能重算，按已选 key 重建，避免错位
            const tiers = search.sortMinTiers(search.getMinTiers()).map(function (t) {
                return { key: t.key, label: t.label, selected: d.mins.indexOf(t.key) !== -1 };
            });
            const names = tiers.filter(function (t) { return t.selected; })
                .map(function (t) { return t.label; }).join('、');
            const payTiers = page.data.payTiers.map(function (t) {
                return { key: t.key, label: t.label, selected: d.pays.indexOf(t.key) !== -1 };
            });
            const payNames = payTiers.filter(function (t) { return t.selected; })
                .map(function (t) { return t.label; }).join('、');
            const catTiers = search.CATEGORIES.map(function (name) {
                return { key: name, label: name, selected: d.cats.indexOf(name) !== -1 };
            });
            const catNames = catTiers.filter(function (t) { return t.selected; })
                .map(function (t) { return t.label; }).join('、');
            page._list = list;
            page._sizes = {};
            list.forEach(c => { const key=c.province||'其他'; page._sizes[key]=(page._sizes[key]||0)+1; });
            wx.setNavigationBarTitle({title: d.cardnoLabel ? '卡号匹配' : (d.areaName || d.keyword || (catNames?'分类 '+catNames:names?'起充 '+names:d.allMode?'全部地区':'充值渠道'))});
            page.setData({
                total: list.length, visible: list.slice(0,40),
                minTiers: tiers,
                minNames: names,
                payTiers: payTiers,
                payNames: payNames,
                catTiers: catTiers,
                catNames: catNames,
                hasFilter: !!(d.keyword || d.province || d.area || d.pays.length || d.cats.length || d.mins.length || d.cardno || d.cardnoLabel),
            });
            page.buildGroups(list.slice(0,40));
        });
    },

    onReachBottom: function () {
        if (!this._list || this.data.visible.length >= this._list.length) return;
        const rows = this._list.slice(0, this.data.visible.length + 40);
        this.setData({ visible: rows });
        this.buildGroups(rows);
    },

    buildGroups: function (list) {
        const map = {};
        const order = [];
        list.forEach(c => {
            const key = c.province || '其他';
            if (!map[key]) {
                map[key] = { name: key, count:this._sizes[key], items: [] };
                order.push(key);
            }
            map[key].items.push(c);
        });
        const groups = order.map(function (k) { return map[k]; });
        this.setData({ groups: groups });
    },

    focusSearch: function () {
        this.setData({ showInput: true, inputFocus: true });
    },

    onInput: function (e) {
        this.setData({ keyword: e.detail.value });
    },

    applyKeyword: function () {
        const value = this.data.keyword.replace(/[\s-]/g,'');
        const card = /^\d{8,}$/.test(value);
        this._matches = card ? search.matchCardNo(value) : null;
        this.setData({ keyword: card ? '' : this.data.keyword,cardno:'',cardnoLabel:card?'手输号段':'',allMode:false,showInput:false }, this.refresh.bind(this));
    },

    clearKeyword: function () {
        this.setData({ keyword: '', allMode: false }, this.refresh.bind(this));
    },

    clearProvince: function () { this.clearArea(); },
    clearArea: function () {
        this.setData({ province:'', area:'', areaName:'', district:'', countyName:'', subCities:false }, this.refresh.bind(this));
    },

    clearPay: function () {
        this.setData({ pay: '', payName: '' }, this.refresh.bind(this));
    },

    clearCardno: function () {
        this._matches = null;
        this.setData({ cardno: '', cardnoLabel: '' }, this.refresh.bind(this));
    },

    // 起充金额多选筛选
    toggleMinPanel: function () {
        this.setData({ showMinPanel: !this.data.showMinPanel });
    },

    onMinTierTap: function (e) {
        const key = e.currentTarget.dataset.key;
        const tiers = this.data.minTiers.map(function (t) {
            return t.key === key ? { key: t.key, label: t.label, selected: !t.selected } : t;
        });
        const mins = tiers.filter(function (t) { return t.selected; }).map(function (t) { return t.key; });
        const minNames = tiers.filter(function (t) { return t.selected; })
            .map(function (t) { return t.label; }).join('、');
        this.setData({ minTiers: tiers, mins: mins, minNames: minNames, allMode: false }, this.refresh.bind(this));
    },

    // 支付方式多选筛选
    togglePayPanel: function () {
        this.setData({ showPayPanel: !this.data.showPayPanel });
    },

    onPayTierTap: function (e) {
        const key = e.currentTarget.dataset.key;
        const tiers = this.data.payTiers.map(function (t) {
            return t.key === key ? { key: t.key, label: t.label, selected: !t.selected } : t;
        });
        const pays = tiers.filter(function (t) { return t.selected; }).map(function (t) { return t.key; });
        const names = tiers.filter(function (t) { return t.selected; })
            .map(function (t) { return t.label; }).join('、');
        this.setData({ payTiers: tiers, pays: pays, payNames: names, pay: '', payName: '', allMode: false }, this.refresh.bind(this));
    },

    clearPays: function () {
        const tiers = this.data.payTiers.map(function (t) {
            return { key: t.key, label: t.label, selected: false };
        });
        this.setData({ payTiers: tiers, pays: [], payNames: '', pay: '', payName: '' }, this.refresh.bind(this));
    },

    // 渠道分类多选筛选
    toggleCatPanel: function () {
        this.setData({ showCatPanel: !this.data.showCatPanel });
    },

    onCatTierTap: function (e) {
        const key = e.currentTarget.dataset.key;
        const tiers = this.data.catTiers.map(function (t) {
            return t.key === key ? { key: t.key, label: t.label, selected: !t.selected } : t;
        });
        const cats = tiers.filter(function (t) { return t.selected; }).map(function (t) { return t.key; });
        const names = tiers.filter(function (t) { return t.selected; })
            .map(function (t) { return t.label; }).join('、');
        this.setData({ catTiers: tiers, cats: cats, catNames: names, allMode: false }, this.refresh.bind(this));
    },

    clearCats: function () {
        const tiers = this.data.catTiers.map(function (t) {
            return { key: t.key, label: t.label, selected: false };
        });
        this.setData({ catTiers: tiers, cats: [], catNames: '' }, this.refresh.bind(this));
    },

    clearMins: function () {
        const tiers = this.data.minTiers.map(function (t) {
            return { key: t.key, label: t.label, selected: false };
        });
        this.setData({ minTiers: tiers, mins: [], minNames: '' }, this.refresh.bind(this));
    },

    resetAll: function () {
        this._matches = null;
        const tiers = this.data.minTiers.map(function (t) {
            return { key: t.key, label: t.label, selected: false };
        });
        const payTiers = this.data.payTiers.map(function (t) {
            return { key: t.key, label: t.label, selected: false };
        });
        const catTiers = this.data.catTiers.map(function (t) {
            return { key: t.key, label: t.label, selected: false };
        });
        this.setData({
            keyword: '', province: '', area: '', areaName: '', district:'', countyName:'', subCities:false,  pay: '', payName: '',
            cardno: '', cardnoLabel: '',
            mins: [], minTiers: tiers, minNames: '', showMinPanel: false,
            pays: [], payTiers: payTiers, payNames: '', showPayPanel: false,
            cats: [], catTiers: catTiers, catNames: '', showCatPanel: false,
            allMode: true, showInput: false,
        }, this.refresh.bind(this));
    },

    toggleGroup: function () {
        this.setData({ groupMode: !this.data.groupMode });
    },

    goDetail: function (e) {
        const id = e.currentTarget.dataset.id;
        selection.giveDetail(this._list.find(c => String(c.id) === String(id)));
        wx.navigateTo({
            url: '/pages/detail/detail?id=' + encodeURIComponent(id),
            fail: function () { selection.takeDetail(); },
        });
    },
});
