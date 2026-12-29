const search = require('../../utils/search.js');
const cloudData = require('../../utils/cloud-data.js');
const updateLog = require('../../data/update-log.js');

// 特别鸣谢：名单取自原始表格 AOSP「特别鸣谢（排名不分先后）」，排名不分先后
const THANKS = [
    '民政部国家地名信息库：县级以上行政区划代码（CC0 许可）',
    '全国各地交通卡 / 通卡运营机构：公开发布的充值入口与渠道信息',
    '原始数据整理、纠错与补充的用户（排名不分先后）：' + updateLog.contributors.join('、'),
];

// 小程序更新日志（与数据版本日志分开记录）
const APP_CHANGELOG = [
    'v1.0.39　补充天府通次卡与本地优惠，支持版本日志定位、附件和反馈回执。',
    'v1.0.38　补充绵阳、厦门等地方钱包识别，调整卡名切换和应用目录提示，增加长春城联退网提醒及制造商信息。',
    'v1.0.37　分开识别各银联应用，保留已确认的人社地区和卡类，修正八达通辅助探测，补齐外部入口。',
    'v1.0.34\u3000更新 IIN 表和渠道规则，调整关键词反查和读卡判定顺序，未确定的卡种保留已识别特征。',
    'v1.0.33　按原表核对号段和渠道限制，统一地区、筛选和详情，NFC 日志点击后弹窗显示。',
    'v1.0.32：文案优化，渠道分类重新匹配，两端功能UI对齐，支付宝入口支持直达链接',
    'v1.0.11~v1.0.31：读卡优化',
    'v1.0.6：新增NFC读卡、起充金额查找、渠道一键跳转',
    'v1.0.4~v1.0.5：新增行政区划查找',
    '早期版本：基础查询',
];

// 数据更新日志：完整取自原始表格，每个版本可单独展开
const DATA_VERSIONS = updateLog.versions.map(function (v) {
    return { version: v.version, lines: v.lines, open: false };
});

Page({
    data: {
        stats: {},
        sourceLabel: '正在加载数据…',
        aboutOpen: false,
        featureOpen: false,
        noticeOpen: false,
        thanksOpen: false,
        appLogOpen: false,
        dataLogOpen: false,
        thanks: THANKS,
        appChangelog: APP_CHANGELOG,
        dataVersions: DATA_VERSIONS,
    },

    onLoad: function (options) {
        const page = this;
        // 从首页右上角菜单进入时，只展开指定的一项
        const open = (options && options.open) || '';
        const keyMap = {
            about: 'aboutOpen', feature: 'featureOpen', notice: 'noticeOpen',
            thanks: 'thanksOpen', appLog: 'appLogOpen', dataLog: 'dataLogOpen',
        };
        if (keyMap[open]) {
            const patch = {};
            Object.keys(keyMap).forEach(function (k) { patch[keyMap[k]] = (k === open); });
            this.setData(patch);
        }
        cloudData.ensureLoaded().then(function () {
            page.setData({
                stats: search.getStats(),
                sourceLabel: '本地数据',
            });
        });
    },

    toggleAbout: function () {
        this.setData({ aboutOpen: !this.data.aboutOpen });
    },

    toggleFeature: function () {
        this.setData({ featureOpen: !this.data.featureOpen });
    },

    toggleNotice: function () {
        this.setData({ noticeOpen: !this.data.noticeOpen });
    },

    toggleThanks: function () {
        this.setData({ thanksOpen: !this.data.thanksOpen });
    },

    toggleAppLog: function () {
        this.setData({ appLogOpen: !this.data.appLogOpen });
    },

    toggleDataLog: function () {
        this.setData({ dataLogOpen: !this.data.dataLogOpen });
    },

    toggleVersion: function (e) {
        const version = e.currentTarget.dataset.version;
        const versions = this.data.dataVersions.map(function (v) {
            if (v.version !== version) return v;
            return { version: v.version, lines: v.lines, open: !v.open };
        });
        this.setData({ dataVersions: versions });
    },
});
