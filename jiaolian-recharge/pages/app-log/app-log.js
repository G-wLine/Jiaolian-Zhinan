const search = require('../../utils/search.js');
const cloudData = require('../../utils/cloud-data.js');
const APP_CHANGELOG = [
    'v1.0.39　更新地区、站点和充值渠道，调整卡片信息与制造商识别。',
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
Page({
    data: {
        appChangelog: APP_CHANGELOG,
    },
    onLoad: function () {
        const page = this;
        cloudData.ensureLoaded().then(function(){page.setData({stats:search.getStats()});});
    },
});