// 按行政区划查找：省 / 地市 / 县区 三级联动（数据源：民政部 2025 年末县级以上区划）
const AREA = require('../data/areas.js');
const search = require('./search.js');

const ALL_PROVINCE = { code: '', name: '全国', short: '' };
const ALL_CITY = { code: '', name: '全省 / 全市', short: '' };
const ALL_COUNTY = { code: '', name: '全部区县', short: '' };

function provinceList() {
    return [ALL_PROVINCE].concat(AREA.provinces);
}

function cityList(pi) {
    if (!pi) return [ALL_CITY];
    const p = AREA.provinces[pi - 1];
    return p ? [ALL_CITY].concat(p.cities) : [ALL_CITY];
}

function countyList(pi, ci) {
    if (!pi || !ci) return [ALL_COUNTY];
    const c = cityList(pi)[ci];
    return (c && c.counties && c.counties.length) ? [ALL_COUNTY].concat(c.counties) : [ALL_COUNTY];
}

// 生成 picker 的三列文本
function columns(sel) {
    const i = sel || [0, 0, 0];
    return [
        provinceList().map(function (x) { return x.name; }),
        cityList(i[0]).map(function (x) { return x.name; }),
        countyList(i[0], i[1]).map(function (x) { return x.name; }),
    ];
}

// 某一列变化时重置下级列
function onColumnChange(sel, col, value) {
    const next = (sel || [0, 0, 0]).slice();
    next[col] = Number(value);
    if (col === 0) {
        next[1] = 0;
        next[2] = 0;
    } else if (col === 1) {
        next[2] = 0;
    }
    return next;
}

// 解析当前选择：越具体的层级优先作为匹配条件
function describe(sel) {
    const i = sel || [0, 0, 0];
    const p = provinceList()[i[0]] || ALL_PROVINCE;
    const city = cityList(i[0])[i[1]];
    const county = countyList(i[0], i[1])[i[2]];

    let areaName = '';
    let label = p.name;
    let level = 'province';
    if (county && county.code) {
        areaName = county.name;
        level = 'county';
        label = p.name + ' · ' + (city ? city.name : '') + ' · ' + county.name;
    } else if (city && city.code) {
        areaName = city.name;
        level = 'city';
        label = p.name + ' · ' + city.name;
    }
    return {
        provinceName: p.name,
        provinceShort: p.short || '',
        areaName: areaName,
        level: level,
        label: label,
    };
}

// 解析最终查询条件：区县在表格中通常没有独立渠道，无匹配时回退到所属地市
function queryOf(sel) {
    const d = describe(sel);
    let areaName = d.areaName;
    let label = d.label;
    // 记录用户实际选的区县名（含直辖市辖区，即使回退到全省也保留，用于重庆按区县过滤）
    let selectedDistrict = d.level === 'city' && areaName && areaName !== '全省 / 全市' ? areaName : '';
    // 直接选地级市(level=city)时，需带上该市下属有独立卡名的县级市
    let subCities = d.level === 'city' && !!areaName;
    if (areaName) {
        let hit = search.hasArea(d.provinceShort, areaName);
        // 区县无独立渠道时回退到所属地市（回退来的不算直接选地级市，不带下属县级市）
        if (!hit && d.level === 'county') {
            const city = cityList(sel[0])[sel[1]];
            if (city && city.code) {
                areaName = city.name;
                label = describe([sel[0], sel[1], 0]).label;
                subCities = false;
                hit = search.hasArea(d.provinceShort, areaName);
            }
        }
        // 直辖市辖区 / 省直辖县级市在表格中按省级收录，回退到全省
        if (!hit && d.level === 'city') {
            const city = cityList(sel[0])[sel[1]];
            if (city && city.code && !city.counties.length) {
                areaName = '';
                label = d.provinceName;
                subCities = false;
            }
        }
    }
    // 金华区县按原表第八条处理，包括有独立号段的义乌。
    const parent = cityList(sel[0])[sel[1]];
    if (d.level === 'county' && parent && parent.name === '金华市') {
        areaName = parent.name; label = d.label;
    }
    return {
        province: d.provinceShort,
        area: areaName,
        label: label,
        provinceName: d.provinceName,
        subCities: subCities,
        countyName: d.level === 'county' ? d.areaName : '', // 回退前选的区县名（用于金华等按区县细分）
        selectedDistrict: selectedDistrict, // 实际选的区县(含直辖市辖区)，用于重庆按区县排除重庆城卡
    };
}

// 按当前选择查询渠道
function searchBySelection(sel, pay) {
    const q = queryOf(sel);
    return search.searchChannels({
        province: q.province,
        area: q.area,
        pays: pay ? [pay] : [], countyName:q.countyName, district:q.selectedDistrict,
    });
}

module.exports = {
    ALL_PROVINCE: ALL_PROVINCE,
    columns: columns,
    onColumnChange: onColumnChange,
    describe: describe,
    queryOf: queryOf,
    searchBySelection: searchBySelection,
    provinceCount: AREA.provinces.length,
};
