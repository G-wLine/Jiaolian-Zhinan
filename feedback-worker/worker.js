// Cloudflare Workers module. Requires D1 binding DB and the two documented secrets.
const CNB_URL = "https://api.cnb.cool/G-wLine/Jiaolian-Zhinan/-/issues";
const MAX_BYTES = 160 * 1024;
const MAX_UPSTREAM = 128 * 1024;
const CONTACT_TTL = 30 * 24 * 60 * 60;
const IP_RULE = 3;
const TOTAL_RULE = 60;
const UUID4 = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
const PUBLIC_ID = /^[\p{L}\p{Nd}_.-]+$/u;
const PLATFORM_LABELS = Object.freeze({android:"平台：安卓", wechat_mini:"平台：微信小程序"});
const SOURCE_LABELS = Object.freeze({
    home:"来源：首页", card_pack:"来源：我的卡包", transaction_history:"来源：卡内记录",
    card_info:"来源：卡片信息", fare_info:"来源：优惠信息",
    recharge_channel:"来源：充值渠道", search_results:"来源：搜索结果",
});
/** @type {[string, RegExp][]} */
const TYPE_RULES = [
    ["类型：读卡失败", /(?:NFC|读卡|贴卡|读取卡片|扫卡|感应卡).{0,12}(?:失败|超时|失灵|无响应|没反应|不响应|不可用|读不到|读不出|报错)|读不到卡|读不出卡|无法读卡|读卡异常|NFC异常/i],
    ["类型：卡片识别错误", /(?:卡名|卡种|卡型|卡片名称|卡号|应用类型|发卡地区|发卡地|卡片识别|识别卡).{0,16}(?:不对|错误|不符|识别错|误识别|错了|混淆|不准确)|卡片识别错误|卡片识别有误|识错卡|认错卡/i],
    ["类型：交易记录错误", /(?:交易记录|卡内记录|乘车记录|行程|扣款记录|进出站|交易时间|交易金额|消费记录).{0,18}(?:不对|错误|有误|不符|误识别|漏了|缺失|丢失|重复|错了|没有|少了|对不上)|(?:线路|站点|站名|终端|闸机|扣款).{0,10}(?:识别错|错误|错了|不对)/i],
    ["类型：票价与优惠错误", /(?:票价|基准价|优惠|折扣|换乘减免|实收价|减免).{0,18}(?:不对|错误|有误|不符|未显示|没显示|不适用|缺失|更新|补充|错了|对不上)|票价与优惠错误|优惠信息错误/i],
    ["类型：充值渠道问题", /(?:充值渠道|充值入口|充值路径|充值方式|充值链接|充值页面).{0,20}(?:失效|打不开|错误|有误|不对|下线|缺失|漏了|更新|变更|改名|取消|新增|补充|补录|没有|无结果|搜不到|打不开|不支持|无法)|(?:新增|补充|补录|补个|添加|修改|更新|纠正|没有|搜不到|找不到|无法打开|申请添加).{0,16}(?:充值渠道|充值入口|充值路径|充值方式|充值链接)|渠道(?:更新|错误)|搜不到.{0,10}充值|充值失败/i],
    ["类型：卡包与备份异常", /(?:卡包|备份|恢复|导入|单卡备份).{0,16}(?:异常|失败|报错|打不开|没保存|无法|丢失|损坏|不成功|不能|出错|没有|不显示|重复)|无法(?:保存到卡包|备份|恢复|导入)|换机后.{0,12}(?:丢失|没了|找不到)/i],
    ["类型：App 功能异常", /(?:App|应用|界面|按钮|页面|首页|搜索|返回|更新|安装|导出|启动).{0,12}(?:崩溃|闪退|卡死|无响应|没反应|打不开|异常|失败|报错|白屏|黑屏)|闪退|崩溃|卡死|白屏|黑屏/i],
];
const enc = new TextEncoder();

const RESERVE = `INSERT INTO feedback
(request_id, fingerprint, client_hash, created_at, state, contact_ciphertext)
SELECT ?1, ?2, ?3, ?4, 'pending', ?5
WHERE (SELECT COUNT(*) FROM feedback WHERE client_hash=?3 AND created_at>?4-60)<${IP_RULE}
  AND (SELECT COUNT(*) FROM feedback WHERE created_at>?4-3600)<${TOTAL_RULE}
ON CONFLICT(request_id) DO NOTHING`;

class InputError extends Error {}

function json(status, value) {
    return new Response(JSON.stringify(value), {
        status,
        headers: {
            "Content-Type": "application/json; charset=utf-8",
            "Cache-Control": "no-store",
            "X-Content-Type-Options": "nosniff",
        }
    });
}
const failure = (status, error, id) => json(status, id ? {error, feedbackId: id} : {error});

function settingsReady(env) {
    return Boolean(env.DB && typeof env.DB.prepare === "function" &&
        typeof env.FEEDBACK_CNB_TOKEN === "string" && /^[!-~]{12,1024}$/.test(env.FEEDBACK_CNB_TOKEN) &&
        typeof env.FEEDBACK_DATA_KEY === "string" && /^[0-9a-f]{64}$/.test(env.FEEDBACK_DATA_KEY));
}

async function boundedText(message, cap, verifyLength = true) {
    const length = verifyLength ? message.headers.get("Content-Length") : null;
    if (length !== null && !/^[0-9]{1,9}$/.test(length)) throw new InputError("invalid_length");
    if (length !== null && Number(length) > cap) throw new InputError("too_large");
    if (!message.body) return "";
    const buffer = new Uint8Array(cap);
    let size = 0;
    const reader = message.body.getReader();
    try {
        while (true) {
            const {done, value} = await reader.read();
            if (done) break;
            if (size + value.length > cap) {
                // Don't wait for cancellation of a potentially unfinished remote stream.
                reader.cancel().catch(() => {});
                throw new InputError("too_large");
            }
            buffer.set(value, size);
            size += value.length;
        }
    } finally {
        reader.releaseLock();
    }
    if (length !== null && Number(length) !== size) throw new InputError("invalid_length");
    try {
        return new TextDecoder("utf-8", {fatal: true, ignoreBOM: true}).decode(buffer.subarray(0,size));
    } catch {
        throw new InputError("invalid_json");
    }
}

function parseFlatJson(raw) {
    // Strict flat schema plus a single bounded attachment-ID array. Reject duplicate keys.
    const token = /[ \n\r\t]*("(?:[^"\\\u0000-\u001f]|\\(?:["\\/bfnrt]|u[0-9A-Fa-f]{4}))*"|null|[{},:\[\]])/y;
    let offset = 0;
    function next() {
        token.lastIndex = offset;
        const match = token.exec(raw);
        if (!match) throw new InputError("invalid_json");
        offset = token.lastIndex;
        return match[1];
    }
    if (next() !== "{") throw new InputError("invalid_json");
    const obj = Object.create(null);
    let key = next();
    while (key !== "}") {
        if (!key.startsWith('"')) throw new InputError("invalid_json");
        key = JSON.parse(key);
        if (Object.hasOwn(obj, key) || next() !== ":") throw new InputError("invalid_json");
        const value = next();
        if (key==="attachments" && value==="[") {
            const items=[];
            let item=next();
            if(item!=="]") {
                while(true) {
                    if(!item.startsWith('"') || items.length>=4) throw new InputError("invalid_attachments");
                    items.push(JSON.parse(item));
                    const sep=next();
                    if(sep==="]") break;
                    if(sep!==",") throw new InputError("invalid_attachments");
                    item=next();
                }
            }
            obj[key]=items;
        } else {
            if (value !== "null" && !value.startsWith('"')) throw new InputError("invalid_fields");
            obj[key] = JSON.parse(value);
        }
        const delimiter = next();
        if (delimiter === "}") break;
        if (delimiter !== ",") throw new InputError("invalid_json");
        key = next();
        if (key === "}") throw new InputError("invalid_json");
    }
    if (!/^[ \n\r\t]*$/.test(raw.slice(offset))) throw new InputError("invalid_json");
    return obj;
}

function publicFold(s) {
    const known = {amp: "&", commat: "@", period: ".", plus: "+"};
    for (let i = 0; i < 2; i++) {
        try { s = decodeURIComponent(s); } catch {}
        s = s.replace(/&(?:#(\d{1,8})|#x([0-9a-f]{1,6})|([a-z]+));/gi, (m, dec, hex, name) => {
            const cp = dec ? Number(dec) : hex ? parseInt(hex,16) : null;
            return cp !== null ? (cp <= 0x10ffff ? String.fromCodePoint(cp) : m) : (known[name.toLowerCase()] ?? m);
        });
    }
    return s.normalize("NFKC").toLowerCase().replace(/[^\p{L}\p{N}]/gu, "");
}

function issueEvidence(data) {
    const headings = /^ {0,3}#{1,6}\s*(.*?)\s*#*\s*$/;
    const auto = /^\s*(?:(?:[-*]|>)\s*)?(?:页面|来源|反馈范围|读卡日志|应用版本|App\s*版本|数据版本|环境|公开\s*ID|提交者\s*ID|联系方式|反馈编号)\s*[：:]|^\s*APDU[|：:]/i;
    const parts = [];
    let active = false;
    let fenced = false;
    for (const line of data.body.split("\n")) {
        if (/^\s{0,3}(?:```|~~~)/.test(line)) { fenced = !fenced; continue; }
        if (fenced || /^(?: {4}|\t)/.test(line)) continue;
        const heading = headings.exec(line);
        if (heading) {
            active = /^(?:问题描述|实际情况)[：:]?$/.test(heading[1]);
            continue;
        }
        if (active && !auto.test(line)) parts.push(line);
    }
    return data.title+"\n"+parts.join("\n");
}

function issueProperties(data) {
    /** @type {[string, string[], RegExp][]} */
    const specs = [
        ["affected_version", ["环境"], /^(?:App\s*版本|应用版本|影响版本|小程序版本)\s*[：:]\s*((?:v)?\d+(?:\.\d+){1,3}(?:[-_.][A-Za-z0-9]+(?:[-_.][A-Za-z0-9]+)*)?)$/i],
        ["affected_area", ["反馈范围","环境","问题描述","实际情况"], /^(?:涉及地区(?:[／/]系统)?|地区(?:[／/]系统)?|渠道)\s*[：:]\s*([\p{Script=Han}][\p{Script=Han}A-Za-z0-9 /／·（）()－-]{0,59})$/u],
        ["workaround", ["问题描述","实际情况"], /^(?:是否有替代办法|有无替代办法|替代办法)\s*[：:]\s*(有|无|是|否)$/],
        ["occurred_date", ["反馈范围","问题描述","实际情况"], /^发生日期\s*[：:]\s*(\d{4}-\d{2}-\d{2})$/],
    ];
    const values = Object.fromEntries(specs.map(([key])=>[key,new Set()]));
    let heading="", fenced=false;
    for (const line of data.body.split("\n")) {
        if (/^ {0,3}(?:```|~~~)/.test(line)) { fenced=!fenced; continue; }
        if (fenced || /^(?: {4}|\t)/.test(line)) continue;
        const h=/^ {0,3}#{1,6}\s+(.+?)\s*#*\s*$/.exec(line);
        if(h) { heading=h[1]; continue; }
        const item=line.trim().replace(/^[-*]\s+/,"");
        for (const [key,sections,rule] of specs) {
            if (!sections.includes(heading)) continue;
            const value=rule.exec(item)?.[1];
            if(!value || value.length>64) continue;
            if(key==="occurred_date" && (!/^20\d{2}-/.test(value) ||
                    new Date(value+"T00:00:00Z").toJSON()?.slice(0,10)!==value)) continue;
            if(key==="affected_area" && /\d{7,}/.test(value)) continue;
            values[key].add(key==="workaround" ? (/有|是/.test(value)?"有":"无") : value);
        }
    }
    const properties=[{key:"feedback_id",value:data.id},{key:"submitter_id",value:data.publicId}];
    for (const [key,candidates] of Object.entries(values)) {
        if(candidates.size===1) properties.push({key,value:[...candidates][0]});
    }
    return properties;
}

function issuePriority(data) {
    const evidence = issueEvidence(data);
    const core = /所有.{0,5}(?:卡|设备).{0,8}(?:无法读卡|读卡失败|读不了|无法读取|都读不到)|(?:卡包|备份恢复).{0,12}(?:完全无法|全部失败|始终打不开|一直打不开|无法打开|无法恢复|无法使用)/i;
    const blocked = /(?:没有|并无|不存在|无)(?:任何)?(?:替代办法|替代方案|其他办法|绕过办法)|(?:无法|不能)绕过/;
    const narrow = /仅|只有|单张|某张|某款|某个机型|一条记录|其他.{0,7}(?:正常|可用)|(?:可以|可通过|能通过).{0,15}(?:替代|绕过)/;
    const low = /补充|新增|建议|文案|错别字|措辞/;
    const failure = /失效|不可用|无法|失败|报错|不符|识别错误|扣错|异常|崩溃|闪退|损坏|打不开|不能|有误|错误|泄露|丢失|不生效|更新后/i;
    if (core.test(evidence) && blocked.test(evidence) && !narrow.test(evidence)) return "P1";
    if (low.test(evidence) && !failure.test(evidence)) return "P3";
    return "P2";
}

function issueLabels(data) {
    const evidence = issueEvidence(data);
    const types = new Set();
    for (const block of evidence.split(/[。！？，；!?;,\n]+/)) {
        const matches = TYPE_RULES.filter(([,rule]) => rule.test(block)).map(([name]) => name);
        // “充值页面打不开” is a specific issue, not an additional generic UI issue.
        // Distinct UI failures (e.g. a crash) in a mixed report still cause pending classification.
        for (const name of matches) {
            if (name!=="类型：App 功能异常" || matches.length===1 ||
                /(?:卡死|白屏|黑屏|闪退|崩溃|App.{0,8}打不开|应用.{0,8}打不开)/i.test(block)) types.add(name);
        }
    }
    const kind = types.size===1 ? [...types][0] : "类型：待分类";
    const labels = [];
    if (data.platform) labels.push(PLATFORM_LABELS[data.platform]);
    if (data.source) labels.push(SOURCE_LABELS[data.source]);
    return [...labels,kind];
}

function contactFormat(platform,account) {
    const name=platform.normalize("NFKC").toLowerCase();
    if (["qq","qq号"].includes(name) && !/^[1-9][0-9]{4,11}$/.test(account)) return "invalid_contact_qq";
    if (["手机号","手机","电话","mobile","phone"].includes(name)) {
        const compact=account.replace(/[ -]/g,"");
        if (!/^(?:1[3-9][0-9]{9}|\+[1-9][0-9]{6,14})$/.test(compact)) return "invalid_contact_phone";
    }
    if (["邮箱","电子邮箱","email","e-mail"].includes(name) &&
        !/^[^\s@<>]+@[A-Za-z0-9](?:[A-Za-z0-9.-]*[A-Za-z0-9])?\.[A-Za-z]{2,63}$/.test(account)) return "invalid_contact_email";
    return "";
}

function validate(raw) {
    const obj = parseFlatJson(raw);
    if (Object.keys(obj).some(k => !["requestId","title","body","publicId","contact","contactPlatform","contacts","source","platform","attachments"].includes(k))) {
        throw new InputError("invalid_fields");
    }
    function field(key, cap, error, optional = false, multiline = false) {
        const s = obj[key];
        if (optional && s == null) return "";
        if (typeof s !== "string" || [...s].length > cap || (!optional && !s.trim())) throw new InputError(error);
        const controls = multiline ? s.replace(/[\r\n\t]/g, "") : s;
        if (/[\p{Cc}\p{Cf}\p{Cs}]/u.test(controls)) throw new InputError(error);
        return s.trim();
    }
    const id = field("requestId", 36, "invalid_request_id");
    if (!UUID4.test(id) || obj.requestId !== id) throw new InputError("invalid_request_id");
    const title = field("title", 120, "invalid_title");
    const body = field("body", 24000, "invalid_body", false, true).replace(/\r\n?/g, "\n");
    const publicId = field("publicId", 40, "invalid_public_id");
    if (!PUBLIC_ID.test(publicId)) throw new InputError("invalid_public_id");
    const contact = field("contact", 200, "invalid_contact", true);
    const contactPlatform = field("contactPlatform", 40, "invalid_contact_platform", true);
    const tuples = [[contactPlatform,contact]];
    if (obj.contacts != null) {
        if (typeof obj.contacts!=="string") throw new InputError("invalid_contact");
        let extra;
        try { extra=JSON.parse(obj.contacts); } catch { throw new InputError("invalid_contact"); }
        if (!Array.isArray(extra)) throw new InputError("invalid_contact");
        for (const pair of extra) {
            if (!Array.isArray(pair)||pair.length!==2||pair.some(x=>typeof x!=="string")) throw new InputError("invalid_contact");
            tuples.push(pair);
        }
    }
    const contacts=[];
    for (const tuple of tuples) {
        const [label,account]=tuple.map(x=>x.trim());
        if ([...tuple[0]].length>40 || [...tuple[1]].length>200 || tuple.some(x=>/[\p{Cc}\p{Cf}\p{Cs}]/u.test(x)) ||
            (label && !account)) throw new InputError("invalid_contact");
        if (!account) continue;
        const contactError=contactFormat(label,account);
        if(contactError) throw new InputError(contactError);
        const folded = publicFold(account);
        if ([title, body, publicId, id].some(s => s.toLowerCase().includes(account.toLowerCase()) ||
            (folded && publicFold(s).includes(folded)))) throw new InputError("contact_public");
        contacts.push({platform:label,account});
    }
    const source = obj.source == null ? null : obj.source;
    if (source!==null && (typeof source!=="string" || !Object.hasOwn(SOURCE_LABELS,source))) {
        throw new InputError("invalid_source");
    }
    const platform = Object.hasOwn(obj,"platform") ? obj.platform : undefined;
    if (platform!==undefined && (typeof platform!=="string" || !Object.hasOwn(PLATFORM_LABELS,platform))) {
        throw new InputError("invalid_platform");
    }
    const attachments = Object.hasOwn(obj,"attachments") ? obj.attachments : [];
    if (!Array.isArray(attachments) || attachments.some(a=>!ASSET_ID.test(a)) ||
        new Set(attachments).size!==attachments.length) throw new InputError("invalid_attachments");
    return {id, title, body, publicId, contact, contactPlatform, contacts, structuredContact:obj.contacts!=null, source, platform, attachments};
}

const hex = bytes => [...bytes].map(x => x.toString(16).padStart(2,"0")).join("");
function b64(bytes) {
    let binary="";
    for(let i=0;i<bytes.length;i+=16384) binary+=String.fromCharCode(...bytes.subarray(i,i+16384));
    return btoa(binary);
}

async function fingerprinting(rawKey) {
    const key = await crypto.subtle.importKey("raw", rawKey, {name: "HMAC", hash: "SHA-256"}, false, ["sign"]);
    return async (type, value) => new Uint8Array(await crypto.subtle.sign("HMAC", key, enc.encode(JSON.stringify([type,value]))));
}

async function encryptContact(id, contacts, structured, sign) {
    if (!contacts.length) return null;
    const key = await crypto.subtle.importKey("raw", await sign("feedback-contact-key-v1", ""), "AES-GCM", false, ["encrypt"]);
    const iv = crypto.getRandomValues(new Uint8Array(12));
    const version = structured ? "v3" : contacts[0].platform ? "v2" : "v1";
    const privateValue = structured ? JSON.stringify(contacts.map(({platform,account})=>[platform,account])) :
        contacts[0].platform ? JSON.stringify(contacts[0]) : contacts[0].account;
    const aad = version === "v1" ? id : version+":"+id;
    const encrypted = await crypto.subtle.encrypt({name:"AES-GCM",iv,additionalData:enc.encode(aad)}, key, enc.encode(privateValue));
    return `${version}.${b64(iv)}.${b64(new Uint8Array(encrypted))}`;
}

function sameHash(a,b) {
    if (typeof a !== "string" || a.length !== b.length) return false;
    let diff = 0;
    for (let i=0; i<b.length; i++) diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
    return diff === 0;
}

function prior(row, fingerprints, id, now) {
    if (!fingerprints.some(fp=>sameHash(row.fingerprint,fp))) return failure(409,"request_conflict");
    if (row.state === "created") return json(201,{number:row.issue_number,feedbackId:id});
    if (row.state === "rejected") return failure(502,"upstream_rejected");
    return failure(409,row.state === "pending" && now-row.created_at < 45 ? "in_progress" : "delivery_unknown",id);
}

async function createIssue(token, data) {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 8000);
    try {
        const response = await fetch(CNB_URL, {
            method: "POST", redirect: "error", signal: controller.signal,
            headers: {
                "Authorization": "Bearer "+token,
                "Content-Type": "application/json",
                "Accept": "application/vnd.cnb.api+json",
            },
            body: JSON.stringify({
                title:data.title,
                // Render service-managed content before arbitrary Markdown. An unclosed code
                // fence, comment, or tag in the user's text cannot hide the receipt or links.
                body:"提交者 ID（用户自填，未验证）："+data.publicId+"\n\n反馈编号："+data.id+
                    (data.publicAttachments || "")+"\n\n"+data.body,
                work_mode:false, priority:issuePriority(data),
            }),
        });
        if (response.status !== 201) {
            if (response.body) response.body.cancel().catch(() => {});
            if ([400,401,403,404,409,413,415,422,429].includes(response.status)) return {state:"rejected"};
            return {state:"unknown"};
        }
        const parsed = JSON.parse(await boundedText(response,MAX_UPSTREAM,false));
        let n = parsed?.number;
        if (typeof n === "string" && /^[1-9][0-9]{0,9}$/.test(n)) n = Number(n);
        return Number.isInteger(n) && n>0 && n<=2147483647 ? {state:"created",number:n,updatedAt:parsed.updated_at} : {state:"unknown"};
    } catch {
        return {state:"unknown"};
    } finally {
        clearTimeout(timer);
    }
}

function chinaSubmissionDate(timestamp) {
    const parts = new Intl.DateTimeFormat("en-US-u-ca-iso8601-nu-latn", {
        timeZone:"Asia/Shanghai", year:"numeric", month:"2-digit", day:"2-digit",
    }).formatToParts(new Date(timestamp * 1000));
    const date = Object.fromEntries(parts.map(p => [p.type,p.value]));
    return `${date.year}-${date.month}-${date.day}`;
}

const UPSTREAM_ACCEPT = "application/vnd.cnb.api+json";

async function mutateIssue(token,number,suffix,method,payload,etag) {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 4000);
    try {
        const headers = {
            "Authorization":"Bearer "+token, "Content-Type":"application/json",
            "Accept":UPSTREAM_ACCEPT,
        };
        if (etag) headers["If-Match"]=etag;
        const response = await fetch(`${CNB_URL}/${number}${suffix}`, {
            method, redirect:"error", signal:controller.signal, headers, body:JSON.stringify(payload),
        });
        if (response.body) response.body.cancel().catch(() => {});
        return response.ok ? "ok" : "http_"+response.status;
    } catch {
        return "network";
    } finally {
        clearTimeout(timer);
    }
}

async function issueSnapshot(token,number) {
    const controller=new AbortController();
    const timer=setTimeout(()=>controller.abort(),4000);
    try {
        const response=await fetch(CNB_URL+"/"+number,{
            method:"GET",redirect:"error",signal:controller.signal,
            headers:{Authorization:"Bearer "+token,Accept:UPSTREAM_ACCEPT}
        });
        if(response.status!==200){
            if(response.body)response.body.cancel().catch(()=>{});
            return {error:"http_"+response.status};
        }
        const row=JSON.parse(await boundedText(response,MAX_UPSTREAM,false));
        if(String(row?.number)!==String(number))return {error:"wrong_issue"};
        const tag=response.headers.get("ETag");
        return {row, etag:tag && tag.startsWith('"') && tag.endsWith('"') ? tag : undefined};
    } catch {return {error:"read_failed"};}
    finally {clearTimeout(timer);}
}

function issueDay(row){
    const value=row.started_at||row.start_date;
    if(!value)return "";
    if(/^\d{4}-\d\d-\d\d$/.test(value))return value;
    const stamp=Date.parse(value);
    return Number.isFinite(stamp)?chinaSubmissionDate(stamp/1000):"invalid";
}

// Admin maintenance can retry just this field. No external maintenance route.
export async function setInitialStartDate(token,number,updatedAt,day){
    if(!/^[1-9][0-9]*$/.test(String(number))||!/^\d{4}-\d\d-\d\d$/.test(day))return "invalid_input";
    const before=await issueSnapshot(token,number);
    if(before.error)return "read_"+before.error;
    const current=issueDay(before.row);
    if(current)return current===day?"verified":"existing_date";
    if(updatedAt && before.row.updated_at!==updatedAt)return "revision_changed";
    const result=await mutateIssue(token,number,"","PATCH",{start_date:day},before.etag);
    if(result!=="ok")return "write_"+result;
    const after=await issueSnapshot(token,number);
    if(after.error)return "verify_"+after.error;
    if(issueDay(after.row)!==day)return "date_not_applied";
    if(!before.row.ended_at && after.row.ended_at)return "unexpected_end_date";
    return "verified";
}

async function enrichNewIssue(token, result, data, submittedAt) {
    const {number,updatedAt} = result;
    // Check the new Issue before our own two additive actions can update its revision.
    try {
        const result=await setInitialStartDate(token,number,updatedAt,chinaSubmissionDate(submittedAt));
        if(result!=="verified")console.warn("cnb_start_date",number,result);
    } catch {console.warn("cnb_start_date",number,"unexpected");}
    await Promise.all([
        mutateIssue(token,number,"/labels","POST",{labels:issueLabels(data)}),
        mutateIssue(token,number,"/property","PATCH",{properties:issueProperties(data)}),
        // POST is additive; the assignee PATCH endpoint would replace manual assignees.
        mutateIssue(token,number,"/assignees","POST",{assignees:["G-wLine"]}),
    ]);
}

async function submit(request,env,data,ctx) {
    // The primary executes the conditional INSERT as one atomic SQLite write.
    // No retry path repeats the CNB network call unless the reservation actually succeeded.
    const db = env.DB;
    const now = Math.floor(Date.now()/1000);
    const rawKey = Uint8Array.from(env.FEEDBACK_DATA_KEY.match(/../g), octet=>parseInt(octet,16));
    const sign = await fingerprinting(rawKey);
    const base = [data.id,data.title,data.body,data.publicId,data.contact];
    const legacyFp = hex(await sign("feedback-dedupe-v1",base));
    const sourceFp = data.source ? hex(await sign("feedback-dedupe-v2",[...base,data.source])) : legacyFp;
    const platformFp = data.platform ? hex(await sign("feedback-dedupe-v3",[...base,data.source,data.platform])) : sourceFp;
    const standardFp = data.attachments.length ? hex(await sign("feedback-dedupe-v4",[...base,data.source,data.platform,data.attachments])) : platformFp;
    const typedFp = data.contactPlatform ? hex(await sign("feedback-dedupe-v5",[standardFp,data.contactPlatform])) : standardFp;
    const fp = data.structuredContact ? hex(await sign("feedback-dedupe-v6",[standardFp,data.contacts])) : typedFp;
    const supportedFps = data.attachments.length || data.contactPlatform || data.structuredContact ? [fp] : [fp,sourceFp,legacyFp];
    const lookup = db.prepare("SELECT fingerprint,state,issue_number,created_at FROM feedback WHERE request_id=?").bind(data.id);
    const old = await lookup.first();
    if (old) return prior(old,supportedFps,data.id,now);
    if (data.attachments.length) {
        if(env.FEEDBACK_ATTACHMENTS_ENABLED!=="1") return failure(503,"attachments_unavailable");
        data.publicAttachments=await resolveAttachments(db,data,now);
    }
    const ip = request.headers.get("CF-Connecting-IP") || "unknown";
    const rate = hex(await sign("feedback-rate-v1",ip.trim().toLowerCase()));
    const reserved = await db.prepare(RESERVE).bind(data.id,fp,rate,now,await encryptContact(data.id,data.contacts,data.structuredContact,sign)).run();
    if (reserved.meta.changes !== 1) {
        const again = await lookup.first();
        return again ? prior(again,supportedFps,data.id,now) : failure(429,"rate_limited");
    }
    const result = await createIssue(env.FEEDBACK_CNB_TOKEN,data);
    try {
        const stored = await db.prepare(`UPDATE feedback SET state=?1, issue_number=?2,
            contact_ciphertext=CASE WHEN ?1='rejected' THEN NULL ELSE contact_ciphertext END
            WHERE request_id=?3 AND state='pending'`).bind(result.state,result.number??null,data.id).run();
        if (stored.meta.changes !== 1) return failure(409,"delivery_unknown",data.id);
    } catch {
        // Reservation still exists even if finalization failed after CNB accepted it.
        return failure(409,"delivery_unknown",data.id);
    }
    if (result.state === "created") {
        const task = enrichNewIssue(env.FEEDBACK_CNB_TOKEN,result,data,now);
        if (ctx && typeof ctx.waitUntil === "function") ctx.waitUntil(task);
        else await task;
        return json(201,{number:result.number,feedbackId:data.id});
    }
    if (result.state === "rejected") return failure(502,"upstream_rejected");
    return failure(409,"delivery_unknown",data.id);
}

const ATTACHMENT_ROUTE = /^\/v1\/feedback\/attachments\/([0-9a-f-]{36})\/([0-3])$/;
const ASSET_ID = /^[0-9a-f]{32}$/;
const IMAGE_MAX = 8 * 1024 * 1024;
const VIDEO_MAX = 20 * 1024 * 1024;
const MULTIPART_MAX = VIDEO_MAX + 8192;
const ASSET_TTL = 24 * 3600;
const REPO_ROOT = "https://cnb.cool/G-wLine/Jiaolian-Zhinan";

async function boundedMultipart(request) {
    const contentType = request.headers.get("Content-Type") || "";
    if (!/^multipart\/form-data\s*;\s*boundary=(?:"[A-Za-z0-9'()+_,.\/:=?-]{1,120}"|[A-Za-z0-9'()+_,.\/:=?-]{1,120})$/i.test(contentType) ||
        (request.headers.get("Content-Encoding") || "identity").toLowerCase() !== "identity") {
        throw new InputError("invalid_attachment_content_type");
    }
    const length = request.headers.get("Content-Length");
    if (length !== null && !/^\d{1,9}$/.test(length)) throw new InputError("invalid_length");
    if (Number(length) > MULTIPART_MAX) throw new InputError("too_large");
    const reader = request.body?.getReader();
    if (!reader) throw new InputError("invalid_attachment");
    let size = 0;
    const parts = [];
    try {
        while (true) {
            const {done,value} = await reader.read();
            if (done) break;
            size += value.byteLength;
            if (size > MULTIPART_MAX) {
                reader.cancel().catch(() => {});
                throw new InputError("too_large");
            }
            parts.push(value);
        }
    } finally { reader.releaseLock(); }
    if (length !== null && Number(length) !== size) throw new InputError("invalid_length");
    let form;
    try { form = await new Response(new Blob(parts),{headers:{"Content-Type":contentType}}).formData(); }
    catch { throw new InputError("invalid_attachment"); }
    /** @type {[string, NonNullable<ReturnType<typeof form.get>>][]} */
    const fields = [];
    form.forEach((value, name) => fields.push([name,value]));
    if (fields.length!==1 || fields[0][0]!=="file" || typeof fields[0][1]==="string") throw new InputError("invalid_attachment");
    const file = fields[0][1];
    const sig = new Uint8Array(await file.slice(0,32).arrayBuffer());
    const ascii = (start,end)=>String.fromCharCode(...sig.slice(start,end));
    let kind,ext,mime;
    if (sig[0]===255 && sig[1]===216 && sig[2]===255) [kind,ext,mime]=["image","jpg","image/jpeg"];
    else if (sig[0]===137 && ascii(1,4)==="PNG" && sig[4]===13 && sig[5]===10 && sig[6]===26 && sig[7]===10) [kind,ext,mime]=["image","png","image/png"];
    else if (ascii(0,6)==="GIF87a" || ascii(0,6)==="GIF89a") [kind,ext,mime]=["image","gif","image/gif"];
    else if (ascii(0,4)==="RIFF" && ascii(8,12)==="WEBP" && /^VP8[ LX]$/.test(ascii(12,16))) [kind,ext,mime]=["image","webp","image/webp"];
    else if (ascii(4,8)==="ftyp" && /^(?:isom|iso[2-9]|mp4[12]|avc1|M4V |MSNV|dash)$/.test(ascii(8,12))) [kind,ext,mime]=["video","mp4","video/mp4"];
    else throw new InputError("unsupported_attachment");
    if (file.size > (kind==="video"?VIDEO_MAX:IMAGE_MAX)) throw new InputError("too_large");
    return {file,kind,ext,mime};
}

function normalizedAsset(value,kind,name) {
    if (typeof value!=="string" || value.length>1500) return null;
    let s = value.trim();
    if (/^!?\[[^\]\r\n]*\]\([^\r\n)]+\)$/.test(s)) s = s.slice(s.indexOf("](")+2,-1);
    else if (kind==="image") {
        // CNB's real Issue editor wraps uploaded image paths in this tag.
        const image=/^<img\s+src=(?:"([^"\s<>]+)"|'([^'\s<>]+)')(?:\s+class=(?:"cnb-md-image__upload"|'cnb-md-image__upload'))?\s*\/?>$/.exec(s);
        if(image) s=image[1] || image[2];
    }
    if (/[\\\s<>"']|%(?:00|0a|0d|2e|2f|5c)|(?:^|\/)\.{1,2}(?=\/|$)/i.test(s)) return null;
    if (s.startsWith("/-/")) s=REPO_ROOT+s;
    else if (s.startsWith("https://cnb.cool/-/")) s=REPO_ROOT+s.slice("https://cnb.cool".length);
    else if (!s.startsWith("https://cnb.cool/") && !s.startsWith("/G-wLine/Jiaolian-Zhinan/-/")) return null;
    let url;
    try { url=new URL(s,REPO_ROOT); } catch { return null; }
    const folder=kind==="image"?"imgs":"files";
    const prefix="/G-wLine/Jiaolian-Zhinan/-/"+folder+"/";
    if (url.origin!=="https://cnb.cool" || url.username || url.password || url.search || url.hash ||
        !url.pathname.startsWith(prefix) || !/^[a-zA-Z0-9_./%-]+$/.test(url.pathname) ||
        /%(?![a-f0-9]{2})/i.test(url.pathname)) return null;
    const path=url.pathname.slice(prefix.length);
    if (path.endsWith("/"+name)) return url.href;
    // CNB may replace an image filename with a UUID. Keep this exception
    // scoped to real issue image paths; the extension must match the upload.
    if (kind!=="image" || !/^issues\/[0-9]{1,24}\/[a-zA-Z0-9_-]{8,80}\/[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}\.(?:png|jpg|jpeg|gif|webp)$/i.test(path)) return null;
    return path.slice(path.lastIndexOf(".")).toLowerCase()===name.slice(name.lastIndexOf(".")) ? url.href : null;
}

async function putCNBAttachment(token, info, key) {
    const name = "feedback-"+key+"."+info.ext;
    const controller=new AbortController();
    const timer=setTimeout(()=>controller.abort(),25000);
    let stage="asset_group_request";
    const failed = (reason, status=0) => {
        // Fixed labels only: no exception text, URLs, request IDs, headers, or media.
        console.warn("cnb_attachment_upload", stage, reason, status);
        return null;
    };
    try {
        const field=info.kind==="image"?"image":"file";
        const response=await fetch(CNB_URL+"/asset-groups",{
            method:"POST",redirect:"error",signal:controller.signal,
            headers:{"Authorization":"Bearer "+token,"Content-Type":"application/json","Accept":UPSTREAM_ACCEPT},
            body:JSON.stringify({[field+"_assets"]:[{name,size:info.file.size,content_type:info.mime}]}),
        });
        if (response.status!==201) {
            if (response.body) response.body.cancel().catch(()=>{});
            return failed("http",response.status);
        }
        stage="asset_group_response";
        const asset=JSON.parse(await boundedText(response,MAX_UPSTREAM,false))?.[field+"_upload_urls"]?.[0];
        if (!asset) return failed("missing_upload_entry",response.status);
        if (asset.name!==name) return failed("unexpected_name",response.status);
        const link=normalizedAsset(asset.asset_link,info.kind,name) ||
            normalizedAsset(asset.download_url,info.kind,name);
        if (!link) return failed("invalid_public_link",response.status);
        stage="upload_address";
        const put=new URL(asset.upload_url);
        const host=put.hostname.toLowerCase();
        if (put.protocol!=="https:" || put.username || put.password || put.hash || put.port ||
            !["cnb.cool","cnb.cdn-go.cn","cnb-go.cn","myqcloud.com"].some(s=>host===s || host.endsWith("."+s))) return failed("invalid_upload_address");
        // Do not carry the CNB API bearer token to the object store.
        stage="storage_put";
        const result=await fetch(put.href,{method:"PUT",redirect:"error",signal:controller.signal,
            headers:{"Content-Type":info.mime},body:info.file});
        if(result.body) result.body.cancel().catch(()=>{});
        return result.ok ? link : failed("http",result.status);
    } catch { return failed(controller.signal.aborted ? "timeout" : "exception"); }
    finally { clearTimeout(timer); }
}

async function handleAttachment(request,env,id,slot) {
    if (env.FEEDBACK_ATTACHMENTS_ENABLED!=="1" || !settingsReady(env)) return failure(503,"attachments_unavailable");
    if (!UUID4.test(id)) return failure(400,"invalid_request_id");
    const now=Math.floor(Date.now()/1000), db=env.DB;
    const info=await boundedMultipart(request);
    const sign=await fingerprinting(Uint8Array.from(env.FEEDBACK_DATA_KEY.match(/../g),octet=>parseInt(octet,16)));
    const rate=hex(await sign("feedback-rate-v1",(request.headers.get("CF-Connecting-IP")||"unknown").trim().toLowerCase()));
    const fp=hex(await sign("feedback-attachment-v1",[id,slot,hex(new Uint8Array(await crypto.subtle.digest("SHA-256",await info.file.arrayBuffer())))]));
    const lookup=db.prepare("SELECT attachment_id,fingerprint,link,created_at,attempted_at,attempts FROM feedback_attachment WHERE request_id=? AND slot=?").bind(id,slot);
    const answer = row => !sameHash(row.fingerprint,fp) || now-row.created_at>=ASSET_TTL ? failure(409,"attachment_conflict",id)
        : row.link ? json(200,{attachmentId:row.attachment_id}) : failure(409,"attachment_pending",id);
    const old=await lookup.first();
    let key;
    if (old) {
        if (!sameHash(old.fingerprint,fp) || old.link || now-old.created_at>=ASSET_TTL) return answer(old);
        if (old.attempts>=2) return failure(502,"attachment_upload_failed",id);
        if (old.link===null && now-old.attempted_at<45) return answer(old);
        key=old.attachment_id;
        const claim=await db.prepare(`UPDATE feedback_attachment SET attempted_at=?1,attempts=attempts+1,link=NULL
            WHERE attachment_id=?2 AND attempts=?3 AND (link='' OR (link IS NULL AND attempted_at<=?1-45))
            AND NOT EXISTS(SELECT 1 FROM feedback WHERE request_id=?4)`).bind(now,key,old.attempts,id).run();
        if(claim.meta.changes!==1) return failure(409,"attachment_pending",id);
    } else {
        key=hex(crypto.getRandomValues(new Uint8Array(16)));
        const reserved=await db.prepare(`INSERT INTO feedback_attachment
        (attachment_id,request_id,slot,fingerprint,client_hash,created_at,kind,attempted_at)
        SELECT ?1,?2,?3,?4,?5,?6,?7,?6
        WHERE NOT EXISTS(SELECT 1 FROM feedback WHERE request_id=?2)
          AND (SELECT count(*) FROM feedback_attachment WHERE client_hash=?5 AND created_at>?6-60)<12
          AND (SELECT count(*) FROM feedback_attachment WHERE created_at>?6-3600)<120
        ON CONFLICT(request_id,slot) DO NOTHING`).bind(key,id,slot,fp,rate,now,info.kind).run();
    if (reserved.meta.changes!==1) {
        const again=await lookup.first();
            return again ? answer(again) : failure(429,"attachment_rate_limited");
        }
    }
    const link=await putCNBAttachment(env.FEEDBACK_CNB_TOKEN,info,key);
    if (!link) {
        await db.prepare("UPDATE feedback_attachment SET link='' WHERE attachment_id=? AND link IS NULL").bind(key).run();
        return failure(502,"attachment_upload_failed");
    }
    const saved=await db.prepare("UPDATE feedback_attachment SET link=? WHERE attachment_id=? AND link IS NULL").bind(link,key).run();
    return saved.meta.changes===1 ? json(201,{attachmentId:key}) : failure(409,"attachment_pending",id);
}

async function resolveAttachments(db,data,now) {
    const urls=[];
    for (const id of data.attachments) {
        const asset=await db.prepare("SELECT link,kind FROM feedback_attachment WHERE attachment_id=? AND request_id=? AND created_at>?").bind(id,data.id,now-ASSET_TTL).first();
        if(!asset || !asset.link) throw new InputError("attachment_missing");
        const i=urls.length+1;
        urls.push(asset.kind==="image" ? `![照片 ${i}](${asset.link})` : `[下载录屏 ${i}](${asset.link})`);
    }
    return urls.length ? "\n\n### 附件\n"+urls.join("\n\n") : "";
}

async function purge(env) {
    const now = Math.floor(Date.now()/1000);
    await env.DB.prepare("UPDATE feedback SET contact_ciphertext=NULL WHERE contact_ciphertext IS NOT NULL AND created_at<=?").bind(now-CONTACT_TTL).run();
    await env.DB.prepare("UPDATE feedback SET client_hash=NULL WHERE client_hash IS NOT NULL AND created_at<=?").bind(now-3600).run();
    const hasAttachments=await env.DB.prepare("SELECT 1 FROM sqlite_master WHERE type='table' AND name='feedback_attachment'").first();
    if (hasAttachments) {
        await env.DB.prepare("DELETE FROM feedback_attachment WHERE created_at<=?").bind(now-ASSET_TTL).run();
        await env.DB.prepare("UPDATE feedback_attachment SET client_hash=NULL WHERE client_hash IS NOT NULL AND created_at<=?").bind(now-3600).run();
    }
}

async function lookupReceipt(env,id) {
    if (!settingsReady(env)) return failure(503,"unavailable");
    const row=await env.DB.prepare("SELECT state,issue_number,created_at FROM feedback WHERE request_id=?").bind(id).first();
    if (!row) return failure(404,"not_found");
    if (row.state==="created" && Number.isSafeInteger(row.issue_number) && row.issue_number>0)
        return json(200,{state:"created",feedbackId:id,number:row.issue_number});
    if (["pending","unknown","rejected"].includes(row.state)) {
        const state=row.state==="pending" && Math.floor(Date.now()/1000)-row.created_at>=45 ? "unknown" : row.state;
        return json(200,{state,feedbackId:id});
    }
    return failure(503,"unavailable");
}

async function attachmentHealth(env) {
    const enabled=env.FEEDBACK_ATTACHMENTS_ENABLED==="1";
    let schemaReady=false;
    if (settingsReady(env)) {
        try {
            await env.DB.prepare(`SELECT attachment_id,request_id,slot,fingerprint,client_hash,
                created_at,kind,link,attempted_at,attempts FROM feedback_attachment WHERE 0`).first();
            schemaReady=true;
        } catch {}
    }
    const ready=enabled && schemaReady;
    return json(ready?200:503,{version:1,enabled,schemaReady,ready});
}

export default {
    async fetch(request,env,ctx) {
        const url = new URL(request.url);
        if (url.search) return failure(404,"not_found");
        if (url.pathname === "/healthz" && request.method === "GET") {
            let configured = settingsReady(env);
            if (configured) {
                try {
                    // Trigger SQL schema resolution without reading any actual contact.
                    await env.DB.prepare("SELECT contact_ciphertext FROM feedback WHERE 0").first();
                } catch { configured = false; }
            }
            return json(configured?200:503,{version:1,configured});
        }
        if(url.pathname==="/healthz/attachments" && request.method==="GET") return attachmentHealth(env);
        if(request.method==="GET" && url.pathname.startsWith("/v1/feedback/status/")) {
            const id=url.pathname.slice("/v1/feedback/status/".length);
            if (!UUID4.test(id)) return failure(404,"not_found");
            try { return await lookupReceipt(env,id); }
            catch { return failure(503,"unavailable"); }
        }
        const upload=ATTACHMENT_ROUTE.exec(url.pathname);
        if (upload && request.method==="POST") {
            try { return await handleAttachment(request,env,upload[1],Number(upload[2])); }
            catch(e) { return e instanceof InputError ? failure(e.message==="too_large"?413:400,e.message) : failure(503,"attachments_unavailable"); }
        }
        if (url.pathname !== "/v1/feedback" || request.method !== "POST") return failure(404,"not_found");
        const contentType = request.headers.get("Content-Type")?.split(";",1)[0].trim().toLowerCase();
        if (contentType!=="application/json" || (request.headers.get("Content-Encoding")||"identity").toLowerCase()!=="identity") {
            return failure(415,"invalid_content_type");
        }
        if (!settingsReady(env)) return failure(503,"unavailable");
        try {
            const data = validate(await boundedText(request,MAX_BYTES));
            return await submit(request,env,data,ctx);
        } catch (e) {
            if (e instanceof InputError) return failure(e.message==="too_large"?413:400,e.message);
            return failure(503,"unavailable");
        }
    },
    async scheduled(_controller,env) {
        await purge(env);
    },
};
