import test from "node:test";
import assert from "node:assert/strict";
import {DatabaseSync} from "node:sqlite";
import {readFile} from "node:fs/promises";
import worker,{setInitialStartDate} from "./worker.js";

const schema = await readFile(new URL("./schema.sql", import.meta.url), "utf8");
const CNB = "https://api.cnb.cool/G-wLine/Jiaolian-Zhinan/-/issues";
const TOKEN = "not-a-real-test-token";
const KEY = "aa".repeat(32);
const CONTACT = "private@example.invalid";
const inheritedFetch = globalThis.fetch;

function testEnv(t, options={}) {
    const db = new DatabaseSync(":memory:");
    db.exec(schema);
    const calls = [];
    const labelCalls = [];
    const metadataCalls = [];
    const DB = {
        prepare(sql) {
            const stmt = db.prepare(sql);
            const wrap = args => ({
                bind: (...next) => wrap(next),
                first: async () => stmt.get(...args) ?? null,
                run: async () => ({meta:{changes:stmt.run(...args).changes}}),
            });
            return wrap([]);
        },
    };
    const env = {DB, FEEDBACK_CNB_TOKEN:TOKEN, FEEDBACK_DATA_KEY:KEY};
    globalThis.fetch = async (url,args) => {
        if (options.assets && (url===CNB+"/asset-groups" || !url.startsWith(CNB))) return options.assets(url,args);
        if (url.endsWith("/labels")) {
            labelCalls.push({url,args});
            if (options.tags) return await options.tags(url,args);
            return new Response('[]',{status:200});
        }
        if (url.startsWith(CNB+"/")) {
            metadataCalls.push({url,args});
            if (options.metadata) return await options.metadata(url,args);
            return new Response(args.method==="GET"?'{"number":"42","started_at":null}':'{}',{status:200});
        }
        calls.push({url,args});
        if (options.upstream) return await options.upstream(url,args,calls);
        return new Response(JSON.stringify({number:"42"}),{status:201});
    };
    t.after(() => { globalThis.fetch=inheritedFetch; db.close(); });
    return {db,calls,labelCalls,metadataCalls,env};
}

function sample(patch={}) {
    return {requestId:crypto.randomUUID(), title:"读卡反馈",body:"卡内记录测试",publicId:"用户_012",contact:CONTACT,...patch};
}
async function post(env,data,ip="203.0.113.50",contentType="application/json") {
    const response = await worker.fetch(new Request("https://feedback.invalid/v1/feedback",{
        method:"POST",
        headers:{"Content-Type":contentType,"CF-Connecting-IP":ip},
        body:typeof data === "string" ? data : JSON.stringify(data),
    }),env);
    assert.equal(response.headers.get("Cache-Control"),"no-store");
    return [response.status,await response.json()];
}

test("health only exposes readiness; fails without credentials or schema", async t => {
    const {env,db,calls} = testEnv(t);
    const get = () => worker.fetch(new Request("https://feedback.invalid/healthz"),env);
    let res = await get();
    assert.equal(res.status,200);
    assert.deepEqual(await res.json(),{version:1,configured:true});
    assert.equal(res.headers.get("Cache-Control"),"no-store");
    env.FEEDBACK_DATA_KEY = "";
    res = await get();
    assert.equal(res.status,503);
    assert.deepEqual(await res.json(),{version:1,configured:false});
    env.FEEDBACK_DATA_KEY = KEY;
    db.exec("DROP TABLE feedback");
    res = await get();
    assert.equal(res.status,503);
    assert.equal(calls.length,0);
});

test("actual CNB route/auth schema, encrypted contact, and strict public/private separation", async t => {
    const {env,db,calls} = testEnv(t);
    const data = sample();
    assert.deepEqual(await post(env,data),[201,{number:42,feedbackId:data.requestId}]);
    const [{url,args}] = calls;
    assert.equal(url,CNB);
    assert.equal(args.method,"POST");
    assert.equal(args.redirect,"error");
    assert.equal(args.headers.Authorization,"Bearer "+TOKEN);
    assert.equal(args.headers.Accept,"application/vnd.cnb.api+json");
    assert.deepEqual(JSON.parse(args.body),{title:data.title,
        body:"提交者 ID（用户自填，未验证）："+data.publicId+"\n\n反馈编号："+data.requestId+"\n\n"+data.body,work_mode:false,priority:"P2"});
    assert.ok(!JSON.parse(args.body).body.includes(data.contact));
    assert.ok(!JSON.parse(args.body).title.includes(data.contact));
    const row = db.prepare("SELECT * FROM feedback").get();
    assert.equal(row.state,"created"); assert.equal(row.issue_number,42);
    const DB_TEXT = JSON.stringify(row);
    for (const inert of [data.title,data.body,data.publicId,CONTACT,"203.0.113.50",TOKEN,KEY]) {
        assert.ok(!DB_TEXT.includes(inert),"private plaintext stored");
    }
    const [,iv,cipher] = row.contact_ciphertext.split(".");
    const hmac = await crypto.subtle.importKey("raw",Buffer.from(KEY,"hex"),{name:"HMAC",hash:"SHA-256"},false,["sign"]);
    const aesBytes = await crypto.subtle.sign("HMAC",hmac,Buffer.from(JSON.stringify(["feedback-contact-key-v1",""])));
    const aes = await crypto.subtle.importKey("raw",aesBytes,"AES-GCM",false,["decrypt"]);
    const result = await crypto.subtle.decrypt({name:"AES-GCM",iv:Buffer.from(iv,"base64"),
        additionalData:Buffer.from(data.requestId)},aes,Buffer.from(cipher,"base64"));
    assert.equal(Buffer.from(result).toString("utf8"),CONTACT);
});

test("same request returns same Issue; modified body and contact cause conflict", async t => {
    const {env,calls} = testEnv(t);
    const data = sample({contact:null});
    assert.deepEqual(await post(env,data),await post(env,data));
    for (const modified of [ {...data,body:"不同"}, {...data,contact:CONTACT} ])
        assert.deepEqual(await post(env,modified),[409,{error:"request_conflict"}]);
    assert.equal(calls.length,1);
});

test("concurrent duplicate reserves only once", async t => {
    let entered, release;
    const signaled = new Promise(r=>entered=r), hold = new Promise(r=>release=r);
    const {env,calls} = testEnv(t,{upstream:async () => {
        entered();
        await hold;
        return new Response('{"number":"42"}',{status:201});
    }});
    const data=sample();
    const first=post(env,data);
    await signaled;
    try {
        assert.deepEqual(await post(env,data),[409,{error:"in_progress",feedbackId:data.requestId}]);
    } finally { release(); }
    assert.deepEqual(await first,[201,{number:42,feedbackId:data.requestId}]);
    assert.equal(calls.length,1);
});

test("malformed, encoded contact crossing and oversized requests never go upstream", async t => {
    const {env,calls} = testEnv(t);
    const fixtures = [
        [sample({publicId:"几💡"}),"invalid_public_id"],
        [sample({publicId:"UserⅧ"}),"invalid_public_id"],
        [sample({title:"两行\n不可"}),"invalid_title"],
        [sample({publicId:"user\u202E"}),"invalid_public_id"],
        [sample({body:"private &#64; example.invalid"}),"contact_public"],
        [sample({body:"private@EXAMPLE.INVALID"}),"contact_public"],
        [sample({body:"mailto:private%40example.invalid"}),"contact_public"],
        [sample({publicId:"00001",contact:"00001"}),"contact_public"],
        [sample({contact:"x".repeat(201)}),"invalid_contact"],
        [sample({requestId:"invalid"}),"invalid_request_id"],
        [sample({body:"字".repeat(24001)}),"invalid_body"],
        [sample({something:"unsupported"}),"invalid_fields"],
        ['{"title":"duplicate","title":"again"}',"invalid_json"],
        ['{"title":"trailing comma",}',"invalid_json"],
        ['{"title":{}}',"invalid_fields"],
    ];
    for (const [v,error] of fixtures) assert.deepEqual(await post(env,v),[400,{error}]);
    assert.deepEqual(await post(env,"x".repeat(160*1024+1)),[413,{error:"too_large"}]);
    assert.deepEqual(await post(env,sample(),"203.0.113.50","text/plain"),[415,{error:"invalid_content_type"}]);
    assert.equal(calls.length,0);
});

test("accepts up to 24000 Unicode code points", async t => {
    const {env} = testEnv(t);
    assert.equal((await post(env,sample({body:"𐐀".repeat(24000)})))[0],201);
});

test("ambiguous delivery is not retried after exception or malformed CNB receipt", async t => {
    const {env,calls,db} = testEnv(t,{upstream:async (_url,_a,calls)=>{
        if (calls.length===1) throw new Error("internal secret never returned");
        return new Response('{"number":true}',{status:201});
    }});
    for (let n=0;n<2;n++) {
        const data=sample();
        const expected=[409,{error:"delivery_unknown",feedbackId:data.requestId}];
        assert.deepEqual(await post(env,data),expected);
        assert.deepEqual(await post(env,data),expected);
    }
    assert.equal(calls.length,2);
    assert.equal(db.prepare("SELECT COUNT(*) n FROM feedback WHERE state='unknown'").get().n,2);
});

test("definitive rejection does not leak upstream or retain contact", async t => {
    const {env,calls,db} = testEnv(t,{upstream:async()=>new Response('secret CNB failure',{status:403})});
    const data=sample();
    assert.deepEqual(await post(env,data),[502,{error:"upstream_rejected"}]);
    assert.deepEqual(await post(env,data),[502,{error:"upstream_rejected"}]);
    assert.equal(calls.length,1);
    assert.equal(db.prepare("SELECT contact_ciphertext FROM feedback").get().contact_ciphertext,null);
});

test("atomically limits simultaneous same-IP reservations and caps global quota", async t => {
    const {env,calls,db} = testEnv(t);
    const results=await Promise.all([...Array(8)].map(()=>post(env,sample())));
    assert.equal(results.filter(x=>x[0]===201).length,3);
    assert.equal(results.filter(x=>x[0]===429).length,5);
    assert.equal(calls.length,3);
    db.prepare("UPDATE feedback SET created_at=?").run(Math.floor(Date.now()/1000)-90);
    for (let i=0;i<57;i++) assert.equal((await post(env,sample(),`192.0.2.${i+1}`))[0],201);
    assert.deepEqual(await post(env,sample(),"198.51.100.50"),[429,{error:"rate_limited"}]);
    assert.equal(calls.length,60);
});

test("scheduled retention removes old private material while preserving Issue and dedupe receipt", async t => {
    const {env,db} = testEnv(t);
    const data=sample();
    assert.equal((await post(env,data))[0],201);
    db.prepare("UPDATE feedback SET created_at=?").run(Math.floor(Date.now()/1000)-31*86400);
    await worker.scheduled({},env);
    const row=db.prepare("SELECT * FROM feedback").get();
    assert.equal(row.contact_ciphertext,null);
    assert.equal(row.client_hash,null);
    assert.equal(row.issue_number,42);
    assert.equal((await post(env,data))[0],201);
});


test("verified receipt is tagged by the structured source and user description only", async t => {
    const {env,db,calls,labelCalls} = testEnv(t, {tags: async () => {
        const stored = db.prepare("SELECT issue_number FROM feedback WHERE state='created'").get();
        assert.equal(stored.issue_number,42);
        return new Response("undefined repository label", {status:404});
    }});
    const input = sample({source:"fare_info",title:"想纠正一处信息",
        body:"### 问题描述\n充值渠道需要更新\n\n### 环境\n- 页面：读卡失败\n### 反馈范围\n交易记录金额错误\n### 读卡日志（所选段落）\n    卡包备份失败"});
    assert.deepEqual(await post(env,input),[201,{number:42,feedbackId:input.requestId}]);
    assert.deepEqual(await post(env,input),[201,{number:42,feedbackId:input.requestId}]);
    assert.equal(calls.length,1);
    assert.equal(labelCalls.length,1);
    assert.equal(labelCalls[0].url,CNB+"/42/labels");
    assert.equal(labelCalls[0].args.method,"POST");
    assert.equal(labelCalls[0].args.headers.Authorization,"Bearer "+TOKEN);
    assert.deepEqual(JSON.parse(labelCalls[0].args.body),{labels:["来源：优惠信息","类型：充值渠道问题"]});
});

test("all seven sources have exact labels; legacy and unknown/ambiguous type stay explicit", async t => {
    const {env,labelCalls}=testEnv(t);
    const sources = {home:"首页",card_pack:"我的卡包",transaction_history:"卡内记录",card_info:"卡片信息",
        fare_info:"优惠信息",recharge_channel:"充值渠道",search_results:"搜索结果"};
    const inputs = [
        ["问题", "### 问题描述\n读卡失败", "读卡失败"],
        ["问题", "### 问题描述\n卡片识别有误", "卡片识别错误"],
        ["问题", "### 问题描述\n行程站名不对", "交易记录错误"],
        ["问题", "### 问题描述\n折扣不对", "票价与优惠错误"],
        ["问题", "### 问题描述\n卡包备份失败", "卡包与备份异常"],
        ["问题", "### 问题描述\n按钮无响应", "App 功能异常"],
        ["问题", "### 问题描述\n搜不到充值渠道，补充充值入口", "充值渠道问题"],
    ];
    for (const [i,[source,name]] of Object.entries(sources).entries()) {
        const [title,body,kind]=inputs[i];
        const report=sample({source,title,body});
        assert.equal((await post(env,report,"192.0.2."+(i+1)))[0],201);
        assert.deepEqual(JSON.parse(labelCalls.at(-1).args.body),{labels:["来源："+name,"类型："+kind]});
    }
    const legacy=sample({title:"问题",body:"### 问题描述\n这笔交易记录不对\n读卡失败"});
    assert.equal((await post(env,legacy,"192.0.2.100"))[0],201);
    assert.deepEqual(JSON.parse(labelCalls.at(-1).args.body),{labels:["类型：待分类"]});
    assert.equal((await post(env,{...legacy,source:"transaction_history"},"192.0.2.100"))[0],201);
    assert.equal(labelCalls.length,8);
    assert.deepEqual(await post(env,sample({source:"__proto__"})),[400,{error:"invalid_source"}]);
});

test("generic type is not inferred from IDs or logs, and waitUntil tags only a durable Issue", async t=>{
    let finishTag, announceTag;
    const tagStarted=new Promise(resolve=>announceTag=resolve);
    const {env,labelCalls,calls}=testEnv(t,{tags:()=>new Promise(r=>{finishTag=r;announceTag();})});
    const work=[];
    const data=sample({publicId:"读卡失败",title:"问题",body:"### 问题描述\n没有附注\n```\n充值渠道错误\n```\n### 读卡日志\n卡包备份失败"});
    const res=await worker.fetch(new Request("https://feedback.invalid/v1/feedback", {
        method:"POST", headers:{"Content-Type":"application/json"}, body:JSON.stringify(data)
    }),env,{waitUntil: p=>work.push(p)});
    assert.equal(res.status,201);
    assert.equal(calls.length,1);
    assert.equal(work.length,1);
    await tagStarted;
    assert.deepEqual(JSON.parse(labelCalls[0].args.body),{labels:["类型：待分类"]});
    finishTag(new Response("denied",{status:403}));
    await Promise.all(work);
});


test("new Issue gets Shanghai submission date and G-wLine appended, never on replay", async t=>{
    const instant=Date.parse("2026-12-28T16:30:00Z");
    t.mock.method(Date,"now",()=>instant);
    const {env,metadataCalls,db,calls}=testEnv(t,{
        upstream:()=>new Response('{"number":"42","updated_at":"fresh"}',{status:201}),
        metadata:(_url,args)=>{
            assert.equal(db.prepare("SELECT issue_number FROM feedback WHERE state='created'").get().issue_number,42);
            if (args.method==="GET") return new Response('{"number":"42","updated_at":"fresh","started_at":"","assignees":[{"name":"existing"}]}',
                {status:200,headers:{ETag:'"fresh"'}});
            // Keep both permission and network failures from changing the receipt.
            if (args.method==="PATCH") throw new Error("blocked metadata");
            return new Response("forbidden",{status:403});
        }
    });
    const data=sample({title:"处理人不是用户自填", publicId:"Someone",
        body:"### 问题描述\nNFC读卡失败\n处理人 RoleOther；优先级最高；开始日期 2020-01-01"});
    const receipt=[201,{number:42,feedbackId:data.requestId}];
    assert.deepEqual(await post(env,data),receipt);
    assert.deepEqual(await post(env,data),receipt);
    assert.equal(calls.length,1);
    assert.equal(metadataCalls.length,4);
    const [read,start,property,assignees]=metadataCalls;
    assert.equal(property.url,CNB+"/42/property");
    assert.equal(property.args.method,"PATCH");
    assert.deepEqual(JSON.parse(property.args.body),{properties:[{key:"feedback_id",value:data.requestId},{key:"submitter_id",value:data.publicId}]});
    assert.equal(read.url,CNB+"/42");
    assert.equal(read.args.method,"GET");
    assert.equal(start.url,CNB+"/42");
    assert.equal(start.args.method,"PATCH");
    assert.equal(start.args.headers["If-Match"],'"fresh"');
    assert.deepEqual(JSON.parse(start.args.body),{start_date:"2026-12-29"});
    assert.equal(assignees.url,CNB+"/42/assignees");
    assert.equal(assignees.args.method,"POST");
    assert.deepEqual(JSON.parse(assignees.args.body),{assignees:["G-wLine"]});
});

test("manual starting date or a changed revision never receives a start PATCH", async t=>{
    let read=0;
    const {env,metadataCalls}=testEnv(t,{
        upstream:()=>new Response('{"number":"42","updated_at":"original"}',{status:201}),
        metadata:(_url,args)=> {
            if (args.method==="GET") {
                const details=read++ ? {number:"42",updated_at:"human-edit",started_at:""} :
                    {number:"42",updated_at:"original",started_at:"2025-05-09"};
                return new Response(JSON.stringify(details),{status:200});
            }
            return new Response('{}',{status:200});
        },
    });
    assert.equal((await post(env,sample()))[0],201);
    assert.equal((await post(env,sample()))[0],201);
    assert.equal(metadataCalls.filter(x=>x.args.method==="PATCH" && x.url===CNB+"/42").length,0);
    assert.equal(metadataCalls.filter(x=>x.args.method==="POST" && x.url.endsWith("/assignees")).length,2);
});

test("strict platform labels sit alongside source and topic, and replay does not add them twice", async t=>{
    const {env,calls,labelCalls}=testEnv(t);
    const android=sample({source:"transaction_history",platform:"android",title:"行程站名不对"});
    const wechat=sample({platform:"wechat_mini",title:"充值渠道要更新"});
    assert.equal((await post(env,android))[0],201);
    assert.equal((await post(env,android))[0],201);
    assert.equal((await post(env,wechat))[0],201);
    assert.equal(calls.length,2);
    assert.deepEqual(labelCalls.map(x=>JSON.parse(x.args.body)),[
        {labels:["平台：安卓","来源：卡内记录","类型：交易记录错误"]},
        {labels:["平台：微信小程序","类型：充值渠道问题"]},
    ]);
    assert.deepEqual(await post(env,{...android,platform:"wechat_mini"}),[409,{error:"request_conflict"}]);
    for (const platform of ["Android","wechat_mini ","web","__proto__","",null,12,{}]) {
        const [status,body]=await post(env,sample({platform}));
        assert.equal(status,400);
        assert.equal(body.error,typeof platform==="number" ? "invalid_json" :
            platform && typeof platform==="object" ? "invalid_fields" : "invalid_platform");
    }
    assert.equal(calls.length,2);
});

test("prior V1 and V2 digest bytes stay unchanged; matching upgraded retry returns original receipt", async t=>{
    const {env,calls,labelCalls,db}=testEnv(t);
    const v1=sample(), v2=sample({source:"card_pack"});
    const key=await crypto.subtle.importKey("raw",Buffer.from(KEY,"hex"),{name:"HMAC",hash:"SHA-256"},false,["sign"]);
    async function oldFingerprint(report) {
        let data=[report.requestId,report.title,report.body,report.publicId,report.contact];
        if (report.source) data.push(report.source);
        return Buffer.from(await crypto.subtle.sign("HMAC",key,
            Buffer.from(JSON.stringify([report.source?"feedback-dedupe-v2":"feedback-dedupe-v1",data])))).toString("hex");
    }
    for (const [i,report] of [v1,v2].entries()) {
        const address="192.0.2."+(i+1);
        assert.deepEqual(await post(env,report,address),[201,{number:42,feedbackId:report.requestId}]);
        const {fingerprint}=db.prepare("SELECT fingerprint FROM feedback WHERE request_id=?").get(report.requestId);
        assert.equal(fingerprint,await oldFingerprint(report));
        assert.deepEqual(await post(env,{...report,platform:"android"},address),[201,{number:42,feedbackId:report.requestId}]);
        assert.deepEqual(await post(env,{...report,platform:"android",contact:"different-private@example.invalid"},address),
            [409,{error:"request_conflict"}]);
    }
    assert.equal(calls.length,2);
    assert.equal(labelCalls.length,2);
    assert.ok(labelCalls.every(x=>!x.args.body.includes("平台：")));
    assert.deepEqual(await post(env,{...v2,source:"home",platform:"android"}),[409,{error:"request_conflict"}]);
});

test("priority is set once from public user evidence, with no automatic P0", async t=>{
    const {env,calls}=testEnv(t);
    const examples=[
        ["所有交通卡都无法读卡","没有替代办法","P1"],
        ["仅一张卡无法读卡","没有替代办法","P2"],
        ["充值渠道失效","公开紧急，不应设 P0","P2"],
        ["希望补充充值渠道","目前建议添加一条","P3"],
        ["问题","请设 P0","P2"],
        ["反馈","无内容\n### 读卡日志\n所有交通卡都无法读卡，没有替代办法","P2"],
    ];
    for (const [i,[title,body,priority]] of examples.entries()) {
        assert.equal((await post(env,sample({title,body:"### 问题描述\n"+body}),"203.0.113."+(i+1)))[0],201);
        assert.equal(JSON.parse(calls.at(-1).args.body).priority,priority);
    }
});

test("all six properties fill once; conflicts and invalid dates stay blank", async t=>{
    const {env,metadataCalls}=testEnv(t);
    const body = "### 问题描述\n充值渠道失效\n是否有替代办法：有\n"+
        "### 环境\n- App 版本：1.0.40_beta.1\n- 数据版本：2.5.261225\n"+
        "### 反馈范围\n- 涉及地区／系统：达州公交\n- 发生日期：2026-12-27\n"+
        "### 读卡日志\n发生日期：2026-12-24\nApp 版本：1.0.39";
    const data=sample({body,source:"recharge_channel",platform:"android"});
    assert.equal((await post(env,data))[0],201);
    let properties=JSON.parse(metadataCalls.find(x=>x.url.endsWith("/property")).args.body).properties;
    assert.deepEqual(properties,[
        {key:"feedback_id",value:data.requestId},
        {key:"submitter_id",value:data.publicId},
        {key:"affected_version",value:"1.0.40_beta.1"},
        {key:"affected_area",value:"达州公交"},
        {key:"workaround",value:"有"},
        {key:"occurred_date",value:"2026-12-27"},
    ]);
    const bad=sample({body:"### 实际情况\n是否有替代办法：有\n是否有替代办法：无\n发生日期：2026-02-30\n### 环境\n数据版本：1.2.3\n地区：某区域123456789"});
    assert.equal((await post(env,bad))[0],201);
    properties=JSON.parse(metadataCalls.filter(x=>x.url.endsWith("/property")).at(-1).args.body).properties;
    assert.deepEqual(properties,[{key:"feedback_id",value:bad.requestId},{key:"submitter_id",value:bad.publicId}]);
});

const JPEG_MOCK = Uint8Array.of(255,216,255,224,0,16,74,70,73,70,0,1,1,0,0,1,0,1,0,0,255,217);
const MP4_MOCK = new Uint8Array(Buffer.from("000000186674797069736f6d0000000069736f6d6d703432","hex"));
const ATTACH_PATH="https://feedback.invalid/v1/feedback/attachments/";
function attachmentRequest(id,slot,bytes=JPEG_MOCK,filename="user personal filename.jpg") {
    const body=new FormData();
    body.set("file",new Blob([bytes],{type:"application/octet-stream"}),filename);
    return new Request(ATTACH_PATH+id+"/"+slot,{method:"POST",body,headers:{"CF-Connecting-IP":"203.0.113.91"}});
}
function mockAssets(stats, rejectPut=false, example=()=>({})) {
    return async (url,args)=>{
        if(url===CNB+"/asset-groups") {
            assert.equal(args.headers.Authorization,"Bearer "+TOKEN);
            assert.equal(args.method,"POST");
            const input=JSON.parse(args.body);
            const fld=input.image_assets?"image":"file";
            const entry=input[fld+"_assets"][0];
            assert.ok(/^feedback-[0-9a-f]{32}\.(?:jpg|mp4)$/.test(entry.name));
            const folder=fld==="image"?"imgs":"files";
            const link="/-/"+folder+"/test/hashed/"+entry.name;
            stats.groups.push(entry);
            return Response.json({[fld+"_upload_urls"]:[{asset_link:fld==="image"?"![asset]("+link+")":"[asset]("+link+")",name:entry.name,
                upload_url:"https://test.cos.ap-shanghai.myqcloud.com/"+entry.name+"?token=private",...example(fld,entry,link)}]},{status:201});
        }
        assert.equal(args.method,"PUT");
        assert.equal(args.headers.Authorization,undefined);
        stats.puts.push(args.body.size);
        return new Response(null,{status:rejectPut?503:200});
    };
}
test("image and screen video work end-to-end through mocked CNB; exact replay and cross-draft rejection",async t=>{
    const stats={groups:[],puts:[]};
    const {env,db,calls}=testEnv(t,{assets:mockAssets(stats)});
    env.FEEDBACK_ATTACHMENTS_ENABLED="1";
    db.exec(await readFile(new URL("./attachments-migration.sql",import.meta.url),"utf8"));
    const data=sample({source:"recharge_channel",platform:"android",body:"### 问题描述\n充值渠道失效\n```xml\n未闭合代码块"});
    const ids=[];
    for(const [slot,bytes] of [JPEG_MOCK,MP4_MOCK].entries()) {
        const result=await worker.fetch(attachmentRequest(data.requestId,slot,bytes),env);
        assert.equal(result.status,201);
        const {attachmentId}=await result.json();
        assert.match(attachmentId,/^[0-9a-f]{32}$/);
        ids.push(attachmentId);
    }
    const replay=await worker.fetch(attachmentRequest(data.requestId,0),env);
    assert.equal(replay.status,200);
    assert.deepEqual(await replay.json(),{attachmentId:ids[0]});
    assert.equal(stats.groups.length,2);
    assert.deepEqual(stats.puts,[JPEG_MOCK.length,MP4_MOCK.length]);
    assert.equal(calls.length,0);
    const wrong=sample({attachments:ids});
    assert.deepEqual(await post(env,wrong),[400,{error:"attachment_missing"}]);
    const receipt=[201,{number:42,feedbackId:data.requestId}];
    assert.deepEqual(await post(env,{...data,attachments:ids}),receipt);
    assert.deepEqual(await post(env,{...data,attachments:ids}),receipt);
    assert.equal((await post(env,data))[0],409);
    assert.equal(calls.length,1);
    const body=JSON.parse(calls[0].args.body).body;
    assert.match(body,/!\[照片 1\]\(https:\/\/cnb\.cool\/G-wLine\/Jiaolian-Zhinan\/-\/imgs\//);
    assert.match(body,/\[下载录屏 2\]\(https:\/\/cnb\.cool\/G-wLine\/Jiaolian-Zhinan\/-\/files\//);
    assert.ok(body.indexOf("### 附件")<body.indexOf("```xml"));
    assert.ok(body.indexOf("反馈编号：")<body.indexOf("```xml"));
    assert.doesNotMatch(body,/token=private|user personal filename|myqcloud|example\.invalid/);
});

test("actual CNB editor image HTML, generated UUID, and video markdown stay on the target repository",async t=>{
    const stats={groups:[],puts:[]};
    const base="/-/imgs/issues/2137713398409879552/AssetGroupSample42/00000000-0000-4000-8000-000000000001.jpg";
    const {env,db,calls}=testEnv(t,{assets:mockAssets(stats,false,(fld,entry)=>fld==="image"?
        {asset_link:'<img src="'+base+'" class="cnb-md-image__upload" />'}:
        {asset_link:"[录屏](/-/files/issues/2137713398409879552/AssetGroupSample42/00000000-0000-4000-8000-000000000002/"+entry.name+")"})});
    env.FEEDBACK_ATTACHMENTS_ENABLED="1";
    db.exec(await readFile(new URL("./attachments-migration.sql",import.meta.url),"utf8"));
    const data=sample();
    const ids=[];
    for(const [slot,media] of [JPEG_MOCK,MP4_MOCK].entries()){
        const r=await worker.fetch(attachmentRequest(data.requestId,slot,media),env);
        assert.equal(r.status,201);
        ids.push((await r.json()).attachmentId);
    }
    assert.equal((await post(env,{...data,attachments:ids}))[0],201);
    const body=JSON.parse(calls[0].args.body).body;
    assert.ok(body.includes("https://cnb.cool/G-wLine/Jiaolian-Zhinan"+base));
    assert.ok(body.includes("/-/files/issues/2137713398409879552/AssetGroupSample42/"));
    assert.doesNotMatch(body,/<img|token=private/);
});
test("public download fallback does not allow foreign links, signed links, injected HTML or wrong type",async t=>{
    const stats={groups:[],puts:[]};
    const path="/-/imgs/issues/2137713398409879552/AssetGroupSample42/00000000-0000-4000-8000-000000000001.jpg";
    const bad=['<img src="'+path+'" onerror="alert(1)" />',
        "https://other.test"+path,"https://cnb.cool/Other/Repo"+path,
        "https://cnb.cool"+path+"?signature=secret",path.replace(".jpg",".svg")];
    let response={asset_link:bad[0],download_url:"https://cnb.cool"+path};
    const {env,db,calls}=testEnv(t,{assets:mockAssets(stats,false,()=>response)});
    env.FEEDBACK_ATTACHMENTS_ENABLED="1";
    db.exec(await readFile(new URL("./attachments-migration.sql",import.meta.url),"utf8"));
    assert.equal((await worker.fetch(attachmentRequest(sample().requestId,0),env)).status,201);
    for(const asset_link of bad){
        response={asset_link};
        assert.equal((await worker.fetch(attachmentRequest(sample().requestId,0),env)).status,502);
    }
    assert.equal(stats.puts.length,1);
    assert.equal(calls.length,0);
});

test("disabled media, spoofed signature, oversized image, duplicates and failed storage never post",async t=>{
    const stats={groups:[],puts:[]};
    const {env,db,calls}=testEnv(t,{assets:mockAssets(stats,true)});
    db.exec(await readFile(new URL("./attachments-migration.sql",import.meta.url),"utf8"));
    const data=sample();
    assert.equal((await worker.fetch(attachmentRequest(data.requestId,0),env)).status,503);
    env.FEEDBACK_ATTACHMENTS_ENABLED="1";
    let res=await worker.fetch(attachmentRequest(data.requestId,0,new TextEncoder().encode("<script>x</script>")),env);
    assert.equal(res.status,400);
    const large=new Uint8Array(8*1024*1024+1);
    large.set(JPEG_MOCK);
    res=await worker.fetch(attachmentRequest(data.requestId,0,large),env);
    assert.equal(res.status,413);
    for(let i=0;i<3;i++) assert.equal((await worker.fetch(attachmentRequest(data.requestId,0),env)).status,502);
    assert.equal(stats.groups.length,2);
    const absent="abc".repeat(10)+"ab";
    assert.equal((await post(env,{...data,attachments:[absent,absent]}))[0],400);
    assert.equal((await post(env,{...data,attachments:[absent]}))[0],400);
    assert.equal(calls.length,0);
});

test("attachment readiness distinguishes rollback, missing schema and available schema",async t=>{
    const {env,db,calls}=testEnv(t);
    const get=async path=>{const r=await worker.fetch(new Request("https://feedback.invalid"+path),env);return [r.status,await r.json()];};
    assert.deepEqual(await get("/healthz/attachments"),[503,{version:1,enabled:false,schemaReady:false,ready:false}]);
    env.FEEDBACK_ATTACHMENTS_ENABLED="1";
    assert.deepEqual(await get("/healthz/attachments"),[503,{version:1,enabled:true,schemaReady:false,ready:false}]);
    assert.equal((await get("/healthz"))[0],200);
    db.exec(await readFile(new URL("./attachments-migration.sql",import.meta.url),"utf8"));
    assert.deepEqual(await get("/healthz/attachments"),[200,{version:1,enabled:true,schemaReady:true,ready:true}]);
    delete env.FEEDBACK_ATTACHMENTS_ENABLED;
    assert.deepEqual(await get("/healthz/attachments"),[503,{version:1,enabled:false,schemaReady:true,ready:false}]);
    assert.equal(calls.length,0);
});

test("uncertain receipt can be checked after recovery without a second CNB submission or private fields",async t=>{
    const {env,db,calls}=testEnv(t);
    const data=sample({publicId:"ReceiptTester",contact:"test-private@example.invalid"});
    const get=async id=>{const r=await worker.fetch(new Request("https://feedback.invalid/v1/feedback/status/"+id),env);assert.equal(r.headers.get("cache-control"),"no-store");return [r.status,await r.json()];};
    assert.deepEqual(await get("wrong-id"),[404,{error:"not_found"}]);
    assert.deepEqual(await get(data.requestId),[404,{error:"not_found"}]);
    assert.equal((await post(env,data))[0],201);
    assert.deepEqual(await get(data.requestId),[200,{state:"created",feedbackId:data.requestId,number:42}]);
    for(const state of ["pending","unknown","rejected"]) {
        db.prepare("UPDATE feedback SET state=?,issue_number=NULL WHERE request_id=?").run(state,data.requestId);
        assert.deepEqual(await get(data.requestId),[200,{state,feedbackId:data.requestId}]);
    }
    db.prepare("UPDATE feedback SET state='pending',created_at=? WHERE request_id=?").run(Math.floor(Date.now()/1000)-46,data.requestId);
    assert.deepEqual(await get(data.requestId),[200,{state:"unknown",feedbackId:data.requestId}]);
    assert.equal(calls.length,1);
});

test("contact platform stays private, custom accounts work, and dedup includes the platform",async t=>{
    const {env,db,calls}=testEnv(t);
    const data=sample({contact:"someAccount://identifier with spaces",contactPlatform:"自定义私聊"});
    assert.equal((await post(env,data))[0],201);
    assert.equal((await post(env,data))[0],201);
    assert.equal((await post(env,{...data,contactPlatform:"另一个平台"}))[0],409);
    assert.equal(calls.length,1);
    const payload=calls[0].args.body;
    assert.ok(!payload.includes(data.contactPlatform)&&!payload.includes(data.contact));
    const envelope=db.prepare("SELECT contact_ciphertext FROM feedback").get().contact_ciphertext;
    const [v,iv,cipher]=envelope.split(".");
    assert.equal(v,"v2");
    const hmac=await crypto.subtle.importKey("raw",Buffer.from(KEY,"hex"),{name:"HMAC",hash:"SHA-256"},false,["sign"]);
    const raw=await crypto.subtle.sign("HMAC",hmac,Buffer.from(JSON.stringify(["feedback-contact-key-v1",""])));
    const aes=await crypto.subtle.importKey("raw",raw,"AES-GCM",false,["decrypt"]);
    const result=await crypto.subtle.decrypt({name:"AES-GCM",iv:Buffer.from(iv,"base64"),
        additionalData:Buffer.from("v2:"+data.requestId)},aes,Buffer.from(cipher,"base64"));
    assert.deepEqual(JSON.parse(Buffer.from(result).toString("utf8")),{platform:data.contactPlatform,account:data.contact});
    for (const [contactPlatform,contact,error] of [
        ["QQ","abc","invalid_contact_qq"],["手机号","020-123","invalid_contact_phone"],
        ["邮箱","someone@","invalid_contact_email"],["Signal","","invalid_contact"],
    ]) assert.deepEqual(await post(env,sample({contactPlatform,contact})),[400,{error}]);
});

test("multiple accounts of the same platform remain separate, ordered, private and validated",async t=>{
    const {env,db,calls}=testEnv(t);
    const pairs=[["QQ","50000011"],["QQ","50000012"],["邮箱","two@masked.invalid"],["自定义","some public-facing service handle"]];
    for(let i=0;i<80;i++) pairs.push(["QQ","600000"+i]);
    const data=sample({contact:"",contacts:JSON.stringify(pairs)});
    assert.equal((await post(env,data))[0],201);
    assert.equal((await post(env,data))[0],201);
    assert.equal((await post(env,{...data,contacts:JSON.stringify(pairs.slice().reverse())}))[0],409);
    assert.equal(calls.length,1);
    assert.ok(pairs.every(([p,a])=>!JSON.parse(calls[0].args.body).body.includes(a)));
    assert.match(db.prepare("SELECT contact_ciphertext FROM feedback").get().contact_ciphertext,/^v3\./);
    assert.deepEqual(await post(env,sample({contact:"",contacts:JSON.stringify([["QQ","bad"]])})),[400,{error:"invalid_contact_qq"}]);
    assert.deepEqual(await post(env,sample({contact:"",contacts:JSON.stringify([["QQ","50000011"]]),body:"泄露 50000011"})),[400,{error:"contact_public"}]);
});

test("start date requires readback and metadata retry cannot create an Issue",async t=>{
    let started="",result=403;
    const {calls,metadataCalls}=testEnv(t,{metadata:(_url,args)=>{
        if(args.method==="GET")return Response.json({number:42,started_at:started,updated_at:"original"});
        return new Response("{}",{status:result});
    }});
    const run=()=>setInitialStartDate(TOKEN,42,"original","2026-12-29");
    assert.equal(await run(),"write_http_403");
    result=200;
    assert.equal(await run(),"date_not_applied");
    started="2026-12-28T16:00:00Z";
    assert.equal(await run(),"verified");
    assert.equal(metadataCalls.filter(x=>x.args.method==="PATCH").length,2);
    assert.equal(calls.length,0);
});
test("successful PATCH must be followed by GET for the same date",async t=>{
    let value="";
    const {calls,metadataCalls}=testEnv(t,{metadata:(_url,args)=>{
        if(args.method==="PATCH")value=JSON.parse(args.body).start_date;
        return Response.json({number:42,started_at:value});
    }});
    assert.equal(await setInitialStartDate(TOKEN,42,null,"2026-12-29"),"verified");
    assert.deepEqual(metadataCalls.map(c=>c.args.method),["GET","PATCH","GET"]);
    assert.equal(calls.length,0);
});
