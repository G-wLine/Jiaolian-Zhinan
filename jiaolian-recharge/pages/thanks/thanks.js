const search = require('../../utils/search.js');
const cloudData = require('../../utils/cloud-data.js');
const updateLog = require('../../data/update-log.js');
const THANKS = ['民政部国家地名信息库：县级以上行政区划代码（CC0 许可）','全国各地交通卡 / 通卡运营机构：公开发布的充值入口与渠道信息','原始数据整理、纠错与补充的用户（排名不分先后）：' + updateLog.contributors.join('、')];
Page({
    data: {
        thanks: THANKS,
    },
    onLoad: function () {
        const page = this;
        cloudData.ensureLoaded().then(function(){page.setData({stats:search.getStats()});});
    },
});