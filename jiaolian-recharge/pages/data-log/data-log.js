const search = require('../../utils/search.js');
const cloudData = require('../../utils/cloud-data.js');
const updateLog = require('../../data/update-log.js');
const DATA_VERSIONS = updateLog.versions.map(function(v){return {version:v.version,lines:v.lines,open:false};});
Page({
    data: {
        dataVersions: DATA_VERSIONS,
    },
    onUnload: function(){clearTimeout(this._highlight);},
    onLoad: function (options={}) {
        require('../../utils/log-focus').focus(this,this.data.dataVersions,options.target,true);
        const page = this;
        cloudData.ensureLoaded().then(function(){page.setData({stats:search.getStats()});});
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