const {datePair}=require('./city-union');

// PAY.APPY 的 0x15 文件和 PAY.TICL 的余额分开解析，不能拿交通联合卡号推测发卡地。
const brands = {
    '01': '羊城通',
    '11': '广佛通',
    '25': '珠海通',
    '30': '红海通',
    '35': '五邑通',
    '40': '肇庆通',
    '42': '中山通',
    '48': '惠州通',
    '50': '湛江通',
    '51': '汕头',
    '52': '韶州通',
    '53': '河源粤支付',
    '54': '漠江通',
    '55': '清远市民卡',
    '56': '茂城通',
    '57': '嘉应通',
    '59': '榕江通',
    '60': '岭云通',
    '61': '潮州通'
};
const categories = {'0300': '普通卡', '5600': '学生卡', '5900': '旅游日票'};

function readLingnan(card, app, send, done) {
    const basic = app === 'PAY.APPY';
    function parse(response) {
        if (response && response.endsWith('9000')) {
            const data = response.slice(0, -4);
            if (basic && data.length >= 62 && (data.startsWith('FFFFFFFFFFFFFFFF') || /^[0-9]{16}$/.test(data.slice(16,32)))) {
                const no = data.slice(22, 32);
                if (/^[0-9]{10}$/.test(no) && no !== '0000000000') {
                    card.number = no;
                    Object.assign(card,datePair(data,23,27));
                    if (data.length >= 100) card.place = data.slice(98, 100);
                    if (data.length >= 120) card.category = data.slice(116, 120);
                }
            } else if (!basic && /^[0-9A-F]{8}$/.test(data) && data !== 'FFFFFFFF') {
                card.cents = parseInt(data, 16);
            }
        }
        done();
    }
    const meta = {cat:'岭南通', name:app};
    send(basic ? '00B0950046' : '805C000204', function (response) {
        if (basic && /^6C[0-9A-F]{2}$/.test(response)) {
            send('00B09500' + response.slice(2), parse, meta);
        } else parse(response);
    }, meta);
}

function lingnanPage(card) {
    const brand = brands[card.place];
    const code = card.category;
    return {
        nfcCardName: brand ? '岭南通·' + brand : '岭南通',
        nfcCardNo: card.number || '—',
        nfcIssueDate:card.nfcIssueDate||'—', nfcExpiryDate:card.nfcExpiryDate||'—',
        nfcCardType: code ? code + '(' + (categories[code] || '未知卡种') + ')' : '—',
        nfcBalance: card.cents == null ? '—' : '¥' + (card.cents / 100).toFixed(2),
        nfcRemark: '岭南通充值渠道同广州交联',
    };
}

// FeliCa 的 IDm 是芯片号。只有返回同一 IDm、状态正常且包含完整单块时才使用余额。
function octopusPage(idm, ic, block) {
    const kinds = {'0120':'租用版','0224':'销售版','0301':'互通行','0332':'销售版','043b':'全国通'};
    const overdraft = ic === '0120' ? 50 : 35;
    let balance = '—';
    if (ic && block && block.length === 56 && block.startsWith('07' + idm + '000001')) {
        const raw = parseInt(block.slice(24,32), 16);
        balance = 'HK$' + (raw / 10 - overdraft).toFixed(1) + '(透支额度' + overdraft + ')';
    }
    return {
        nfcCardName: '八达通', nfcCardNo: idm,
        nfcCardType: ic ? ic + '(' + (kinds[ic] || '未知卡种') + ')' : '—',
        nfcBalance: balance, nfcRemark: '八达通充值渠道同香港交联',
    };
}

module.exports = { readLingnan, lingnanPage, octopusPage };
