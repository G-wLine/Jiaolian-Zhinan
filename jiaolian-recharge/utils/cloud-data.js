// 数据层：纯本地数据（2026-12-09 用户要求关闭云服务，不再读取云数据库）。
// 保留 ensureLoaded/reload/status/errorText 接口供页面调用，行为等同本地加载。
const search = require('./search.js');
const localDataset = require('../data/channels.js');

let loadPromise = null;
let lastSource = 'local';

function errorText(error) {
    if (error && typeof error.message === 'string' && error.message) return error.message;
    if (typeof error === 'string' && error) return error;
    return '数据读取失败';
}

function useLocal() {
    lastSource = 'local';
    return { source: lastSource, channels: localDataset.channels, error: null };
}

function ensureLoaded(force) {
    if (!force && loadPromise) return loadPromise;
    loadPromise = Promise.resolve().then(function () { return useLocal(); });
    return loadPromise;
}

function status() {
    return { source: lastSource, error: '' };
}

function reload() {
    loadPromise = null;
    return ensureLoaded(true);
}

module.exports = {
    ensureLoaded: ensureLoaded,
    reload: reload,
    status: status,
    errorText: errorText,
};
