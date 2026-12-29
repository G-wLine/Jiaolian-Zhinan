import {createRemoteJWKSet,jwtVerify,SignJWT,base64url} from "jose";

const authorizeEndpoint="https://accounts.google.com/o/oauth2/v2/auth";
const tokenEndpoint="https://oauth2.googleapis.com/token";
const issuer="https://accounts.google.com";
const keys=createRemoteJWKSet(new URL("https://www.googleapis.com/oauth2/v3/certs"),{timeoutDuration:3000});
const transaction="__Host-jl-oauth";
const session="__Host-jl-admin";
const text=new TextEncoder();
const noncePattern=/^[a-zA-Z0-9_-]{43}$/;
const pathPattern=/^\/(?:issue\/[1-9][0-9]{0,9})?$/;
const random=()=>base64url.encode(crypto.getRandomValues(new Uint8Array(32)));
const cookie=(n,v,maxAge)=>n+"="+v+"; Path=/; Secure; HttpOnly; SameSite=Lax; Max-Age="+maxAge;
function readCookie(req,n) {
  const matches=(req.headers.get("Cookie")||"").split(";").map(x=>x.trim()).filter(x=>x.startsWith(n+"="));
  return matches.length===1 ? matches[0].slice(n.length+1) : "";
}
function secret(env) { return Uint8Array.from(env.ADMIN_SESSION_KEY.match(/../g),x=>parseInt(x,16)); }
async function signed(payload,env,aud,lifetime,now) {
  return new SignJWT(payload).setProtectedHeader({alg:"HS256",typ:"JWT"}).setIssuer(env.ADMIN_ORIGIN).setAudience(aud)
    .setIssuedAt(now).setExpirationTime(now+lifetime).sign(secret(env));
}
async function verified(req,name,aud,env,now) {
  const jwt=readCookie(req,name);
  if(!jwt || jwt.length>3500) return null;
  try {
    return (await jwtVerify(jwt,secret(env),{algorithms:["HS256"],issuer:env.ADMIN_ORIGIN,audience:aud,
      requiredClaims:["iat","exp"],currentDate:new Date(now*1000)})).payload;
  } catch { return null; }
}
function owner(email,sub,env) {
  return typeof email==="string"&&email.toLowerCase()===env.ADMIN_EMAIL.toLowerCase()&&
      typeof sub==="string"&&/^[A-Za-z0-9_-]{1,255}$/.test(sub)&&(!env.ADMIN_GOOGLE_SUB||sub===env.ADMIN_GOOGLE_SUB);
}
export function googleSettingsValid(env) {
  return /^[0-9]+-[a-zA-Z0-9_-]+\.apps\.googleusercontent\.com$/.test(env.GOOGLE_CLIENT_ID) &&
    typeof env.GOOGLE_CLIENT_SECRET==="string" && /^[a-zA-Z0-9_-]{12,256}$/.test(env.GOOGLE_CLIENT_SECRET) &&
    /^[a-f0-9]{64}$/.test(env.ADMIN_SESSION_KEY) && env.ADMIN_SESSION_KEY!==env.FEEDBACK_DATA_KEY;
}
function redirect(location,headers,cookies=[]) {
  const result=new Headers(headers);
  result.set("Location",location);
  for(const c of cookies) result.append("Set-Cookie",c);
  return new Response(null,{status:303,headers:result});
}

export function createGoogleAuth({keyset=keys,network=fetch}={}) {
  return {
    async start(url,env,headers,now) {
      const issue=url.searchParams.get("issue");
      const next=issue&&/^[1-9][0-9]{0,9}$/.test(issue)?"/issue/"+issue:"/";
      const state=random(),nonce=random(),verifier=random();
      const challenge=base64url.encode(new Uint8Array(await crypto.subtle.digest("SHA-256",text.encode(verifier))));
      const callback=env.ADMIN_ORIGIN+"/auth/google/callback";
      const target=new URL(authorizeEndpoint);
      target.search=new URLSearchParams({client_id:env.GOOGLE_CLIENT_ID,redirect_uri:callback,response_type:"code",
        scope:"openid email",state,nonce,code_challenge:challenge,code_challenge_method:"S256",login_hint:env.ADMIN_EMAIL}).toString();
      const t=await signed({state,nonce,verifier,next},env,"google-login-transaction",600,now);
      return redirect(target.href,headers,[cookie(transaction,t,600)]);
    },
    async complete(req,url,env,headers,now) {
      const clear=cookie(transaction,"",0);
      const denied=()=>redirect("/login-denied",headers,[clear]);
      const txn=await verified(req,transaction,"google-login-transaction",env,now);
      const state=url.searchParams.get("state"),code=url.searchParams.get("code");
      if(!txn || url.searchParams.has("error") || url.searchParams.getAll("code").length!==1 ||
          url.searchParams.getAll("state").length!==1 || !state || state!==txn.state ||
          typeof code!=="string" || !/^[A-Za-z0-9_./-]{8,2048}$/.test(code) ||
          !noncePattern.test(String(txn.nonce)) || !noncePattern.test(String(txn.verifier)) ||
          typeof txn.next!=="string" || !pathPattern.test(txn.next)) return denied();
      try {
        const result=await network(tokenEndpoint,{method:"POST",redirect:"error",signal:AbortSignal.timeout(7000),
          body:new URLSearchParams({code,client_id:env.GOOGLE_CLIENT_ID,client_secret:env.GOOGLE_CLIENT_SECRET,
            redirect_uri:env.ADMIN_ORIGIN+"/auth/google/callback",grant_type:"authorization_code",code_verifier:String(txn.verifier)})});
        if(!result.ok) return denied();
        const token=(await result.json()).id_token;
        if(typeof token!=="string"||token.length>8192) return denied();
        const {payload}=await jwtVerify(token,keyset,{issuer:[issuer,"accounts.google.com"],
          audience:env.GOOGLE_CLIENT_ID,algorithms:["RS256"],requiredClaims:["exp","iat","sub","email","nonce"],
          currentDate:new Date(now*1000),maxTokenAge:600});
        if(payload.email_verified!==true || payload.nonce!==txn.nonce ||
            (payload.azp!==undefined && payload.azp!==env.GOOGLE_CLIENT_ID) || !owner(payload.email,payload.sub,env)) return denied();
        const active=await signed({email:payload.email,sub:payload.sub},env,"private-contact-session",1800,now);
        return redirect(txn.next,headers,[clear,cookie(session,active,1800)]);
      } catch { return denied(); }
    },
    async allowed(req,env,now) {
      const p=await verified(req,session,"private-contact-session",env,now);
      return p!==null && owner(p.email,p.sub,env);
    },
    signOut(headers) { return redirect("/",headers,[cookie(session,"",0),cookie(transaction,"",0)]); }
  };
}
