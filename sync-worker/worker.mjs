const MAX_PROJECT = 16 * 1024 * 1024;
const MAX_ASSET = 32 * 1024 * 1024;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;
const HASH = /^[0-9a-f]{64}$/;
const encoder = new TextEncoder();
const decoder = new TextDecoder("utf-8", {fatal:true});
const hex = bytes => [...bytes].map(x=>x.toString(16).padStart(2,"0")).join("");
export async function sha256(bytes) { return hex(new Uint8Array(await crypto.subtle.digest("SHA-256",bytes))); }
function response(status,body) { return Response.json(body,{status,headers:{"Cache-Control":"no-store"}}); }
function fail(status,message) { throw Object.assign(new Error(message),{status}); }
function token(req) { return req.headers.get("Authorization")?.match(/^Bearer ([a-f0-9]{64})$/)?.[1]; }
function same(a,b) {
  if (typeof a!=="string" || typeof b!=="string" || a.length!==b.length) return false;
  let diff=0; for(let i=0;i<a.length;i++) diff|=a.charCodeAt(i)^b.charCodeAt(i); return diff===0;
}
async function readBounded(request,max) {
  const len=Number(request.headers.get("Content-Length"));
  if(len>max) fail(413,"payload too large");
  const reader=request.body?.getReader();
  if(!reader) return new Uint8Array(0);
  const chunks=[]; let size=0;
  try {
    for(;;) {const {value,done}=await reader.read(); if(done)break;
      size+=value.byteLength; if(size>max){await reader.cancel();fail(413,"payload too large");}
      chunks.push(value);
    }
  } finally {reader.releaseLock();}
  const out=new Uint8Array(size); let offset=0; for(const c of chunks){out.set(c,offset);offset+=c.length;} return out;
}
function metadata(obj) {
  const m=obj.customMetadata??{};
  return {id:m.projectId+"/"+m.digest,projectId:m.projectId,digest:m.digest,
    name:decodeURIComponent(m.name??"Project.lvp"),modified:obj.uploaded.toISOString()};
}
function creationOnly() { return new Headers({"If-None-Match":"*"}); }
async function list(bucket,prefix,url) {
  const cursor=url.searchParams.get("cursor")||undefined;
  const result=await bucket.list({prefix,limit:100,cursor,include:["customMetadata"]});
  return response(200,{items:result.objects.map(metadata),cursor:result.truncated?result.cursor:null});
}
export default {async fetch(req,env) {
  try {
    const url=new URL(req.url),path=url.pathname,method=req.method,bucket=env.PROJECTS;
    if(path==="/health"&&method==="GET")return response(200,{service:"LivePerformer",version:1});
    if(!bucket||!HASH.test(env.PAIRING_CODE??""))return response(503,{error:"sync not configured"});
    const key=token(req);
    if(!key)return response(401,{error:"device authorization required"});
    if(path==="/v1/pair"&&method==="POST") {
      // Bootstrap is a 256-bit secret, not a short PIN. Never store it in an app or log.
      if(!same(key,env.PAIRING_CODE))return response(401,{error:"invalid pairing code"});
      const secret=hex(crypto.getRandomValues(new Uint8Array(32)));
      const digest=await sha256(encoder.encode(secret));
      await bucket.put("devices/"+digest,JSON.stringify({created:new Date().toISOString()}),{onlyIf:creationOnly()});
      return response(201,{token:secret});
    }
    const device="devices/"+await sha256(encoder.encode(key));
    if(!await bucket.head(device))return response(401,{error:"device authorization invalid"});
    if(path==="/v1/device"&&method==="DELETE"){await bucket.delete(device);return response(200,{ok:true});}
    if(path==="/v1/revisions"&&method==="GET")return list(bucket,"revisions/",url);
    if(path==="/v1/heads"&&method==="GET")return list(bucket,"heads/",url);
    const asset=path.match(/^\/v1\/assets\/audio\/([a-f0-9]{64})$/);
    if(asset) {
      const digest=asset[1],storage="assets/audio/"+digest;
      if(method==="GET"){
        const obj=await bucket.get(storage);if(!obj)return response(404,{error:"asset missing"});
        return new Response(obj.body,{headers:{"Content-Type":"application/octet-stream","Cache-Control":"no-store","Content-Length":String(obj.size)}});
      }
      if(method==="HEAD")return new Response(null,{status:(await bucket.head(storage))?200:404});
      if(method==="PUT") {
        const bytes=await readBounded(req,MAX_ASSET);
        if(await sha256(bytes)!==digest)fail(400,"asset digest mismatch");
        await bucket.put(storage,bytes,{onlyIf:creationOnly()});
        return response(200,{digest});
      }
    }
    const rev=path.match(/^\/v1\/projects\/([0-9a-f-]+)\/revisions\/([a-f0-9]{64})$/);
    if(rev&&UUID.test(rev[1])) {
      const [,id,digest]=rev,storage="revisions/"+id+"/"+digest+".json";
      if(method==="GET") {
        const obj=await bucket.get(storage);if(!obj)return response(404,{error:"revision missing"});
        return new Response(obj.body,{headers:{"Content-Type":"application/json","Cache-Control":"no-store","Content-Length":String(obj.size)}});
      }
      if(method==="PUT") {
        const bytes=await readBounded(req,MAX_PROJECT);
        if(await sha256(bytes)!==digest)fail(400,"revision digest mismatch");
        let doc;try{doc=JSON.parse(decoder.decode(bytes));}catch{fail(400,"invalid project JSON");}
        if(doc?.format!=="liveperformer.v1"||doc?.type!=="project"||doc?.projectId!==id||!Array.isArray(doc?.tracks))fail(400,"invalid project");
        const name=req.headers.get("X-Project-Name")??"Project.lvp";
        if(name.length>900)fail(400,"project name too long");
        try {decodeURIComponent(name);}catch{fail(400,"invalid project name");}
        const base=req.headers.get("X-Base-Revision")??"";
        if(base&&!HASH.test(base))fail(400,"invalid base revision");
        for(const track of doc.tracks) {
          if(track.pcm!==undefined && track.pcm!=="")fail(400,"audio must be an asset");
          if(track.pcmAsset!==undefined) {
            if(!HASH.test(track.pcmAsset)||!await bucket.head("assets/audio/"+track.pcmAsset))fail(400,"audio asset missing");
          }
        }
        const meta={projectId:id,digest,name};
        await bucket.put(storage,bytes,{onlyIf:creationOnly(),customMetadata:meta});
        // The revision is immutable and is kept even when the head conflicts.
        const headKey="heads/"+id+".json",head=await bucket.head(headKey);
        const current=head?.customMetadata?.digest??"";
        if(current===digest)return response(200,{digest,conflict:false});
        if(current!==base)return response(409,{digest,conflict:true,current});
        const onlyIf=head?new Headers({"If-Match":head.httpEtag}):creationOnly();
        const updated=await bucket.put(headKey,JSON.stringify({digest}),{onlyIf,customMetadata:meta});
        if(!updated) {
          const newHead=await bucket.head(headKey), latest=newHead?.customMetadata?.digest??"";
          return response(latest===digest?200:409,{digest,conflict:latest!==digest,current:latest});
        }
        return response(200,{digest,conflict:false});
      }
    }
    return response(404,{error:"not found"});
  }catch(e){return response(e.status??500,{error:e.status?e.message:"sync service error"});}
}};
