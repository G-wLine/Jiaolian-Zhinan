// 搜索历史：仅保存在本机，不上传；不限条数，最新在前，相同查询去重
const KEY = 'searchHistory';

function get() {
    try {
        const list = wx.getStorageSync(KEY);
        return Array.isArray(list) ? list : [];
    } catch (e) {
        return [];
    }
}

function add(label, url) {
    if (!label || !url || /cardno=/i.test(url) || /\d{8,}/.test(label.replace(/[\s-]/g,''))) return get();
    try {
        let list = get();
        list = list.filter(function (item) { return item && item.label !== label; });
        list.unshift({ label: label, url: url });
        wx.setStorageSync(KEY, list);
        return list;
    } catch (e) {
        return get();
    }
}

// 删除单条（按 label 精确匹配）
function remove(label) {
    try {
        const list = get().filter(function (item) { return item && item.label !== label; });
        wx.setStorageSync(KEY, list);
        return list;
    } catch (e) {
        return get();
    }
}

function clear() {
    try {
        wx.removeStorageSync(KEY);
    } catch (e) {
        // 存储不可用时忽略
    }
    return [];
}

module.exports = {
    get: get,
    add: add,
    remove: remove,
    clear: clear,
};
