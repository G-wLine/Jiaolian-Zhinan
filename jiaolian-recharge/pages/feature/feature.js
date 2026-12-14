const search = require('../../utils/search.js');
const cloudData = require('../../utils/cloud-data.js');
Page({
    data: {
        _x: 1,
    },
    onLoad: function () {
        const page = this;
        cloudData.ensureLoaded().then(function(){page.setData({stats:search.getStats()});});
    },
});