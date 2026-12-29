import {createGoogleAuth,googleSettingsValid} from "./google-auth.mjs";

const securityHeaders = {
  "cache-control":"private, no-store, max-age=0",
  "content-type":"text/html; charset=utf-8",
  "content-security-policy":"default-src 'none'; style-src 'unsafe-inline'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'",
  "referrer-policy":"no-referrer",
  "x-content-type-options":"nosniff",
  "x-frame-options":"DENY",
  "x-robots-tag":"noindex, nofollow, noarchive",
};
const TTL = 30 * 86400;
const UUID4 = /^[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}$/;
const enc = new TextEncoder();
function escape(value) {
  return String(value).replace(/[&<>"']/g,c=>({"&":"&amp;","<":"&lt;",">":"&gt;",'"':"&quot;","'":"&#39;"})[c]);
}
function respond(status,title,body,sameOriginForm=false) {
  return new Response("<!doctype html><html lang=zh-CN><meta charset=utf-8>"+
    '<meta name="viewport" content="width=device-width,initial-scale=1">'+
    "<title>"+escape(title)+"</title>"+
    "<style>body{font:16px/1.6 system-ui,sans-serif;margin:8vh auto;max-width:34rem;padding:0 1rem;color:#12263b}"+
    "input,button{font:inherit;padding:.45rem .7rem;margin:.4rem .4rem .4rem 0}pre{white-space:pre-wrap;overflow-wrap:anywhere;background:#eef4fa;padding:1rem}</style>"+
    "<main><h1>"+escape(title)+"</h1>"+body+"</main></html>",{status,headers:sameOriginForm?{...securityHeaders,"referrer-policy":"same-origin"}:securityHeaders});
}
function settingsValid(env,url) {
  return url.origin===env.ADMIN_ORIGIN && url.protocol==="https:" && typeof env.ADMIN_EMAIL==="string" &&
    /^[A-Za-z0-9._+-]+@gmail\.com$/i.test(env.ADMIN_EMAIL) && /^[a-f0-9]{64}$/.test(env.FEEDBACK_DATA_KEY) &&
    googleSettingsValid(env) && !!env.DB;
}
function fromB64(s) {
  if(!/^[A-Za-z0-9+/]+={0,2}$/.test(s)) throw new Error();
  return Uint8Array.from(atob(s),c=>c.charCodeAt(0));
}
async function decrypt(keyHex,id,envelope) {
  if(!UUID4.test(id)||typeof envelope!=="string"||envelope.length>300000) throw new Error();
  const [version,iv,ct,...rest]=envelope.split(".");
  if(!["v1","v2","v3"].includes(version)||!iv||!ct||rest.length) throw new Error();
  const nonce=fromB64(iv);
  if(nonce.length!==12) throw new Error();
  const key=await crypto.subtle.importKey("raw",Uint8Array.from(keyHex.match(/../g),x=>parseInt(x,16)),{name:"HMAC",hash:"SHA-256"},false,["sign"]);
  const raw=await crypto.subtle.sign("HMAC",key,enc.encode(JSON.stringify(["feedback-contact-key-v1",""])));
  const aes=await crypto.subtle.importKey("raw",raw,"AES-GCM",false,["decrypt"]);
  const clear=await crypto.subtle.decrypt({name:"AES-GCM",iv:nonce,additionalData:enc.encode(version==="v1"?id:version+":"+id)},aes,fromB64(ct));
  const text=new TextDecoder("utf-8",{fatal:true}).decode(clear);
  if(version==="v1") return [{platform:"",account:text}];
  const parsed=JSON.parse(text);
  const contacts=version==="v3"&&Array.isArray(parsed)?parsed.map(x=>Array.isArray(x)&&x.length===2?{platform:x[0],account:x[1]}:null):[parsed];
  if(!Array.isArray(contacts)||contacts.length===0||
      contacts.some(r=>!r||typeof r.platform!=="string"||typeof r.account!=="string"||!r.account)) throw new Error();
  return contacts;
}

export function createHandler(auth=createGoogleAuth(), now=()=>Math.floor(Date.now()/1000)) {
  return async function handle(request,env) {
    try {
      const url=new URL(request.url);
      if(!settingsValid(env,url)) return respond(503,"查询页尚未启用","");
      if(url.pathname==="/auth/google/callback"&&request.method==="GET") return auth.complete(request,url,env,securityHeaders,now());
      if(url.pathname==="/login"&&request.method==="GET") return auth.start(url,env,securityHeaders,now());
      if(url.pathname==="/login-denied"&&request.method==="GET") return respond(403,"登录未成功",'<p>请使用获准的 Gmail 重新登录。</p><a href="/login">使用 Google 登录</a>');
      if(url.pathname==="/logout"&&request.method==="POST"&&request.headers.get("Origin")===url.origin) return auth.signOut(securityHeaders);
      if(!await auth.allowed(request,env,now())) {
        if (request.method!=="GET") return respond(403,"没有访问权限","");
        const number=/^\/issue\/([1-9][0-9]{0,9})$/.exec(url.pathname)?.[1];
        if (!number && url.pathname!=="/") return respond(404,"页面不存在","");
        return respond(401,"请先登录",'<p>联系方式仅向管理员开放。</p><a href="/login'+(number?"?issue="+number:"")+'">使用 Google 登录</a>');
      }
      if(url.pathname==="/" && request.method==="GET") {
        return respond(200,"反馈联系方式",
          '<p>只显示用户为处理反馈而留下的联系方式。请勿转发到公开区域。</p>'+
          '<form action="/lookup" method="get"><label>Issue 编号 <input name="issue" inputmode="numeric" pattern="[1-9][0-9]{0,9}" required></label><button>继续</button></form><form method="post" action="/logout"><button>退出登录</button></form>',true);
      }
      if(url.pathname==="/lookup"&&request.method==="GET") {
        const issue=url.searchParams.get("issue");
        if(/^[1-9][0-9]{0,9}$/.test(issue||"")) return new Response(null,{status:303,headers:{...securityHeaders,location:"/issue/"+issue}});
        return respond(400,"Issue 编号无效","");
      }
      const m=/^\/issue\/([1-9][0-9]{0,9})$/.exec(url.pathname);
      if(!m || url.search) return respond(404,"页面不存在","");
      const n=Number(m[1]);
      const title="Issue #"+n;
      if(request.method==="GET") {
        return respond(200,title,'<p>只查看该条反馈，不会打开其他记录。</p>'+
          '<form method="post"><button>查看联系方式</button></form>',true);
      }
      if(request.method!=="POST") return respond(405,"不支持该请求","");
      if(request.headers.get("Origin")!==url.origin) return respond(403,"请求来源不匹配","");
      const {results}=await env.DB.prepare(
        "SELECT request_id,contact_ciphertext FROM feedback WHERE issue_number=? AND state='created' AND created_at>? ORDER BY created_at DESC LIMIT 2"
      ).bind(n,now()-TTL).all();
      if(results.length!==1||!results[0].contact_ciphertext) return respond(404,title,"<p>没有可查看的联系方式。</p>");
      const clear=await decrypt(env.FEEDBACK_DATA_KEY,results[0].request_id,results[0].contact_ciphertext);
      return respond(200,title,clear.map((c,i)=>"<h2>"+"联系方式 "+(i+1)+
        "</h2><dl><dt>平台</dt><dd>"+escape(c.platform||"未填写")+"</dd><dt>账号</dt><dd><pre>"+escape(c.account)+
        "</pre></dd></dl>").join("")+"<p>仅供处理本条反馈使用。</p>");
    } catch {
      // No user data, secrets, or exception text in logs and errors.
      return respond(503,"暂时无法读取","");
    }
  };
}
export default {fetch:createHandler()};
