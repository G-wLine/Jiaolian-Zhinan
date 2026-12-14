const search = require('../../utils/search.js');
const cloudData = require('../../utils/cloud-data.js');
Page({
    data: {
        stats: {},
    },
    onLoad: function () {
        const page = this;
        cloudData.ensureLoaded().then(function(){page.setData({stats:search.getStats()});});
    },
});