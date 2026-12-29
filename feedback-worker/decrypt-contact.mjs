// An offline operator utility. No network. Inputs are private and not included in the Worker.
import {readFileSync} from "node:fs";

function main() {
    const keyFile = process.env.FEEDBACK_DATA_KEY_FILE;
    const keyHex = (keyFile ? readFileSync(keyFile,"utf8") : process.env.FEEDBACK_DATA_KEY || "").trim();
    if (!/^[0-9a-f]{64}$/.test(keyHex)) throw new Error();
    const {request_id:id,contact_ciphertext:envelope} = JSON.parse(readFileSync(0,"utf8"));
    if (!/^[0-9a-f-]{36}$/.test(id) || typeof envelope!=="string" || envelope.length>300000) throw new Error();
    const [v,iv,ct,...rest] = envelope.split(".");
    if (!["v1","v2","v3"].includes(v) || !iv || !ct || rest.length) throw new Error();
    return decrypt(keyHex,id,v,iv,ct);
}

async function decrypt(keyHex,id,v,iv,ct) {
    const hmac = await crypto.subtle.importKey("raw",Buffer.from(keyHex,"hex"),{name:"HMAC",hash:"SHA-256"},false,["sign"]);
    const raw = await crypto.subtle.sign("HMAC",hmac,Buffer.from(JSON.stringify(["feedback-contact-key-v1",""])));
    const aes = await crypto.subtle.importKey("raw",raw,"AES-GCM",false,["decrypt"]);
    const clear = await crypto.subtle.decrypt({name:"AES-GCM",iv:Buffer.from(iv,"base64"),
        additionalData:Buffer.from(v==="v1"?id:v+":"+id)},aes,Buffer.from(ct,"base64"));
    const text=new TextDecoder("utf-8",{fatal:true}).decode(clear);
    if(v==="v1") return text;
    const parsed=JSON.parse(text);
    const items=v==="v3"&&Array.isArray(parsed)?parsed.map(x=>Array.isArray(x)&&x.length===2?{platform:x[0],account:x[1]}:null):[parsed];
    if(!Array.isArray(items)||items.length===0||
      items.some(r=>!r||typeof r.platform!=="string"||typeof r.account!=="string")) throw new Error();
    return items.map(({platform,account})=>"平台："+(platform||"未填写")+"\n账号："+account).join("\n\n");
}

try {
    // Never emit decrypted contact data into redirects, pipes, CI or other log collection.
    if (!process.stdout.isTTY) throw new Error();
    process.stdout.write(await main()+"\n");
} catch {
    process.stderr.write("无法解密：核对私钥、反馈编号、密文，并在未录屏的本地交互终端运行。\n");
    process.exitCode=1;
}
