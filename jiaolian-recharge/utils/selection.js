// 仅在两个页面间短暂交接匹配结果，卡号和原始日志不进入路由或本地存储。
let matches = null, detail = null;
module.exports = {
    giveMatches(rows) { matches = rows; },
    takeMatches() { const rows = matches; matches = null; return rows; },
    giveDetail(row) { detail = row; },
    takeDetail() { const row = detail; detail = null; return row; }
};
