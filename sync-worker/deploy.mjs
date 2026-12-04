import {readFile} from "node:fs/promises";
const account=process.env.CLOUDFLARE_ACCOUNT_ID, token=process.env.CLOUDFLARE_API_TOKEN, pairing=process.env.LIVEPERFORMER_PAIRING_CODE;
if(!/^[a-f0-9]{32}$/.test(account??"")||!token||!/^[a-f0-9]{64}$/.test(pairing??""))
  throw Error("Set CLOUDFLARE_ACCOUNT_ID, CLOUDFLARE_API_TOKEN and LIVEPERFORMER_PAIRING_CODE (64 lowercase hex characters) in Actions secrets.");
const name="liveperformer-sync",bucket="liveperformer-private";
const prefix="https://api.cloudflare.com/client/v4/accounts/"+account;
async function api(path,method="GET",body) {
  const headers={Authorization:"Bearer "+token};
  if(body&&!(body instanceof FormData)){headers["Content-Type"]="application/json";body=JSON.stringify(body);}
  const res=await fetch(prefix+path,{method,headers,body,redirect:"error"});
  const out=await res.json();
  if(!res.ok||!out.success)throw Error(method+" "+path+" HTTP "+res.status+": "+JSON.stringify(out.errors??[]));
  return out.result;
}
const sub=await api("/workers/subdomain");
if(!sub?.subdomain)throw Error("Set up a workers.dev subdomain in the Cloudflare Dashboard first.");
const meta={main_module:"worker.mjs",compatibility_date:"2026-11-01",bindings:[
  {type:"r2_bucket",name:"PROJECTS",bucket_name:bucket},
  {type:"secret_text",name:"PAIRING_CODE",text:pairing}
]};
const form=new FormData();
form.append("metadata",new Blob([JSON.stringify(meta)],{type:"application/json"}));
form.append("worker.mjs",new Blob([await readFile(new URL("./worker.mjs",import.meta.url))],{type:"application/javascript+module"}),"worker.mjs");
await api("/workers/scripts/"+name,"PUT",form);
await api("/workers/scripts/"+name+"/subdomain","POST",{enabled:true,previews_enabled:false});
const url="https://"+name+"."+sub.subdomain+".workers.dev";
let ok=false;
for(let i=0;i<12;i++){
  try{const r=await fetch(url+"/health");if(r.ok&&(await r.json()).service==="LivePerformer"){ok=true;break;}}catch{}
  await new Promise(r=>setTimeout(r,5000));
}
if(!ok)throw Error("Worker health check failed");
const unauthorized=await fetch(url+"/v1/heads");
if(unauthorized.status!==401)throw Error("Authorization gate failed");
const paired=await fetch(url+"/v1/pair",{method:"POST",headers:{Authorization:"Bearer "+pairing}});
if(!paired.ok)throw Error("Pairing smoke test failed: "+paired.status);
const device=(await paired.json()).token;
try {
  const r=await fetch(url+"/v1/heads",{headers:{Authorization:"Bearer "+device}});
  if(!r.ok)throw Error("Authenticated R2 list failed: "+r.status);
}finally{
  const r=await fetch(url+"/v1/device",{method:"DELETE",headers:{Authorization:"Bearer "+device}});
  if(!r.ok)throw Error("Temporary smoke-test device revocation failed");
}
console.log("Verified LivePerformer Sync URL: "+url);
