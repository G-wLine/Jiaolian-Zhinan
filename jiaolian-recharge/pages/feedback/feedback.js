const api = require('../../utils/issue-feedback');
const media = require('../../utils/issue-media');
const receiptStore = require('../../utils/issue-receipt');

Page({
    data: {
        title: '', body: '', publicId: '', contact: '', contactPlatform: '', extraContacts: [], source: 'search_results',
        contactPlatforms: ['微信','QQ','邮箱','手机号','Telegram','Signal','WhatsApp','企业微信','钉钉'],
        confirmation: false, busy: false, retry: false, status: '', number: 0, feedbackId: '', issueUrl: '',
        files: [], picking: false, previewVideo: '', receiptId: '', receiptError: false,
        checking: false, issueListUrl: api.ISSUE_PREFIX.slice(0, -1)
    },

    onLoad: function () {
        this.setData(api.draft());
        this.loadReceipt();
        const event = this.getOpenerEventChannel && this.getOpenerEventChannel();
        if (event) event.on('issueDraft', ({ title, body, source }) => {
            if (this.data.busy || this.data.confirmation || this._submission) return;
            if (['recharge_channel','search_results','fare_info'].includes(source)) this.setData({ title, body, source });
        });
    },

    loadReceipt: function () {
        const saved = receiptStore.read();
        this.setData({ receiptId: saved.receipt ? saved.receipt.requestId : '', receiptError: !!saved.error });
    },

    clearAfterWarning: function () {
        const requestId = this.data.receiptId;
        if (!requestId || this.data.busy || this.data.checking) return;
        wx.showModal({
            title: '清除本机回执？',
            content: '请先核对 CNB。清除只删除本机编号，不会取消之前的提交；若原反馈已经生成 Issue，再提交可能重复。',
            confirmText: '确认清除',
            success: result => {
                if (!result.confirm || this._unloaded || this.data.checking || this.data.receiptId !== requestId) return;
                if (!receiptStore.clear(requestId)) {
                    this.loadReceipt();
                    return this.setData({ status: '未能清除该回执，未发送新反馈。' });
                }
                this.resetAttempt();
                this.setData({ receiptId: '', receiptError: false, confirmation: false, retry: false,
                    status: '本机回执已清除，没有发送新反馈。' });
            }
        });
    },

    checkReceipt: function () {
        const id = this.data.receiptId;
        if (!id || this._unloaded || this.data.busy || this.data.checking) return;
        this.setData({ checking: true, status: '' });
        const fail = () => {
            if (!this._unloaded && this.data.receiptId === id) this.setData({ checking: false,
                status: '暂未查到可核实的结果，已保留原回执。可以稍后再查，或在 CNB Issues 用反馈编号核对。' });
        };
        try {
            wx.request({
                url: api.ENDPOINT + '/status/' + id, method: 'GET', timeout: 10000, dataType: 'json',
                header: { accept: 'application/json' },
                success: response => {
                    if (this._unloaded || this.data.receiptId !== id) return;
                    const payload = response.data || {};
                    if (response.statusCode !== 200 || payload.feedbackId !== id) return fail();
                    if (payload.state === 'created' && Number.isSafeInteger(payload.number) && payload.number > 0)
                        return this.confirmReceipt(id, payload.number);
                    if (payload.state === 'rejected') {
                        const cleared = receiptStore.clear(id);
                        this.resetAttempt();
                        this.setData({ checking: false, receiptId: cleared ? '' : id, confirmation: false, retry: false,
                            status: cleared ? '已核实：原反馈被拒绝，没有创建 Issue。' : '已核实原反馈被拒绝，但未能清除本机回执。' });
                        return;
                    }
                    fail();
                },
                fail
            });
        } catch (_) { fail(); }
    },

    confirmReceipt: function (feedbackId, number) {
        const cleared = receiptStore.clear(feedbackId);
        this.resetAttempt();
        this.setData({ busy: false, checking: false, retry: false, receiptId: cleared ? '' : feedbackId,
            status: cleared ? '' : 'Issue 已确认，但未能清除本机回执。', number, feedbackId,
            issueUrl: api.ISSUE_PREFIX + number, title: '', body: '', contact: '', contactPlatform: '', extraContacts: [], publicId: '', files: [], previewVideo: '' });
    },

    onInput: function (e) {
        const key = e.currentTarget.dataset.field;
        if (!this.data.busy && !this.data.confirmation && !this._submission && !this.data.receiptId && !this.data.receiptError &&
            ['title','body','publicId','contact','contactPlatform'].includes(key)) this.setData({ [key]: e.detail.value });
    },

    onUnload: function () {
        this._unloaded = true;
        if (this._uploadTask && typeof this._uploadTask.abort === 'function') this._uploadTask.abort();
    },

    canEditMedia: function () {
        return !this.data.busy && !this.data.confirmation && !this.data.picking && !this._submission &&
            !this.data.receiptId && !this.data.receiptError;
    },

    addMedia: function () {
        if (!this.canEditMedia() || this.data.files.length >= media.MAX_FILES) return;
        if (typeof wx.chooseMedia !== 'function') return this.setData({ status: '当前微信不支持选取附件，请更新微信。' });
        this.setData({ picking: true, status: '' });
        const remaining = media.MAX_FILES - this.data.files.length;
        try {
            wx.chooseMedia({
                count: remaining, mediaType: ['image','video'], sourceType: ['album'], sizeType: ['original'],
                success: ({ tempFiles }) => {
                    const picked = Array.isArray(tempFiles) ? tempFiles.slice(0, remaining) : [];
                    Promise.all(picked.map(media.inspect)).then(inspected => {
                        if (this._unloaded) return;
                        const accepted = inspected.filter(Boolean);
                        this.setData({ files: this.data.files.concat(accepted), picking: false,
                            status: picked.length > accepted.length ? '部分附件格式不支持、无法读取或超过大小限制。' : '' });
                    });
                },
                fail: err => {
                    if (!this._unloaded) this.setData({ picking: false, status: /cancel|取消/i.test(String(err && err.errMsg))
                        ? '' : '无法读取相册，请检查权限后重试。' });
                }
            });
        } catch (_) { this.setData({ picking: false, status: '无法打开相册。' }); }
    },

    removeMedia: function (e) {
        if (!this.canEditMedia()) return;
        const index = Number(e.currentTarget.dataset.index);
        if (!Number.isInteger(index) || index < 0 || index >= this.data.files.length) return;
        this.setData({ files: this.data.files.filter((item, i) => i !== index), previewVideo: '', status: '' });
    },

    previewMedia: function (e) {
        if (this.data.busy) return;
        const index = Number(e.currentTarget.dataset.index);
        const item = this.data.files[index];
        if (!item) return;
        if (typeof wx.previewMedia === 'function') {
            wx.previewMedia({ current: index, sources: this.data.files.map(file => ({ url: file.path, type: file.kind })),
                fail: () => this.previewOne(item) });
        } else this.previewOne(item);
    },

    previewOne: function (item) {
        if (this._unloaded || this.data.busy) return;
        if (item.kind === 'video') this.setData({ previewVideo: item.path });
        else wx.previewImage({ current: item.path, urls: this.data.files.filter(file => file.kind === 'image').map(file => file.path) });
    },

    closeVideo: function () { this.setData({ previewVideo: '' }); },

    canEditContact: function() {
        return !this.data.confirmation && !this.data.busy && !this._submission;
    },
    chooseContactPlatform: function(e) {
        if (!this.canEditContact()) return;
        const label=e.currentTarget.dataset.platform;
        const index=e.currentTarget.dataset.index;
        if (!this.data.contactPlatforms.includes(label)) return;
        if (index===undefined) this.setData({contactPlatform:label});
        else if(Number.isInteger(index)&&this.data.extraContacts[index]) {
            this.setData({['extraContacts['+index+'].platform']:label});
        }
    },
    addContact: function() {
        if(!this.canEditContact()) return;
        this._nextContactId=(this._nextContactId||0)+1;
        this.setData({extraContacts:this.data.extraContacts.concat({id:this._nextContactId,platform:'',account:''})});
    },
    removeContact: function(e) {
        if(!this.canEditContact()) return;
        const index=e.currentTarget.dataset.index;
        if(Number.isInteger(index)) this.setData({extraContacts:this.data.extraContacts.filter((_,i)=>i!==index)});
    },
    onExtraContactInput: function(e) {
        if(!this.canEditContact()) return;
        const {index,field}=e.currentTarget.dataset;
        if(Number.isInteger(index)&&this.data.extraContacts[index]&&['platform','account'].includes(field)) {
            this.setData({['extraContacts['+index+'].'+field]:e.detail.value});
        }
    },

    preview: function () {
        if (this.data.busy || this.data.picking || this._submission || this.data.receiptId || this.data.receiptError) return;
        const fields = {};
        for (const key of ['title','body','publicId','contact','contactPlatform']) fields[key] = (this.data[key] || '').trim();
        const error = api.validate(fields.title, fields.body, fields.publicId, fields.contact, fields.contactPlatform);
        const extra = this.data.extraContacts.map(row=>({id:row.id,platform:row.platform.trim(),account:row.account.trim()}));
        const extraError=extra.map(row=>api.validate(fields.title,fields.body,fields.publicId,row.account,row.platform)).find(Boolean);
        if (error || extraError) return this.setData({ status: error || extraError });
        this.setData(Object.assign(fields, { confirmation: true, status: '', previewVideo: '', extraContacts:extra }));
    },

    edit: function () {
        if (!this.data.busy && !this._submission) this.setData({ confirmation: false, status: '' });
    },

    submit: function () {
        if (this._unloaded || this.data.busy || this.data.checking || !this.data.confirmation || this.data.number) return;
        const current = receiptStore.read();
        if (current.error || (current.receipt && (!this._submission || current.receipt.requestId !== this._submission.requestId))) {
            this.loadReceipt();
            return this.setData({ confirmation: false, status: '未发送新反馈；请先核对尚未确认的回执。' });
        }
        this.setData({ busy: true, status: '', previewVideo: '' });
        if (this._submission) return this.sendWithAttachments();
        api.makeRequestId(requestId => {
            if (this._unloaded) return;
            const { title, body, publicId, contact, contactPlatform, extraContacts, source } = this.data;
            this._submission = { requestId, title, body, publicId, contact, source, platform: api.PLATFORM };
            if (contactPlatform) this._submission.contactPlatform = contactPlatform;
            const pairs=extraContacts.filter(row=>row.account).map(row=>[row.platform,row.account]);
            if(pairs.length) this._submission.contacts=JSON.stringify(pairs);
            this._confirmedMedia = this.data.files.map(file => Object.assign({}, file));
            this._uploadedIds = [];
            this._finalPayload = null;
            this._finalUncertain = false;
            this.sendWithAttachments();
        }, () => {
            if (!this._unloaded) this.setData({ busy: false, status: '无法生成反馈编号，请更新微信后再试；未发送。' });
        });
    },

    resetAttempt: function () {
        this._submission = null;
        this._confirmedMedia = null;
        this._uploadedIds = null;
        this._finalPayload = null;
        this._finalUncertain = false;
    },

    sendWithAttachments: function () {
        if (this._unloaded || !this._submission) return;
        const submission = this._submission;
        if (this._finalPayload) return this.send(this._finalPayload);
        const i = this._uploadedIds.length;
        if (i === this._confirmedMedia.length) {
            this._finalPayload = i ? Object.assign({}, submission, { attachments: this._uploadedIds.slice() }) : submission;
            return this.send(this._finalPayload);
        }
        this.setData({ status: '正在上传附件 ' + (i + 1) + '/' + this._confirmedMedia.length + '…' });
        const retry = msg => {
            if (!this._unloaded && this._submission === submission) this.setData({ busy: false, retry: true,
                status: msg + ' 已成功的附件不会重复上传，请用原内容重试。' });
        };
        try {
            this._uploadTask = media.upload(submission.requestId, i, this._confirmedMedia[i], {
                done: id => {
                    if (this._unloaded || this._submission !== submission) return;
                    this._uploadedIds.push(id);
                    this.sendWithAttachments();
                },
                reject: () => {
                    if (this._unloaded || this._submission !== submission) return;
                    this.resetAttempt();
                    this.setData({ busy: false, retry: false, confirmation: false,
                        status: '服务未接受第 ' + (i + 1) + ' 个附件。反馈未提交，请移除该附件或更换文件后重试。' });
                },
                retry
            });
        } catch (_) { retry('未能开始上传附件。'); }
    },

    send: function (submission) {
        if (!receiptStore.begin(submission.requestId)) {
            this.loadReceipt();
            if (this.data.receiptId && this.data.receiptId !== submission.requestId) {
                this.resetAttempt();
                return this.setData({ busy: false, confirmation: false, status: '未发送新反馈；请先核对尚未确认的回执。' });
            }
            return this.setData({ busy: false, retry: true, status: '未能保存本机回执，本次未发送反馈。请检查设备存储后重试。' });
        }
        this.setData({ receiptId: submission.requestId, receiptError: false });
        const retry = (msg, uncertain = true) => {
            if (this._unloaded) return;
            this._finalUncertain = this._finalUncertain || uncertain;
            this.setData({ busy: false, retry: true, status: msg + ' 请用原内容重试。' });
        };
        try {
            wx.request({
                url: api.ENDPOINT,
                method: 'POST',
                timeout: 20000,
                dataType: 'json',
                header: { 'content-type': 'application/json', accept: 'application/json' },
                data: submission,
                success: response => {
                    if (this._unloaded) return;
                    const payload = response.data || {};
                    const { number, feedbackId } = payload;
                    if ((response.statusCode === 200 || response.statusCode === 201) && Number.isSafeInteger(number) &&
                        number > 0 && feedbackId === submission.requestId) {
                        this.confirmReceipt(feedbackId, number);
                    } else if ([400, 413, 415, 422].includes(response.statusCode) && !this._finalUncertain) {
                        const cleared = receiptStore.clear(submission.requestId);
                        this.resetAttempt();
                        this.setData({ busy: false, retry: false, confirmation: false, receiptId: cleared ? '' : submission.requestId,
                            status: cleared ? '服务未接受这些内容，请检查填写项或缩短正文。' : '服务未接受这些内容，但未能清除本机回执。' });
                    } else if (response.statusCode === 429) {
                        retry('提交过于频繁，请稍后再试。', false);
                    } else if (response.statusCode === 409) {
                        retry('提交状态还未确认，反馈编号：' + submission.requestId + '。');
                    } else {
                        retry('服务没有确认提交结果。');
                    }
                },
                fail: error => {
                    const msg = /domain|域名/i.test(String(error && error.errMsg || ''))
                        ? '微信未允许当前反馈服务域名。草稿尚在，待域名配置可用后重试。'
                        : '未收到提交结果，请检查网络。';
                    retry(msg);
                }
            });
        } catch (_) { retry('未能连接反馈服务。'); }
    }
});
