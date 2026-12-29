import {test} from "node:test";
import assert from "node:assert/strict";
import {DatabaseSync} from "node:sqlite";
import {readFile} from "node:fs/promises";
import {createLocalJWKSet,exportJWK,generateKeyPair,SignJWT} from "jose";
import {createHandler} from "./worker.mjs";
import {createGoogleAuth} from "./google-auth.mjs";

const {publicKey,privateKey}=await generateKeyPair("RS256");
const jwk={...await exportJWK(publicKey),kid:"test"};
const origin="https://contact.example";
const issuer="https://accounts.google.com";
const epoch=Math.floor(Date.now()/1000);
const email="owner@gmail.com";
const aud="private-contact-session";
const client="123456-test.apps.googleusercontent.com";
const sessionKey="34".repeat(32);
const key="12".repeat(32);
const uuid="f9424ce4-ea0d-468c-bef7-f3849e6e8e9b";
const title="<example@invalid.test>";
const handler=createHandler(createGoogleAuth(),()=>epoch);

async function token({user=email,iss=origin,target=aud,expiry=epoch+600}={}) {
  return new SignJWT({email:user,sub:"owner-test-id"}).setProtectedHeader({alg:"HS256",typ:"JWT"}).setIssuer(iss)
    .setAudience(target).setIssuedAt(epoch).setExpirationTime(expiry).sign(Buffer.from(sessionKey,"hex"));
}
async function envelope(version="v1") {
  const mac=await crypto.subtle.importKey("raw",Buffer.from(key,"hex"),{name:"HMAC",hash:"SHA-256"},false,["sign"]);
  const raw=await crypto.subtle.sign("HMAC",mac,Buffer.from(JSON.stringify(["feedback-contact-key-v1",""])));
  const aes=await crypto.subtle.importKey("raw",raw,"AES-GCM",false,["encrypt"]);
  const nonce=crypto.getRandomValues(new Uint8Array(12));
  const encrypted=await crypto.subtle.encrypt({name:"AES-GCM",iv:nonce,additionalData:Buffer.from(version==="v1"?uuid:version+":"+uuid)},aes,Buffer.from(version==="v3"?JSON.stringify([["QQ","50000011"],["QQ","50000012"]]):version==="v2"?JSON.stringify({platform:"测试平台",account:title}):title));
  return [version,Buffer.from(nonce).toString("base64"),Buffer.from(encrypted).toString("base64")].join(".");
}
async function setup(t,age=0) {
  const db=new DatabaseSync(":memory:");
  t.after(()=>db.close());
  db.exec(await readFile(new URL("../feedback-worker/schema.sql",import.meta.url),"utf8"));
  const stored=await envelope();
  db.prepare("INSERT INTO feedback(request_id,fingerprint,client_hash,created_at,state,issue_number,contact_ciphertext) VALUES(?,?,?,?,?,?,?)")
    .run(uuid,"0".repeat(64),"1".repeat(64),epoch-age,"created",2,stored);
  let reads=0;
  const env={ADMIN_ORIGIN:origin,ADMIN_EMAIL:email,GOOGLE_CLIENT_ID:client,GOOGLE_CLIENT_SECRET:"GOCSPX-mock-secret-local-only",ADMIN_SESSION_KEY:sessionKey,FEEDBACK_DATA_KEY:key,DB:{
    prepare(sql){ reads++;return {bind(...args){return {all:async()=>({results:db.prepare(sql).all(...args)})};}};}
  }};
  const req=(path="/issue/2",method="GET",jwt="",source=origin,at=origin)=>new Request(at+path,{
    method,headers:{Origin:source,Cookie:"__Host-jl-admin="+jwt}
  });
  return {env,req,db,stored,reads:()=>reads};
}
test("Google session rejects signed-out, wrong owner, wrong audience, wrong issuer, and expired sessions before D1",async t=>{
  const {req,env,reads}=await setup(t);
  for(const jwt of ["",await token({user:"other@example.invalid"}),await token({iss:"https://other.cloudflareaccess.com"}),await token({target:"b".repeat(64)}),await token({expiry:epoch-5})]){
    assert.equal((await handler(req("/issue/2","POST",jwt),env)).status,403);
  }
  assert.equal(reads(),0);
});
test("owner GET only opens the form; explicit same-origin POST shows only one escaped item",async t=>{
  const {req,env,reads,stored}=await setup(t);
  const jwt=await token();
  let r=await handler(req("/issue/2","GET",jwt),env);
  assert.equal(r.status,200);assert.equal(r.headers.get("referrer-policy"),"same-origin");assert.doesNotMatch(await r.text(),/example@invalid/);assert.equal(reads(),0);
  r=await handler(req("/issue/2","POST",jwt),env);
  assert.equal(r.status,200);
  assert.equal(r.headers.get("referrer-policy"),"no-referrer");
  for(const h of ["cache-control","referrer-policy","content-security-policy"]) assert.ok(r.headers.get(h));
  const html=await r.text();
  assert.ok(html.includes("&lt;example@invalid.test&gt;"));
  assert.ok(!html.includes(title)&&!html.includes(stored));
  assert.equal(reads(),1);
  assert.equal((await handler(req("/issue/3","POST",jwt),env)).status,404);
});
test("other origins cannot trigger a lookup, host aliases and incomplete setup fail closed",async t=>{
  const {req,env,reads}=await setup(t);
  const jwt=await token();
  assert.equal((await handler(req("/issue/2","POST",jwt,"https://other.example"),env)).status,403);
  assert.equal((await handler(req("/issue/2","POST",jwt,"null"),env)).status,403);
  assert.equal((await handler(req("/issue/2","POST",jwt,origin,"https://alias.example"),env)).status,503);
  assert.equal((await handler(req("/issue/2","POST",jwt),{...env,GOOGLE_CLIENT_ID:undefined})).status,503);
  assert.equal(reads(),0);
});
test("expired, missing, and unconfirmed contacts stay unavailable",async t=>{
  const {req,env,db}=await setup(t,30*86400);
  const jwt=await token();
  assert.equal((await handler(req("/issue/2","POST",jwt),env)).status,404);
  db.prepare("UPDATE feedback SET state=?,created_at=?").run("pending",epoch);
  assert.equal((await handler(req("/issue/2","POST",jwt),env)).status,404);
  db.prepare("UPDATE feedback SET state='created',contact_ciphertext=NULL").run();
  assert.equal((await handler(req("/issue/2","POST",jwt),env)).status,404);
});

test("typed contacts render both fields, older contacts have no inferred platform",async t=>{
  const {req,env,db}=await setup(t);
  const jwt=await token();
  let html=await (await handler(req("/issue/2","POST",jwt),env)).text();
  assert.ok(html.includes("未填写"));
  db.prepare("UPDATE feedback SET contact_ciphertext=?").run(await envelope("v2"));
  html=await (await handler(req("/issue/2","POST",jwt),env)).text();
  assert.ok(html.includes("测试平台")&&html.includes("&lt;example@invalid.test&gt;"));
});
test("multiple contacts for one platform are rendered without deduplication",async t=>{
  const {req,env,db}=await setup(t);
  const [v,iv,ct]= (await envelope("v3")).split(".");
  db.prepare("UPDATE feedback SET contact_ciphertext=?").run([v,iv,ct].join("."));
  const jwt=await token();
  const html=await (await handler(req("/issue/2","POST",jwt),env)).text();
  assert.ok(html.includes("50000011")&&html.includes("50000012"));
  assert.equal((html.match(/<dd>QQ<\/dd>/g)||[]).length,2);
});

test("Google authorization round trip enforces state, PKCE, nonce, issuer, audience, and verified owner email",async t=>{
  const {env,reads}=await setup(t);
  let idToken, count=0, exchangeBody;
  const keyset=createLocalJWKSet({keys:[jwk]});
  const auth=createGoogleAuth({keyset,network:async(url,options)=>{
    assert.equal(url,"https://oauth2.googleapis.com/token");
    assert.equal(options.redirect,"error");
    exchangeBody=options.body;
    count++;
    return Response.json({id_token:idToken,access_token:"never logged"});
  }});
  const go=createHandler(auth,()=>epoch);
  const mk=(path,cookie="",method="GET")=>new Request(origin+path,{method,headers:{Cookie:cookie,Origin:origin}});
  const start=await go(mk("/login?issue=2"),env);
  assert.equal(start.status,303);
  const authURL=new URL(start.headers.get("location"));
  assert.equal(authURL.origin,issuer);
  assert.equal(authURL.searchParams.get("scope"),"openid email");
  assert.equal(authURL.searchParams.get("code_challenge_method"),"S256");
  const txn=start.headers.getSetCookie()[0];
  assert.match(txn,/Secure; HttpOnly; SameSite=Lax/);
  const txCookie=txn.split(";")[0];
  const state=authURL.searchParams.get("state");
  const nonce=authURL.searchParams.get("nonce");
  const cb="/auth/google/callback?code=mock-google-code&state=";
  const noState=await go(mk(cb+"wrong",txCookie),env);
  assert.equal(noState.headers.get("location"),"/login-denied");
  assert.equal(count,0);
  const makeGoogle=({mail=email,verified=true,claimNonce=nonce,claimAud=client,iss=issuer}={})=>
    new SignJWT({email:mail,email_verified:verified,nonce:claimNonce})
      .setProtectedHeader({alg:"RS256",kid:"test"}).setIssuer(iss).setAudience(claimAud).setSubject("owner-token-sub")
      .setIssuedAt(epoch).setExpirationTime(epoch+600).sign(privateKey);
  for(const input of [{mail:"other@gmail.com"},{verified:false},{claimNonce:"wrong"},{claimAud:"other"},{iss:"https://other.example"}]){
    idToken=await makeGoogle(input);
    const bad=await go(mk(cb+state,txCookie),env);
    assert.equal(bad.headers.get("location"),"/login-denied");
    assert.equal(bad.headers.getSetCookie().length,1);
  }
  idToken=await makeGoogle();
  const ok=await go(mk(cb+state,txCookie),env);
  assert.equal(ok.headers.get("location"),"/issue/2");
  assert.equal(exchangeBody.get("redirect_uri"),origin+"/auth/google/callback");
  const verifier=exchangeBody.get("code_verifier");
  const computed=Buffer.from(await crypto.subtle.digest("SHA-256",Buffer.from(verifier))).toString("base64url");
  assert.equal(authURL.searchParams.get("code_challenge"),computed);
  assert.equal(reads(),0);
  const active=ok.headers.getSetCookie().find(it=>it.startsWith("__Host-jl-admin=")).split(";")[0];
  assert.equal((await go(mk("/issue/2",active),env)).status,200);
  assert.equal((await go(mk("/issue/2",active,"POST"),env)).status,200);
  assert.equal(reads(),1);
});
