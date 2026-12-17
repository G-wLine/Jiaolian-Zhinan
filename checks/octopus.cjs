const assert = require('node:assert/strict');
const nfc = require('../jiaolian-recharge/utils/nfc');

// 模拟微信只上报 ISO-DEP 的交联卡，同时记录开启 F 的时刻。
async function scan(iin, mode = 'ok') {
    const events = [];
    const ios = mode === 'ios';
    const wallet = '00A4040008A00000063201010500';
    const cardNo = iin && iin + '1234567890';
    let discover, delayed;
    const api = {
        onDiscovered(fn) { discover = fn; }, offDiscovered() {}, stopDiscovery() {},
        startDiscovery(o) {
            o.success();
            if (!ios) {
                discover({ techs: ['nfcF', 'ndef'], id: [1] });
                discover({ techs: ['nfcB', 'isoDep'], id: [3] });
            }
            const techs = mode === 'mixed' ? ['nfcA', 'isoDep', 'nfcF'] : ['isoDep'];
            discover({ techs, id: [2] });
        },
        getIsoDep() {
            return {
                connect(o) { events.push('A'); o.success(); },
                close(o) { events.push('close A'); o.success?.(); },
                transceive(o) {
                    let hex = '6A82';
                    if (nfc.bytesToHex(o.data) === wallet) {
                        events.push('wallet');
                        if (iin) hex = '9F0C1C' + '0'.repeat(22) + cardNo + '20260101203012319000';
                    }
                    const reply = ios
                        ? {data: nfc.hexToBytes(hex.slice(0,-4)).buffer,
                            sw1: parseInt(hex.slice(-4,-2), 16), sw2: parseInt(hex.slice(-2), 16)}
                        : {data: nfc.hexToBytes(hex).buffer};
                    queueMicrotask(() => o.success(reply));
                }
            };
        },
        getNfcF() {
            events.push('F');
            if (mode === 'unsupported') throw new Error('no NFC-F');
            return {
                connect(o) { o.success(); },
                close() { events.push('close F'); },
                transceive(o) {
                    events.push('poll');
                    const reply = () => o.success({data: nfc.hexToBytes('010102030405060708').buffer});
                    if (mode === 'fail') o.fail();
                    else if (mode === 'cancel') { delayed = reply; nfc.stop(); }
                    else if (mode === 'timeout') delayed = reply;
                    else queueMicrotask(reply);
                }
            };
        }
    };
    global.wx = {getNFCAdapter: () => api, getSystemInfoSync: () => ({platform:'android'})};
    try {
        const pending = nfc.readTransitWallet({runtime: {ios}});
        if (mode === 'cancel') {
            await assert.rejects(pending, e => e.cancelled);
        } else {
            const result = await pending;
            assert.equal(result.uid, '02');
            assert.equal(result.cardNo, cardNo);
            const found = (mode === 'ok' || mode === 'mixed') && iin === '31048500';
            assert.equal(result.octopus, found);
            assert.equal(result.octopusIdm, found ? '0102030405060708' : '');
        }
        if (delayed) delayed();
        assert.equal(events[0], 'A');
        const shouldProbe = !ios && iin === '31048500';
        assert.equal(events.filter(x => x === 'F').length, shouldProbe ? 1 : 0);
        if (shouldProbe) {
            const f = events.indexOf('F');
            assert.ok(events.indexOf('wallet') >= 0 && events.indexOf('wallet') < f);
            assert.equal(events[f-1], 'close A');
            assert.deepEqual(events.slice(f+1), mode === 'unsupported' ? [] : ['poll','close F']);
        }
    } finally {
        nfc.stop();
    }
}

module.exports = async function verifyOctopus() {
    for (const iin of [undefined, '31047700', '31048501', '31048599']) await scan(iin);
    for (const mode of ['ok', 'mixed', 'ios', 'fail', 'unsupported', 'cancel', 'timeout']) await scan('31048500', mode);
    console.log('PASS Octopus A/F 11');
};
