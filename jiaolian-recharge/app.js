const dataset = require('./data/channels.js');

App({
    globalData: {
        appName: '交联指南',
        version: dataset.version,
        dataset: dataset,
    },
});
