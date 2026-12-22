const {activationInfo, resetHex} = require('./card-manufacturers');
// iOS 微信自基础库 3.17.5 起支持 ISO-DEP。Android / 鸿蒙保留原有技术探测。
// 1) 读取卡片物理标识（UID）
// 2) 通过 SELECT 交通部电子钱包应用 AID，从 FCI 的 9F0C 标签解析卡号与有效期
const wallets = require('./wallets');
const cityWallet = require('./city-union');
const {sakHex} = require('./cu-face-number');
const pseDirectory = require('./pse-directory');
const localWallets = require('./local-wallets');
let adapter = null;
let discovering = false;
let discoveredHandler = null;
let currentTech = null;
let activeSession = null; // 当前读卡会话，供 stop() 取消超时并 reject

const TUNION_AID = 'A000000632010105';       // 交通部电子钱包应用（MOT_T_EP）
const SELECT_AID_APDU = '00A4040008' + TUNION_AID;

// 多 AID 顺序探测列表：type=aid(SELECT AID) / fid(SELECT FILE by DFI) / raw(固定APDU)
// role=entry(PPSE，解析AID列表) / wallet(交通部钱包，顺便解析卡号) / union(银联，读BIN)
// 顺序（2026-12-10 用户确认）：其他应用(苏州通/羊城通/住建部/澳门通/龙城通/数字人民币) → PPSE → 交通部钱包/现金 → 银联三条 → 最后可选补读 PSE
const PROBE_AIDS = [
    // 苏州通
    { cat: '苏州通', name: 'SUXIN.DDF01', aid: '535558494E2E4444463031', type: 'aid' },
    { cat: '苏州通', name: 'SUXIN.DDF02', aid: '535558494E2E4444463032', type: 'aid' },
    { cat: '苏州通', name: 'SUXIN.DDF03', aid: '535558494E2E4444463033', type: 'aid' },
    { cat: '苏州通', name: 'SUXIN.DDF04', aid: '535558494E2E4444463034', type: 'aid' },
    { cat: '苏州通', name: 'SUXIN.DDF05', aid: '535558494E2E4444463035', type: 'aid' },
    { cat: '深圳通', name: 'AP1.SZT', aid: '4150312E535A54', type: 'aid' },
    { cat: '深圳通', name: 'SZT.WALLET.ENV', aid: '535A542E57414C4C45542E454E56', type: 'aid' },
    { cat: '武汉通', name: 'AP1.WHCTC', aid: '4150312E5748435443', type: 'aid' },
    { cat: '武汉通', name: 'AP1.WHCTCPBOC', aid: '4150312E574843544350424F43', type: 'aid' },
    { cat: '澳门通', name: '澳門通錢包', aid: 'B0C4E954CDA8E558B0FC', type: 'aid' },
    { cat: '深圳通', name: 'PAY.SZT', aid: '5041592E535A54', type: 'aid' },
    // 羊城通
    { cat: '羊城通', name: 'PAY.APPY', aid: '5041592E41505059', type: 'aid' },
    { cat: '羊城通', name: 'PAY.TICL', aid: '5041592E5449434C', type: 'aid' },
    // 住建部AID（只保留无Le，与其他读卡器一致）
    { cat: '住建部', name: '城市一卡通1-无Le', aid: 'A00000000386980701', type: 'aid', noLe: true },
    { cat: '住建部', name: '城市一卡通2-无Le', aid: 'A00000000386980702', type: 'aid', noLe: true },
    { cat: '住建部', name: '城市一卡通3-无Le', aid: 'A00000000386980703', type: 'aid', noLe: true },
    { cat: '住建部', name: '城市一卡通4-无Le', aid: 'A00000000386980704', type: 'aid', noLe: true },
    { cat: '住建部', name: '城市一卡通5-无Le', aid: 'A00000000386980705', type: 'aid', noLe: true },
    // 住建部FID（SELECT FILE by DFI）
    { cat: '住建部', name: 'FID1001', aid: '1001', type: 'fid' },
    { cat: '住建部', name: 'FID1002', aid: '1002', type: 'fid' },
    { cat: '住建部', name: 'FID1003', aid: '1003', type: 'fid' },
    { cat: '住建部', name: 'FID1004', aid: '1004', type: 'fid' },
    { cat: '住建部', name: 'FID1005', aid: '1005', type: 'fid' },
    // 澳门通
    { cat: '澳门通', name: 'AMTJAVACARD', aid: '414D544A41564143415244', type: 'aid' },
    { cat: '澳门通', name: '澳门通钱包', aid: 'B0C4C3C5CDA8C7AEB0FC', type: 'aid' },
    { cat: '澳门通', name: '澳门通积分', aid: 'B0C4C3C5CDA8BBFDB7D6', type: 'aid' },
    // 龙城通
    { cat: '龙城通', name: 'MOT.INTERCITY01', aid: '4D4F542E494E544552434954593031', type: 'aid' },
    { cat: '龙城通', name: 'MOT.INTERCITY02', aid: '4D4F542E494E544552434954593032', type: 'aid' },
    { cat: '龙城通', name: 'MOT.INTERCITY03', aid: '4D4F542E494E544552434954593033', type: 'aid' },
    { cat: '龙城通', name: 'MOT.INTERCITY04', aid: '4D4F542E494E544552434954593034', type: 'aid' },
    { cat: '龙城通', name: 'MOT.INTERCITY05', aid: '4D4F542E494E544552434954593035', type: 'aid' },
    // 数字人民币
    { cat: '数字人民币', name: 'e-CNY', aid: 'A00000087249000000', type: 'aid' },
    // PPSE 入口探测（解析卡内支持的应用列表，用于识别"假应用"=PPSE列出但实际SELECT选不到）
    { cat: 'PPSE', name: 'PPSE', aid: '325041592E5359532E4444463031', type: 'aid', role: 'entry' },
    // 交通部钱包（顺便解析卡号，合并原第37步）
    { cat: 'TUnion', name: '交通部电子钱包', aid: 'A000000632010105', type: 'aid', role: 'wallet' },
    { cat: 'TUnion', name: '交通部电子现金', aid: 'A000000632010106', type: 'aid' },
    // 银联三条（带Le，算1种金融应用，分别显示子类型）—— 放最后（2026-12-10 用户确认）
    { cat: '金融', name: '银联准贷记', aid: 'A000000333010103', type: 'aid', role: 'union' },
    { cat: '金融', name: '银联贷记', aid: 'A000000333010102', type: 'aid', role: 'union' },
    { cat: '金融', name: '银联借记', aid: 'A000000333010101', type: 'aid', role: 'union' },
];
function selectAidApdu(aid, noLe) {
    const len = aid.length / 2;
    return '00A40400' + ('0' + len.toString(16)).slice(-2).toUpperCase() + aid + (noLe ? '' : '00');
}
function selectFidApdu(fid) {
    return '00A4000002' + fid.toUpperCase();
}

// 社保 SSSE 应用：选 SSSE + 读 SFI 05 发卡机构数据文件（用于人社卡判断与异地发卡区划修正）
const SELECT_SSSE_APDU = '00A404000F7378312E73682EC9E7BBE1B1A3D5CF00';
function readSfi05Apdu(recordNo) {
    return '00B2' + ('0' + recordNo.toString(16).toUpperCase()).slice(-2) + '2C00';
}

function bytesToHex(bytes) {
    if (!bytes) return '';
    const arr = new Uint8Array(bytes);
    let s = '';
    for (let i = 0; i < arr.length; i++) {
        let h = arr[i].toString(16);
        if (h.length === 1) h = '0' + h;
        s += h.toUpperCase();
    }
    return s;
}

function hexToBytes(hex) {
    const clean = String(hex || '').replace(/[^0-9a-fA-F]/g, '');
    const out = new Uint8Array(Math.floor(clean.length / 2));
    for (let i = 0; i < out.length; i++) {
        out[i] = parseInt(clean.substr(i * 2, 2), 16);
    }
    return out;
}

// 仅对已知不满足条件的版本提前降级。系统信息缺失时尝试设备实际接口。
function runtime() {
    function info(key) {
        try { return wx[key]() || {}; } catch (e) { return {}; }
    }
    const device = info('getDeviceInfo'), app = info('getAppBaseInfo');
    const legacy = device.platform && device.system && app.SDKVersion ? {} : info('getSystemInfoSync');
    const ios = String(device.platform || legacy.platform || '').toLowerCase() === 'ios';
    const sdk = String(app.SDKVersion || legacy.SDKVersion || '');
    const system = String(device.system || legacy.system || '');
    const model = String(device.model || legacy.model || '');
    let reason = '';
    if (ios) {
        const os = system.match(/(?:iOS\s*)?(\d+)/i);
        const ver = sdk.match(/^(\d+)\.(\d+)(?:\.(\d+))?/);
        const oldSDK = ver && (+ver[1] < 3 || (+ver[1] === 3 &&
            (+ver[2] < 17 || (+ver[2] === 17 && +(ver[3] || 0) < 5))));
        // SE 名称跨代复用，只有机型代号明确时才据此拦截。
        if ((os && +os[1] < 13) || /^iPhone\s*[1-6](?:s|c)?(?:\s*Plus)?(?:\s*<|$)/i.test(model) ||
            /^iPhone[1-8],\d+$/i.test(model)) {
            reason = '读卡需要 iPhone 7 或更新机型及 iOS 13 及以上系统。';
        } else if (oldSDK) {
            reason = '当前基础库为 ' + sdk + '，读卡需要 3.17.5 或更高版本，请更新微信。';
        } else if (typeof wx.getNFCAdapter !== 'function') {
            reason = '当前微信环境未提供 NFC 接口，请更新微信或使用真机。';
        }
    }
    return { ios, sdk, system, model, reason };
}

// 仅处理扫描启动阶段的特定报错，不能把服务拒绝误报为卡片未贴紧。
function discoveryRejected(err) {
    const msg = typeof err === 'string' ? err : err && (err.errMsg || err.message);
    return /startDiscovery\s*:\s*fail\s+function cannot run on service/i.test(msg || '');
}

// 诊断只记录运行环境和接口状态，不包含账号、AppID、标签或 APDU 数据。
function discoveryReport(env, err) {
    let base = {}, mini = {};
    try { base = wx.getAppBaseInfo() || {}; } catch (e) {}
    if (!base.version) { try { base = wx.getSystemInfoSync() || base; } catch (e) {} }
    try { mini = wx.getAccountInfoSync().miniProgram || {}; } catch (e) {}
    const channel = {develop:'开发版',trial:'体验版',release:'正式版'}[mini.envVersion] || '版本环境未知';
    function capability(name) {
        try {
            const value = wx.canIUse(name);
            return value === true ? '是' : value === false ? '否' : '未知';
        } catch (e) { return '未知'; }
    }
    const code = err && typeof err.errCode === 'number' ? ' (' + err.errCode + ')' : '';
    return [
        'NFC 启动检查 · ' + channel + (mini.version ? ' ' + mini.version : ''),
        [env.model, env.system, '微信 ' + (base.version || '未知'), 'SDK ' + (env.sdk || '未知')].filter(Boolean).join(' / '),
        'canIUse  getNFCAdapter=' + capability('getNFCAdapter') +
            '  NFCAdapter.startDiscovery=' + capability('NFCAdapter.startDiscovery'),
        '正常流程  startDiscovery:fail function cannot run on service' + code,
    ].join('\n');
}

function errorInfo(err, ios) {
    if (discoveryRejected(err)) return '微信未能启动 NFC 扫描。请先测试扫描启动，无需贴卡。也可直接输入卡面号段。';
    if (ios) {
        if (err && err.tip) return err.tip;
        const detail = (err && (err.errMsg || err.message)) || '';
        if (/cancel|取消/i.test(detail)) return '已取消系统扫描，可以重新读取。';
        if (/timeout|timed out|超时/i.test(detail) || (err && err.errCode === -2)) return '读卡超时，请将卡片贴近 iPhone 顶部后重试。';
        if (err && [13000,13001].includes(err.errCode)) return '当前设备或微信环境无法使用 NFC。';
        if (err && err.errCode === 13019) return '未获得 NFC 授权，请检查微信权限。';
        if (err && err.errCode === 13021) return '上一次扫描尚未结束，请稍后重新读取。';
        if (err && err.errCode === 13024) return 'iPhone 仅支持读取 ISO-DEP 卡片。';
        return '未能完成读卡，请将实体卡贴紧 iPhone 顶部并保持不动，再试一次。' +
            (err && err.errCode != null ? '（' + err.errCode + '）' : '');
    }

    const code = err && err.errCode;
    const map = {
        13000: '设备不支持 NFC',
        13001: '请先开启手机 NFC 开关',
        13019: '未获得 NFC 授权',
        13010: 'NFC 读取失败，请重试',
        13011: 'APDU 参数无效',
        13013: '未扫描到卡片，请贴近后重试',
        13014: '当前卡片技术不支持该操作',
        13015: '无法获取卡片技术',
        13016: '连接卡片失败',
        13017: '卡片读写失败',
        13021: 'NFC 扫描已启动',
        13022: '标签已连接',
        13023: '标签未连接',
        13024: '当前卡片技术不支持该功能',
        '-2': '读卡超时，请将卡片贴近手机背部重试',
        '-3': '此卡不含交通部电子钱包应用',
    };
    if (map[code]) return map[code];
    if (err && err.errMsg) return err.errMsg;
    return 'NFC 读取失败，请重试';
}

// 只从完整的 TLV 字段取值。嵌套模板、长长度和截断处理与 CardSignals.kt 一致。
function fields(hex, tags, direct=false) {
    const body = String(hex || '').toUpperCase().replace(/9000$/, '');
    const result = [];
    function walk(start, end, depth) {
        if (depth > 8) return;
        let pos = start;
        function byte() {
            if (pos + 2 > end) return -1;
            const n = Number('0x' + body.slice(pos, pos + 2));
            pos += 2;
            return isNaN(n) ? -1 : n;
        }
        while (pos < end) {
            const begin = pos;
            const first = byte();
            if (first < 0) return;
            if (first === 0 || first === 255) continue;
            if ((first & 31) === 31) {
                let part;
                do { part = byte(); if (part < 0) return; } while (part >= 128);
            }
            const tag = body.slice(begin, pos);
            let len = byte();
            if (len >= 128) {
                if (len !== 129 && len !== 130) return;
                const count = len - 128;
                len = 0;
                for (let i = 0; i < count; i++) {
                    const part = byte();
                    if (part < 0) return;
                    len = len * 256 + part;
                }
            }
            const stop = pos + 2 * len;
            if (len < 0 || stop > end) return;
            if (direct || tags.includes(tag)) result.push({tag, value:body.slice(pos, stop)});
            if (!direct && (first & 32)) walk(pos, stop, depth + 1);
            pos = stop;
        }
        return true;
    }
    if (!walk(0, body.length, 0) && direct) result.push({tag:'ERR',value:''});
    return result;
}
function extractAidFromFci(hex) {
    const aid = fields(hex, ['84','4F']).find(x => x.value.length >= 8 && x.value.length <= 32);
    return aid ? aid.value : '';
}

// 根据 AID 判定归类：住建部 / 交通部 / 澳门通 / 其他
// FID 探测项的 fallbackCat 是「住建部」(FID1001-1005归属)，若响应 AID 是澳门通必须识别出来，
// 否则会被误算到住建部（澳门通FID对应的AID是澳门通）。
function catOfAid(aid, fallbackCat) {
    if (!aid) return fallbackCat || '住建部';
    const a = aid.toUpperCase();
    if (/^A0000000038698/.test(a)) return '住建部';
    if (/^A0000006320101/.test(a)) return '交通部';
    // 澳门通 AID：AMTJAVACARD / 澳门通钱包 / 澳门通积分
    if (a.indexOf('414D544A41564143415244') === 0
        || a.indexOf('B0C4C3C5CDA8C7AEB0FC') === 0
        || a.indexOf('B0C4C3C5CDA8BBFDB7D6') === 0) return '澳门通';
    return fallbackCat || '住建部'; // 其他/未知 AID 沿用原归类
}

// 每个银联应用单独取前缀，不留存原始金融数据。
function extractPanFromFci(hex) {
    for (const item of fields(hex, ['9F0C'])) {
        const data = item.value;
        if (data.length < 8) continue;
        let ascii = '';
        for (let i = 0; i < Math.min(16, data.length); i += 2) {
            const b = parseInt(data.slice(i, i + 2), 16);
            if (b < 48 || b > 57) break;
            ascii += String.fromCharCode(b);
        }
        if (ascii.length >= 6) return ascii;
        const digits = data.match(/[0-9]{6,8}/);
        if (digits) return digits[0];
    }
    return '';
}
function extractPanFromRecord(hex) {
    if (!hex || !hex.endsWith('9000')) return '';
    const values = fields(hex,['5A','57']);
    for (const tag of ['5A','57']) {
        for (const entry of values) {
            const v = entry.value;
            if (entry.tag !== tag || v.length > 38) continue;
            const digits = tag === '5A' ? v.replace(/F$/, '') : v.slice(0, Math.max(0, v.indexOf('D')));
            if (/^[0-9]{12,19}$/.test(digits)) return digits.slice(0,8);
        }
    }
    return '';
}

// READ RECORD APDU：00 B2 <记录号> <SFI<<3|4> 00。SFI=1 → P2=0C
function readRecordApdu(recordNo, sfi) {
    return '00B2' + ('0' + recordNo.toString(16).toUpperCase()).slice(-2)
        + ('0' + (((sfi || 1) << 3) | 4).toString(16).toUpperCase()).slice(-2) + '00';
}

// READ BINARY：00 B0 <偏移高> <偏移低> <长度>。管理信息文件FID=0017，60字节。
function readBinaryApdu(offset, len) {
    return '00B0' + ('0' + ((offset || 0) >> 8).toString(16).toUpperCase()).slice(-2)
        + ('0' + ((offset || 0) & 0xff).toString(16).toUpperCase()).slice(-2)
        + ('0' + (len || 0).toString(16).toUpperCase()).slice(-2);
}
// READ BINARY 带SFI：P1 = 0x80 | SFI，P2 = 偏移。管理信息文件SFI=0x17。
function readBinaryBySfiApdu(sfi, offset, len) {
    return '00B0' + ('0' + (0x80 | (sfi || 0)).toString(16).toUpperCase()).slice(-2)
        + ('0' + (offset || 0).toString(16).toUpperCase()).slice(-2)
        + ('0' + (len || 0).toString(16).toUpperCase()).slice(-2);
}
// 解析管理信息文件(JT/T 978.2-2023 表B.39)：字节9-10=互通卡种(0001互通/0000非互通)，字节11=卡种类型(01普通/02学生/03老人/04爱心/05军人/96巡检)
function parseManagementFile(hex) {
    const s = String(hex || '').toUpperCase();
    if (s.slice(-4) !== '9000') return null;
    const data = s.slice(0, -4);
    if (data.length < 22) return null; // 至少11字节
    return {
        provinceCode: data.slice(8,12), cityCode: data.slice(12,16),
        interchange: data.substr(16, 4), // 字节9-10 (0-based 16)
        cardType: data.substr(20, 2),    // 字节11 (0-based 20)
    };
}

// INITIALIZE FOR PURCHASE(JT/T 978.2-2023 表C.99)：80 50 01 02 0B <11字节数据> 0F
// 数据=密钥索引(1)+交易金额(4)+终端机编号(6)。仅初始化不发DEBIT，不扣款。
// 响应15字节(表C.101)：余额4+脱机序号2+透支限额3+密钥索引1+算法标识DPK1+伪随机数4。
const INIT_PURCHASE_APDU = '805001020B' + '01' + '00000000' + '000000000000' + '0F';
function parseInitPurchaseAlg(hex) {
    const s = String(hex || '').toUpperCase();
    if (s.slice(-4) !== '9000') return '';
    const data = s.slice(0, -4);
    if (data.length < 22) return ''; // 至少11字节(算法标识在第11字节)
    return data.substr(20, 2); // 字节11 算法标识(DPK): 00国际/04国密
}

function parseWalletFci(hex) {
    const s = String(hex || '').toUpperCase();
    const sw = s.slice(-4);
    if (sw !== '9000') return null;
    const idx = s.indexOf('9F0C');
    if (idx < 0) return null;
    const len = parseInt(s.substr(idx + 4, 2), 16);
    if (!len || len < 28) return null;
    const meta = s.substr(idx + 6, len * 2);
    if (meta.length < 56) return null;

    // 结构：0x0 卡类型(1) | 0x2 发卡地(2) | 0xA 卡号(10 BCD) | 0x14 签发日期(4) | 0x18 到期日期(4)
    const cardNoBcd = meta.substr(20, 20);
    const issue = meta.substr(40, 8);   // YYYYMMDD (BCD)
    const expiry = meta.substr(48, 8);  // YYYYMMDD (BCD)

    function fmtDate(bcd) {
        if (!/^\d{8}$/.test(bcd)) return '';
        return bcd.substr(0, 4) + '-' + bcd.substr(4, 2) + '-' + bcd.substr(6, 2);
    }

    // DF00 算法指示（实测）：DF000100=国际，DF000101=国密，DF000102=双算法。
    // DF00 后固定跟 01，末位才是算法值。直接全局搜 DF0001XX，避免 TLV 嵌套遍历漏读。
    let algorithm = '';
    const dfm = s.match(/DF0001([0-9A-F]{2})/);
    if (dfm) algorithm = dfm[1];

    // DF11 发卡机构特殊数据元(JT/T 978.2-2023)：SELECT钱包FCI的可选标签，32字节。
    // 字节20=卡种类型(01普通/02学生/03老人/04爱心/05军人/96巡检/97-C8保留/其他自定义)，
    // 字节21=卡状态字，字节30-31=互通卡种(0001互通卡/0000非互通卡)。
    let cardType = '', cardStatus = '', interchangeType = '';
    // 标准C.5：9F0C数据 byte9=应用类型标识(非卡种!)，byte10=应用启用标识(00未启用/01启用)。
    // 启用标识优先从这里读(实卡FCI多无DF11)；cardStatus变量名沿用。
    if (meta.length >= 20) cardStatus = meta.substr(18, 2); // byte10 (0-based 9) → hex offset 18
    const d11 = s.indexOf('DF11');
    if (d11 >= 0) {
        const d11len = parseInt(s.substr(d11 + 4, 2), 16);
        const d11data = s.substr(d11 + 6, (d11len || 0) * 2);
        if (d11data.length >= 64) {
            cardType = d11data.substr(38, 2);       // 字节20 (0-based 19)
            if (!cardStatus) cardStatus = d11data.substr(40, 2); // 字节21，仅当9F0C未读到时兜底
            interchangeType = d11data.substr(58, 4); // 字节30-31 (0-based 29)
        }
    }

    // DF69 SM算法具备指示器(JT/T 978.2-2023 表A.1)：应用选择返回，1字节，00国际算法/01国密算法。
    let df69 = '';
    const i69 = s.indexOf('DF69');
    if (i69 >= 0) df69 = s.substr(i69 + 6, 2);
    // 9F63 产品标识信息(表A.1)：16字节。字节1-8发卡机构代码，字节9产品标识位(位8市民卡/位7军人卡/位6积分卡/位5交通卡/位4社保卡/位3学生卡/位2航空卡/位1公共缴费)。
    let productId = '';
    const i63 = s.indexOf('9F63');
    if (i63 >= 0) {
        const l63 = parseInt(s.substr(i63 + 4, 2), 16);
        if (l63 >= 16) productId = s.substr(i63 + 6, 32);
    }

    return {
        issuer: /^\d{8}/.test(meta) ? meta.slice(0,8) : '',
        cardNo: cardNoBcd.replace(/^0+/, ''),
        issueDate: fmtDate(issue),
        expiryDate: fmtDate(expiry),
        algorithm: algorithm,
        df69: df69,
        productId: productId,
        cardType: cardType,
        cardStatus: cardStatus,
        interchangeType: interchangeType,
        raw: meta,
    };
}

function denied(err) {
    return !!err && /securityexception|access denied|permission denied|not allowed|forbidden|权限|禁止访问|拒绝访问|无权访问/i.test(err.errMsg || err.message || String(err));
}
// 从 PPSE/PSE 的 FCI 响应中提取所有 AID（TLV 标签 4F）
// 返回大写 hex AID 数组
function parsePseAids(hex) {
    if (!hex || !hex.endsWith('9000')) return [];
    return fields(hex,['4F']).map(x => x.value);
}

// 解析 SFI05 记录的 TLV，找标签 01（应用城市代码）与 04（初始化机构编号，12字节）
// 返回 { cityCode, issueAreaCode, initAreaCode } 或 null
// 标签04 的 Value 12 字节：字节1-5发卡机构标识、字节6-8发卡地区区划(BCD)、字节9-11初始化机构区划(BCD)
function parseSsseRecord(hex) {
    const s = String(hex || '').toUpperCase().replace(/[^0-9A-F]/g, '');
    if (s.length < 4) return null;
    // 响应末尾 4 位为状态字，9000 为成功
    const sw = s.slice(-4);
    if (sw !== '9000') return null;
    const data = s.slice(0, -4);
    let out = null;
    let i = 0;
    while (i + 4 <= data.length) {
        const tag = data.substr(i, 2); i += 2;
        let len = parseInt(data.substr(i, 2), 16); i += 2;
        // 长长度字段（0x81/0x82）
        if (len === 0x81) { if (i+2 > data.length) break; len = parseInt(data.substr(i, 2), 16); i += 2; }
        else if (len === 0x82) { if (i+4 > data.length) break; len = parseInt(data.substr(i, 4), 16); i += 4; }
        if (i + len * 2 > data.length) break;
        const value = data.substr(i, len * 2); i += len * 2;
        if (tag === '01' && value.length >= 6 && !(out && out.cityCode)) {
            out = out || {};
            out.cityCode = value.substr(0, 6); // 应用城市代码（前3字节 BCD）
        } else if (tag === '04' && len === 12 && value.length === 24 && !(out && out.issueAreaCode)) {
            out = out || {};
            out.issueAreaCode = value.substr(10, 6); // 字节6-8：发卡地区行政区划代码（BCD）
            out.initAreaCode = value.substr(16, 6);  // 字节9-11：初始化机构所在地行政区划代码（BCD）
        }
    }
    return out;
}

// 通过 SELECT AID 读取交通部电子钱包卡号与有效期
function readTransitWallet(options) {
    options = options || {};
    let currentApduMeta = {}; // 当前APDU的分类/含义，供onApdu回调标注「发送」那行
    return new Promise(function (resolve, reject) {
        const env = options.runtime || runtime();
        const ios = env.ios;
        if (env.reason) { reject({ tip:env.reason, unavailable:true }); return; }
        if (activeSession || discovering) stop();
        try {
            adapter = wx.getNFCAdapter();
        } catch (e) {
            reject(discoveryRejected(e) ? e : { errCode:13000, unavailable:true });
            return;
        }
        const api = adapter;
        if (!api || typeof api.startDiscovery !== 'function' || typeof api.onDiscovered !== 'function' ||
            (ios && typeof api.getIsoDep !== 'function')) {
            reject({ errCode:13000, unavailable:true });
            return;
        }
        // 已发现卡片和本次会话已结束是两种状态。贴卡后仍可取消和超时。
        let claimed = false, settled = false, timer = null;
        let isoConnected = false, cachedTech = null;
        let started = false;
        function note(name) {
            if (typeof options.onApdu === 'function') {
                try { options.onApdu('', '', null, { cat:'系统', name, info:true }); } catch (e) {}
            }
        }
        function cleanup() {
            clearTimeout(timer);
            if (discoveredHandler === onDiscovered) discoveredHandler = null;
            try { api.offDiscovered(onDiscovered); } catch (e) {}
            const tech = cachedTech;
            cachedTech = null;
            currentTech = null;
            isoConnected = false;
            try { if (tech) tech.close({}); } catch (e) {}
            discovering = false;
            try { if (started) api.stopDiscovery({}); } catch (e) {}
        }
        function fail(err) {
            if (settled) return;
            settled = true;
            if (ios && err && !err.cancelled) {
                note('读卡结束 ' + (err.errCode || '') + ' ' + (err.errMsg || err.message || err.tip || ''));
            }
            // 启动被明确拒绝，未建立系统扫描。只解绑本次监听，避免再调用被拒绝的停止接口。
            if (!claimed && !discovering && discoveryRejected(err)) started = false;
            cleanup();
            activeSession = null;
            reject(err || { errCode:13010 });
        }
        function cancel() {
            fail({ errCode:-1, cancelled:true, errMsg:'用户取消读卡' });
        }
        activeSession = { cancel };

        // IsoDep 重连：关掉旧连接并清标志，让下一次 transceive 重新 connect。
        // 用于读交联(probeAids前)和读社保(readSsseInfo前)：部分卡需先断开旧上下文再重连才能选到应用。
        function reconnectIsoDep(cb) {
            if (settled) return;
            // iOS 关闭 IsoDep 可能结束系统会话，整次贴卡只连接一次。
            if (ios) { cb(); return; }
            const old = cachedTech;
            cachedTech = null;
            isoConnected = false;
            currentTech = null;
            if (!old || typeof old.close !== 'function') { cb(); return; }
            try { old.close({ success: cb, fail: cb }); } catch (e) { cb(); }
        }

        // iOS 返回独立的 sw1、sw2。统一为原有解析器接收的 R-data + SW1 + SW2。
        function transceive(apduHex, cb, meta, depth=0, prefix='') {
            if (settled) return;
            const apduMeta = meta || currentApduMeta || {};
            let replied = false;
            function reply(hex, err) {
                if (settled || replied) return;
                replied = true;
                if(!err && hex && apduHex.startsWith('00') && depth<4){
                    const sw=hex.slice(-4), le=sw.slice(-2);
                    if(sw.startsWith('61')) return transceive('00C00000'+le,cb,apduMeta,depth+1,prefix+hex.slice(0,-4));
                    if(/^6C..$/.test(hex) && (apduHex.length===10 || apduHex.startsWith('00A4'))){
                        const noLe=apduHex.length>10 && apduHex.length===10+parseInt(apduHex.slice(8,10),16)*2;
                        return transceive((noLe?apduHex:apduHex.slice(0,-2))+le,cb,apduMeta,depth+1,prefix);
                    }
                }
                if(!err && hex && prefix) hex=prefix+hex;
                if (options.onApdu) {
                    const hidden = String(apduMeta.name||'').startsWith('交通记录') || apduMeta.cat === '金融' || apduHex === INIT_PURCHASE_APDU || apduHex.startsWith('00B085') || (apduMeta.cat==='PSE' && apduHex.startsWith('00B2'));
                    const visible = hidden && hex ? '[已隐藏]' + hex.slice(-4) : (hex || '');
                    try { options.onApdu(apduHex, visible, err, apduMeta); } catch (e) {}
                }
                if (ios && err && apduMeta.cat!=='PSE' && !(apduMeta.cat==='金融' && denied(err))) {
                    const detail = err.errMsg || err.message || '';
                    // 应用不存在等卡片状态字属于正常探测。系统会话中断不能当成未命中。
                    if (err.tip || [13000,13013,13016,13019,13023].includes(err.errCode) ||
                        (err.errCode === 13017 && /^(FID100[12]|交通部电子现金)$/.test(apduMeta.name)) ||
                        /cancel|timeout|timed out|disconnect|connection lost|tag lost|invalidated|取消|断开|超时|移开/i.test(detail) ||
                        apduMeta.name === '交通部电子钱包') {
                        fail(err);
                        return;
                    }
                }
                if (!settled) cb(hex, err);
            }
            function send(tech) {
                if (settled) return;
                currentTech = tech;
                try {
                    tech.transceive({
                        data: hexToBytes(apduHex).buffer,
                        success: function (res) {
                            if (settled) return;
                            let hex = bytesToHex(res && res.data);
                            const valid = n => Number.isInteger(n) && n >= 0 && n <= 255;
                            if (res && valid(res.sw1) && valid(res.sw2)) {
                                hex += bytesToHex([res.sw1,res.sw2]);
                            } else if (ios) {
                                reply(null,{ tip:'微信未返回完整的卡片状态字，请更新微信后重试。' });
                                return;
                            }
                            reply(hex,null);
                        },
                        fail: function (err) { reply(null,err || { errCode:13017 }); },
                    });
                } catch (e) { reply(null,e); }
            }
            try {
                if (!cachedTech) {
                    try { cachedTech = api.getIsoDep(); } catch (e) {}
                    if (!cachedTech && !ios) { try { cachedTech = api.getNfcA(); } catch (e) {} }
                }
                const tech = cachedTech;
                if (!tech || typeof tech.transceive !== 'function') {
                    if (ios && apduMeta.cat!=='PSE') fail({ errCode:13024 });
                    else reply(null,{ errCode:13015 });
                    return;
                }
                if (isoConnected) { send(tech); return; }
                function connected() {
                    if (settled) return;
                    isoConnected = true;
                    send(tech);
                }
                tech.connect({
                    success: connected,
                    fail: function (err) {
                        if (settled) return;
                        if (ios && (!err || err.errCode !== 13022)) {
                            if (apduMeta.cat==='PSE') reply(null,err || { errCode:13016 });
                            else fail(err || { errCode:13016 });
                            return;
                        }
                        connected();
                    },
                });
            } catch (e) {
                if (ios) fail(e);
                else reply(null,{ errCode:13015 });
            }
        }

        // 读社保 SSSE：选应用 → 逐条读 SFI05 记录 → 解析 TLV；6A82/失败表示非人社卡
        function readSsseInfo(cb) {
            // 读社保前先 IsoDep 重连：探完一批 AID 后卡片停在别的 ADF，重连才能选到 SSSE
            reconnectIsoDep(function () {
            currentApduMeta = { cat: '社保', name: '选SSSE应用' };
            transceive(SELECT_SSSE_APDU, function (selHex, selErr) {
                // 原始响应收集，供读卡完成页显示/调试
                const raw = { select: String(selHex || '').toUpperCase(), selectErr: selErr ? (selErr.errMsg || String(selErr)) : '', records: [] };
                const doneSsse = function (present) {
                    raw.select = String(selHex || '').toUpperCase();
                    cb(present ? {
                        present: true, cityCode: '', issueAreaCode: '', initAreaCode: '', raw: raw
                    } : { present: false, raw: raw });
                };
                if (selErr) { doneSsse(false); return; }
                const sw = String(selHex || '').toUpperCase().slice(-4);
                if (sw === '6A82' || sw !== '9000') { doneSsse(false); return; } // 非人社卡
                const found = { present: true, cityCode: '', issueAreaCode: '', initAreaCode: '', raw: raw };
                let rec = 1;
                function next() {
                    if (rec > 10) { cb(found); return; }
                    currentApduMeta = { cat: '社保', name: '读社保记录' + rec };
                    transceive(readSfi05Apdu(rec), function (hex, err) {
                        const h = String(hex || '').toUpperCase();
                        const rsw = h.slice(-4);
                        raw.records.push({ no: rec, hex: h, sw: rsw, err: err ? (err.errMsg || String(err)) : '' });
                        if (!err) {
                            if (rsw === '6A82' || rsw === '6A83' || rsw !== '9000') { cb(found); return; }
                            const parsed = parseSsseRecord(hex);
                            if (parsed) {
                                if (parsed.cityCode && !found.cityCode) found.cityCode = parsed.cityCode;
                                if (parsed.issueAreaCode && !found.issueAreaCode) found.issueAreaCode = parsed.issueAreaCode;
                                if (parsed.initAreaCode && !found.initAreaCode) found.initAreaCode = parsed.initAreaCode;
                            }
                        } else { cb(found); return; }
                        rec++;
                        next();
                    });
                }
                next();
            });
            });
        }

        // 探测：按 PROBE_AIDS 顺序逐条发 APDU，逐条回调调试窗。
        // role=entry(PPSE/PSE)：解析返回 AID 列表供后续「列表命中」标记；
        // role=wallet(交通部钱包)：顺便解析卡号/有效期，避免主流程重复 SELECT。
        function readPseLast(done) {
            const direct=hex=>fields(hex+'9000',[],true);
            let retried=false;
            const sel=pseDirectory.SELECT_PSE;
            function retryOrFinish(partial=[]) {
                // iOS 的系统扫描会话不能靠关闭 IsoDep 原地重建。
                if(ios || retried) {done(partial);return;}
                retried=true;
                reconnectIsoDep(read);
            }
            function read() {
                if(settled) return;
                transceive(sel,(hex)=>{
                    if(!hex||hex.length<4) {retryOrFinish();return;}
                    if(!hex.endsWith('9000')) {done([]);return;}
                    const sfi=pseDirectory.sfi(hex,direct);
                    if(!sfi) {done([]);return;}
                    const aids=new Set();
                    function record(n) {
                        if(n>16) {done([...aids]);return;}
                        transceive(pseDirectory.recordCommand(n,sfi),(r)=>{
                            if(!r||r.length<4) {retryOrFinish([...aids]);return;}
                            if(!r.endsWith('9000')) {done([...aids]);return;}
                            pseDirectory.recordAids(r,direct).forEach(a=>aids.add(a));
                            record(n+1);
                        },{cat:'PSE',name:'目录记录 '+n});
                    }
                    record(1);
                },{cat:'PSE',name:'选择 PSE'});
            }
            read();
        }
        function probeAids(sak, cb) {
            const results = [];
            let supportedAids = [];
            let walletInfo = null, lingnan = null;
            const extra = localWallets.create(transceive, fields, INIT_PURCHASE_APDU,sak);
            function emit(row) {
                results.push(row);
                if (options.onProbe) { try { options.onProbe(row); } catch (e) {} }
            }
            let i = 0;
            function next() {
                if (i >= PROBE_AIDS.length) {
                    const complete = () => {
                        if (settled) return;
                        readPseLast(pseAids=>{
                            if (!settled) cb(results, supportedAids, walletInfo, lingnan, extra.city, extra.local, extra.sz, pseAids);
                        });
                    };
                    complete();
                    return;
                }
                const item = PROBE_AIDS[i++];
                // PPSE 入口探测前、银联应用探测前先 IsoDep 重连：
                // 前面探完一批 AID 后卡片可能停在某个 ADF，不重连会导致 PPSE/银联 SELECT 失败(6A82)。
                function sendItem() {
                const inList = supportedAids.indexOf(item.aid.toUpperCase()) >= 0;
                const apdu = item.type === 'raw' ? item.aid
                    : item.type === 'fid' ? selectFidApdu(item.aid)
                    : selectAidApdu(item.aid, item.noLe);
                currentApduMeta = { cat: item.cat, name: item.name };
                transceive(apdu, function (hex, err) {
                    let sw = String(hex || '').slice(-4).toUpperCase();
                    if (item.role==='union' && (err || !/^[69][0-9A-F]{3}$/.test(sw) ||
                        (sw==='9000' && /^6F/i.test(hex) && fields(hex,[],true).some(f=>f.tag==='ERR')))) sw='ERR';
                    const present = !err && sw === '9000';
                    let raw = (inList ? '[列表命中] ' : '') + String(hex || '') + (err ? ' ' + (err.errMsg || err) : '');
                    if (item.role === 'entry' && present) {
                        const list = parsePseAids(hex);
                        supportedAids = supportedAids.concat(list);
                        raw = '支持' + list.length + '个应用: ' + list.join(',') + ' | ' + String(hex || '').slice(-40);
                    } else if (item.role === 'wallet' && present) {
                        walletInfo = parseWalletFci(hex);
                        if (walletInfo) raw += ' | 卡号=' + walletInfo.cardNo + (walletInfo.algorithm ? ' | DF00算法=' + walletInfo.algorithm : '');
                    }
                    // 银联应用：从响应的9F0C提取卡号BIN，用于广州/深圳按银行细分；
                    const pan = (item.role === 'union' && present) ? extractPanFromFci(hex) : '';
                    if (item.role === 'union') raw = '[已隐藏]' + sw;
                    // FID 命中：按响应FCI里的AID动态判定归属（住建部/交通部），提取不到默认住建部
                    let outCat = item.cat;
                    let outName = item.name, subAidForCat = '';
                    if (item.type === 'fid' && present) {
                        const fidAid = extractAidFromFci(hex);
                        subAidForCat = fidAid || '';
                        outCat = catOfAid(fidAid, item.cat);
                        outName = item.name + (fidAid ? '(' + fidAid + ')' : '');
                        raw += ' | FID响应AID=' + (fidAid || '无') + ' → ' + outCat;
                        // FID 的 AID+归类也进调试窗（onApdu），供开发者模式查看
                        if (typeof options.onApdu === 'function') {
                            try { options.onApdu('', '', null, { cat: 'FID归类', name: item.name + ' → ' + (fidAid || '无') + ' (' + outCat + ')', info: true }); } catch (e) {}
                        }
                    }
                    const doEmit = function (panVal) {
                        emit({
                            cat: outCat, name: outName, aid: item.aid,
                            subAid: subAidForCat,
                            directory: item.role==='entry' && present ? hex : '',
                            cashResponse:item.aid==='A000000632010106' && present ? hex : '',
                            denied: item.role==='union' && (denied(err) || ['ERR','6982','6985','6986'].includes(sw)),
                            sw: sw || (err ? 'ERR' : ''), present: present,
                            pan: panVal || pan,
                            raw: raw,
                        });
                        next();
                    };
                    // 交通部钱包命中：按标准读管理信息文件(SFI=0x17) → READ BINARY 60字节，
                    // 取字节9-10互通卡种、字节11卡种类型(FCI的DF11可选，实卡多无，故从这里读)。
                    // 注意SELECT命令标准只支持P1=04按AID选应用，不能按FID选文件(6A86)，故直接用READ BINARY带SFI。
                    const emitRow = async function (panVal) {
                        if (present && ['武汉通','深圳通','苏州通','住建部','龙城通','澳门通'].includes(item.cat)) {
                            const resume = () => { if (!settled) doEmit(panVal); };
                            extra.application(hex, item.type==='fid'?'':item.aid, item.name).then(resume,resume);
                            return;
                        }
                        if (present && item.cat === '羊城通') {
                            if (!lingnan) lingnan = {};
                            wallets.readLingnan(lingnan, item.name, transceive, () => doEmit(panVal));
                            return;
                        }
                        if (item.role === 'wallet' && present) {
                            currentApduMeta = {cat:'TUnion',name:'交通部公共应用信息SFI15'};
                            const file=await new Promise(resolve=>transceive(readBinaryBySfiApdu(0x15,0,30),
                                (r,e)=>resolve(e?'':cityWallet.body(r || '',30))));
                            if (settled) return;
                            const selectedInfo=(fields(hex,['9F0C'])[0]||{}).value||'';
                            if (!walletInfo && file) walletInfo=parseWalletFci('9F0C1E'+file+hex);
                            else if (walletInfo && walletInfo.cardNo && file && selectedInfo.length>=56 &&
                                cityWallet.part(file,10,20).replace(/^0+/,'')===walletInfo.cardNo) {
                                for(const [date,offset,label] of [['issueDate',20,'启用日期'],['expiryDate',24,'有效日期']]) {
                                    const reason=cityWallet.walletDateConflict(selectedInfo,file,offset,label);
                                    if(reason) {
                                        walletInfo[date+'Conflict']=reason;
                                        walletInfo[date]='未核实';
                                    }
                                }
                            }
                            currentApduMeta = { cat: 'TUnion', name: '读管理信息文件SFI17' };
                            transceive(readBinaryBySfiApdu(0x17, 0, 0), function (binHex, binErr) {
                                const mgmt = parseManagementFile(binHex);
                                if (walletInfo) {
                                    if (mgmt) {
                                        walletInfo.provinceCode = mgmt.provinceCode;
                                        walletInfo.cityCode = mgmt.cityCode;
                                        walletInfo.cardType = mgmt.cardType;
                                        walletInfo.interchangeType = mgmt.interchange;
                                        raw += ' | 管理信息: 卡种类型=' + mgmt.cardType + ',互通卡种=' + mgmt.interchange;
                                    } else {
                                        // 读失败：显示该APDU实际状态字(如6A82)，不再留空
                                        const sw = binErr ? 'ERR' : String(binHex || '').slice(-4).toUpperCase();
                                        if (sw !== '9000') {
                                            walletInfo.managementError = true;
                                            walletInfo.cardType = sw || 'ERR';
                                            walletInfo.interchangeType = sw || 'ERR';
                                        }
                                        raw += ' | 管理信息读失败: ' + sw;
                                    }
                                }
                                // 查询可用余额、组合信息，再复用原先的一次初始化读取 DPK。
                                const query = (cmd,name) => new Promise(resolve =>
                                    transceive(cmd, h=>resolve(h||''), {cat:'TUnion',name}));
                                async function readAmounts() {
                                    if(walletInfo) walletInfo.trips=await require('./trips').read(query).catch(()=>['交易记录未读到']);
                                    if(settled)return;
                                    const bal = await query('805C000204','交联可用余额');
                                    const full = await query('805C050210','交联余额及透支信息');
                                    if(settled) return;
                                    currentApduMeta = {cat:'TUnion',name:'初始化消费取算法标识'};
                                    transceive(INIT_PURCHASE_APDU, function (initHex, initErr) {
                                    if(walletInfo) walletInfo.balance=cityWallet.amount(bal,full,initHex,true);
                                    const alg = parseInitPurchaseAlg(initHex);
                                    if (walletInfo) {
                                        if (alg) {
                                            walletInfo.df69 = alg; // 算法标识显示改用8050的DPK
                                            raw += ' | 算法标识(DPK)=' + alg;
                                        } else {
                                            const sw = initErr ? 'ERR' : String(initHex || '').slice(-4).toUpperCase();
                                            if (sw !== '9000') walletInfo.df69 = sw || 'ERR';
                                            raw += ' | 算法标识读失败: ' + sw;
                                        }
                                    }
                                    doEmit(panVal);
                                    });
                                }
                                readAmounts();
                            });
                        } else { doEmit(panVal); }
                    };
                    // 银联应用：FCI无9F0C PAN时，READ RECORD读记录1~3提取5A/57的PAN兜底(判银行BIN)。
                    if (item.role === 'union' && present && !pan) {
                        let rec = 1;
                        const tryRead = function () {
                            if (rec > 3) { emitRow(''); return; }
                            currentApduMeta = { cat: '金融', name: '读银联记录' + rec };
                            transceive(readRecordApdu(rec, 1), function (rHex, rErr) {
                                const got = rErr ? '' : extractPanFromRecord(rHex);
                                if (got) {
                                    raw += ' | 补读记录已识别前缀';
                                    emitRow(got);
                                } else { rec++; tryRead(); }
                            });
                        };
                        tryRead();
                    } else {
                        emitRow('');
                    }
                });
                }
                // PPSE / 银联探测前先重连 IsoDep，避免沿用前一条 ADF 上下文导致 SELECT 失败
                if(item.name==='银联准贷记'){
                    const resume=()=>{if(!settled) reconnectIsoDep(sendItem);};
                    extra.fallback(walletInfo?.cardNo||'',!!lingnan).then(resume,resume);
                } else if (item.role === 'entry' || item.role === 'union') reconnectIsoDep(sendItem);
                else sendItem();
            }
            extra.start().then(next,next);
        }

        // 即使没有交通联合钱包，选中岭南通后也要静默补读 NFC-F。
        function finishTransit(result) {
            if (settled) return;
            if (ios || !localWallets.needsF(result)) {
                finish(result);
                return;
            }
            // 关闭 A、连接 F 和 Polling 共用补读时限，任何一步无响应都保留交联结果。
            clearTimeout(timer);
            timer = setTimeout(function () { finishOctopus(result); }, 5000);
            reconnectIsoDep(function () {
                if (!settled) probeOctopus(result);
            });
        }

        function finishOctopus(result) {
            if (settled) return;
            const tech = cachedTech;
            cachedTech = currentTech = null;
            try { if (tech) tech.close({}); } catch (e) {}
            finish(result);
        }

        function probeOctopus(result) {
            const noteFeliCa = function (msg) {
                if (options && typeof options.onApdu === 'function') {
                    try { options.onApdu('', '', null, { cat: '八达通', name: 'FeliCa探测: ' + msg, info: true }); } catch (e) {}
                }
            };
            let nfcf;
            try { nfcf = api.getNfcF(); } catch (e) { noteFeliCa('getNfcF异常'); finishOctopus(result); return; }
            if (!nfcf) { noteFeliCa('getNfcF返回空'); finishOctopus(result); return; }
            cachedTech = currentTech = nfcf;
            // FeliCa POLLING: 00 06 00 80 08 00 00（八达通官方小程序实测命令，System Code 0x0880）
            const poll = [0x00, 0x06, 0x00, 0x80, 0x08, 0x00, 0x00];
            const pollHex = bytesToHex(poll);
            const emitApdu = function (apduHex, respHex, err, name, logStatus) {
                if (options && typeof options.onApdu === 'function') {
                    try { options.onApdu(apduHex, respHex, err, { cat: '八达通', name: name, logStatus }); } catch (e) {}
                }
            };
            const emitProbe = function (name, sw, present, raw) {
                if (options.onProbe) {
                    try { options.onProbe({ cat: '八达通', name: name, aid: '', sw: sw, present: present, raw: raw }); } catch (e) {}
                }
            };
            const doneProbe = function (idm, ok, ic) {
                emitProbe('八达通Polling', ok ? '9000' : '6A82', ok, ok ? ('IDm=' + idm) : '未响应/非八达通');
                result.octopus = ok;
                result.octopusIdm = ok ? idm : '';
                if (ok) result.octopusPage = wallets.octopusPage(idm, ic);
                if (!ok || !ic || settled) { finishOctopus(result); return; }
                // 与 Android 读取同一余额块。沿用本次 F 会话和原超时，失败保留 A 端和芯片号。
                const cmd = '001006' + idm + '011701018000';
                try {
                    nfcf.transceive({
                        data: hexToBytes(cmd).buffer,
                        success: function (r) {
                            if (settled) return;
                            const b = new Uint8Array((r && r.data) || []);
                            const block = bytesToHex(b[0] === b.length ? b.slice(1) : b);
                            result.octopusPage = wallets.octopusPage(idm, ic, block);
                            finishOctopus(result);
                        },
                        fail: () => finishOctopus(result),
                    });
                } catch (e) { finishOctopus(result); }
            };
            // connect 成功/失败都照样发 POLLING：onDiscovered 里卡片已激活，FeliCa 有时无需 connect 即可 transceive
            const pollFailed = function () {
                if (settled) return;
                emitApdu(pollHex, '', { errMsg: 'FeliCa POLL失败' }, '八达通Polling');
                doneProbe('', false);
            };
            const tryPoll = function () {
                if (settled) return;
                try {
                    nfcf.transceive({
                        data: new Uint8Array(poll).buffer,
                        success: function (r) {
                            if (settled) return;
                            const b = new Uint8Array((r && r.data) || []);
                            // 部分接口返回包含长度字节的完整帧。
                            const offset = b.length >= 10 && b[0] === b.length ? 1 : 0;
                            const ok = b.length >= offset + 9 && b[offset] === 0x01;
                            const idm = bytesToHex(b.slice(offset + 1, offset + 9));
                            emitApdu(pollHex, bytesToHex(b), null, '八达通Polling', ok ? '←' : 'ERR');
                            const ic = b.length >= offset + 17 ? bytesToHex(b.slice(offset+9, offset+11)).toLowerCase() : '';
                            doneProbe(idm, ok, ic);
                        },
                        fail: pollFailed,
                    });
                } catch (e) { pollFailed(); }
            };
            try {
                nfcf.connect({ success: tryPoll, fail: tryPoll });
            } catch (e) { pollFailed(); }
        }

        function readSak(res,done) {
            const provided=sakHex(res && (res.sak != null ? res.sak : res.tag && res.tag.sak));
            if(provided || ios || typeof api.getNfcA!=='function') {done(provided);return;}
            let tech;
            try {tech=api.getNfcA();} catch (_) {done('');return;}
            if(!tech || typeof tech.getSak!=='function') {done('');return;}
            let finished=false;
            const finish=value=>{
                if(finished) return;
                finished=true;
                clearTimeout(timer);
                if(!settled) done(sakHex(value));
            };
            const timer=setTimeout(()=>finish(null),250);
            try {tech.getSak({success:r=>finish(r&&r.sak),fail:()=>finish(null)});}
            catch (_) {finish(null);}
        }

        function readResetInfo(res,done) {
            const fromEvent=activationInfo(res);
            if(fromEvent || typeof api.getIsoDep!=='function') {done(fromEvent);return;}
            let tech;
            try {tech=api.getIsoDep();} catch (_) {done('');return;}
            // Some runtimes supply only APDU access: don't send a command or infer from UID.
            const getter=tech && (typeof tech.getHistoricalBytes==='function' ? tech.getHistoricalBytes :
                (typeof tech.getHiLayerResponse==='function' ? tech.getHiLayerResponse : null));
            if(!getter) {done('');return;}
            let answered=false;
            const finishReset=value=>{
                if(answered) return;
                answered=true;
                clearTimeout(watch);
                if(!settled) done(value);
            };
            const watch=setTimeout(()=>finishReset(''),250);
            try {
                const returned=getter.call(tech,{success:r=>finishReset(activationInfo(r)||resetHex(r&&r.data)||resetHex(r)),fail:()=>finishReset('')});
                const bytes=activationInfo(returned)||resetHex(returned);
                if(bytes) finishReset(bytes);
            } catch (_) {finishReset('');}
        }

        function onDiscovered(res) {
            if (settled || claimed) return;
            // 微信按系统发现标签。跳过明确的 B 和纯 F，兼容只上报 ISO-DEP 的设备。
            if (!ios && res && Array.isArray(res.techs)) {
                const types = api.tech || {};
                const hasTech = name => res.techs.some(t => t != null &&
                    (t === types[name] || String(t).toLowerCase() === name.toLowerCase()));
                if (!hasTech('nfcA') && (hasTech('nfcB') || (hasTech('nfcF') && !hasTech('isoDep')))) return;
            }
            claimed = true;
            const uid = bytesToHex(res && res.id);
            // 调试窗第一行显示设备系统信息 + 本次贴卡 techs（排查八达通FeliCa探测入口）
            if (options && typeof options.onApdu === 'function') {
                let sysInfo = '';
                try {
                    const si = ios ? { platform:'ios', system:env.system, model:env.model, SDKVersion:env.sdk } : wx.getSystemInfoSync();
                    sysInfo = [si.platform, si.system, si.model, 'SDK' + (si.SDKVersion || '')].filter(Boolean).join(' / ');
                } catch (e) { sysInfo = '系统信息读取失败'; }
                const techs = (res && Array.isArray(res.techs) && res.techs.join(',')) || '无';
                let techEnum = '';
                try {
                    const t = (adapter && adapter.tech) || {};
                    techEnum = ' tech枚举{nfcF:' + t.nfcF + ',isoDep:' + t.isoDep + ',nfcA:' + t.nfcA + '}';
                } catch (e) { techEnum = ' tech枚举读取失败'; }
                try { options.onApdu('', '', null, { cat: '系统', name: sysInfo + ' | techs: ' + techs + techEnum, info: true }); } catch (e) {}
            }
            if (options.onCard) options.onCard(uid);

            // 先读 SSSE，再探测交联钱包和其他应用，最后按岭南通应用或香港 IIN 决定是否补读 F。
            readResetInfo(res, resetInfo => {
                note('复位信息：' + (resetInfo || '未知'));
                readSak(res,sak=>readSsseInfo(function (ssse) {
                    reconnectIsoDep(function () {
                        probeAids(sak, function (probes, pseAids, info, lingnan, cityUnion, local, shenzhen, pseDirectoryAids) {
                            const result = {
                                uid: uid, resetInfo,
                                ssse: ssse || null,
                                lingnan, cityUnion, local, shenzhen, balance:info && info.balance,trips:info && info.trips,
                                octopus: false,
                                octopusIdm: '',
                                probes: probes,
                                pseAids: pseAids || [],
                                pseDirectoryAids: pseDirectoryAids || [],
                            };
                            if (!info) {
                                result.ssseOnly = !!(ssse && ssse.present);
                                result.noWallet = true;
                                finishTransit(result);
                                return;
                            }
                            finishTransit(Object.assign(result, {
                                cardNo: info.cardNo, issuer: info.issuer || '',
                                provinceCode:info.provinceCode||'', cityCode:info.cityCode||'',
                                issueDate: info.issueDate,
                                expiryDate: info.expiryDate,
                                issueDateConflict:info.issueDateConflict||'',
                                expiryDateConflict:info.expiryDateConflict||'',
                                algorithm: info.algorithm || '',
                                df69: info.df69 || '',
                                productId: info.productId || '',
                                cardType: info.cardType || '',
                                cardStatus: info.cardStatus || '',
                                interchangeType: info.interchangeType || '',
                                managementError: !!info.managementError,
                                raw: info.raw,
                            }));
                        });
                    });
                }));
            });
        }

        function finish(result) {
            if (settled) return;
            settled = true;
            clearTimeout(timer);
            // iOS 必须释放系统扫描面板。其他平台保留原有的手动关闭方式。
            if (ios) cleanup();
            activeSession = null;
            resolve(result);
        }

        if (ios) note([env.system,env.model,'SDK ' + env.sdk,'ISO-DEP'].filter(Boolean).join(' / '));
        discoveredHandler = onDiscovered;
        try {
            api.onDiscovered(onDiscovered);
            started = true;
            // 系统面板打开中、等待贴卡和读取中均受同一超时保护。
            timer = setTimeout(function () { fail({ errCode:-2 }); }, ios ? 60000 : (options.timeout || 20000));
            api.startDiscovery({
                success: function () {
                    if (settled) {
                        if (!activeSession && !discovering) { try { api.stopDiscovery({}); } catch (e) {} }
                        return;
                    }
                    discovering = true;
                    if (ios) note('已启动系统扫描');
                    if (options.onReady) options.onReady();
                },
                fail: function (err) { fail(err); },
            });
        } catch (e) { fail(e); }
    });
}

// 仅读取 UID（兼容旧路径）
function start(options) {
    options = options || {};
    return new Promise(function (resolve, reject) {
        if (!wx || !wx.getNFCAdapter) {
            reject({ errCode: 13000, errMsg: '当前微信版本不支持 NFC' });
            return;
        }
        try { adapter = wx.getNFCAdapter(); } catch (e) {
            reject({ errCode: 13000, errMsg: '当前设备不支持 NFC' });
            return;
        }
        let done = false;
        let timer = null;
        function cleanup() {
            if (timer) { clearTimeout(timer); timer = null; }
            try { if (discoveredHandler) { adapter.offDiscovered(discoveredHandler); discoveredHandler = null; } } catch (e) {}
            try {
                if (discovering) { adapter.stopDiscovery({}); discovering = false; }
            } catch (e) {}
        }
        function onDiscovered(res) {
            if (done) return;
            done = true;
            const uid = bytesToHex(res && res.id);
            cleanup();
            if (!uid) { reject({ errCode: 13010, errMsg: '未能读取卡片标识' }); return; }
            resolve({ uid: uid, techs: (res && res.techs) || [] });
        }
        discoveredHandler = onDiscovered;
        adapter.onDiscovered(discoveredHandler);
        adapter.startDiscovery({
            success: function () {
                discovering = true;
                if (options.onReady) options.onReady();
                timer = setTimeout(function () {
                    if (done) return;
                    done = true;
                    cleanup();
                    reject({ errCode: -2, errMsg: '读卡超时，请将卡片贴近手机背部重试' });
                }, options.timeout || 20000);
            },
            fail: function (err) {
                if (done) return;
                done = true;
                cleanup();
                reject(err || { errCode: 13010 });
            },
        });
    });
}

function stop() {
    // 先取消当前读卡会话：清超时timer并reject(用户取消)，避免超时回调触发错误弹层
    if (activeSession) {
        try { activeSession.cancel(); } catch (e) {}
        activeSession = null;
    }
    if (!adapter) return;
    try { if (discoveredHandler) { adapter.offDiscovered(discoveredHandler); discoveredHandler = null; } } catch (e) {}
    try { if (currentTech) { currentTech.close({}); currentTech = null; } } catch (e) {}
    try {
        if (discovering) { adapter.stopDiscovery({}); discovering = false; }
    } catch (e) {}
}

module.exports = {
    directFields: hex => fields(hex+"9000",[],true),
    runtime: runtime,
    discoveryRejected, discoveryReport,
    start: start,
    readTransitWallet: readTransitWallet,
    parseWalletFci: parseWalletFci,
    parseSsseRecord: parseSsseRecord,
    SELECT_SSSE_APDU: SELECT_SSSE_APDU,
    readSfi05Apdu: readSfi05Apdu,
    stop: stop,
    bytesToHex: bytesToHex,
    hexToBytes: hexToBytes,
    errorInfo: errorInfo,
    TUNION_AID: TUNION_AID,
    SELECT_AID_APDU: SELECT_AID_APDU,
};
