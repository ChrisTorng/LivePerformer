import test from "node:test";
import assert from "node:assert/strict";
import worker,{sha256} from "./worker.mjs";
class Bucket {
  items=new Map();
  async head(key){return this.items.get(key)??null;}
  async get(key){const obj=await this.head(key);return obj?{...obj,body:obj.bytes}:null;}
  async put(key,body,opts={}){
    const old=this.items.get(key),conditions=opts.onlyIf;
    if(conditions?.get("If-None-Match")==="*"&&old)return null;
    if(conditions?.has("If-Match")&&old?.httpEtag!==conditions.get("If-Match"))return null;
    const bytes=typeof body==="string"?new TextEncoder().encode(body):body;
    const obj={key,bytes,size:bytes.byteLength,httpEtag:'"'+await sha256(bytes)+'"',uploaded:new Date(),customMetadata:opts.customMetadata};
    this.items.set(key,obj);return obj;
  }
  async delete(key){this.items.delete(key);}
  async list({prefix}){return {objects:[...this.items.values()].filter(x=>x.key.startsWith(prefix)),truncated:false};}
}
test("authorized revisions, immutable conflicts, asset dedup and device revocation",async()=>{
  const pairing="a".repeat(64),env={PAIRING_CODE:pairing,PROJECTS:new Bucket()};
  const req=(p,method="GET",key,body,headers={})=>worker.fetch(new Request("https://example.test"+p,{method,headers:{...(key?{Authorization:"Bearer "+key}:{}),...headers},body}),env);
  assert.equal((await req("/v1/heads")).status,401);
  assert.equal((await req("/v1/pair","POST","b".repeat(64))).status,401);
  const {token}=await (await req("/v1/pair","POST",pairing)).json();
  assert.match(token,/^[a-f0-9]{64}$/);
  const id="12345678-1234-1234-1234-123456789abc",audio=new Uint8Array([1,2,3,4]),asset=await sha256(audio);
  assert.equal((await req("/v1/assets/audio/"+asset,"PUT",token,new Uint8Array([5]))).status,400);
  assert.equal((await req("/v1/assets/audio/"+asset,"PUT",token,audio)).status,200);
  assert.equal((await req("/v1/assets/audio/"+asset,"PUT",token,audio)).status,200);
  assert.deepEqual(new Uint8Array(await (await req("/v1/assets/audio/"+asset,"GET",token)).arrayBuffer()),audio);
  const content=bpm=>JSON.stringify({format:"liveperformer.v1",type:"project",projectId:id,bpm,tracks:[{pcmAsset:asset}]});
  const put=async(bpm,base="")=>{const bytes=content(bpm),digest=await sha256(new TextEncoder().encode(bytes));
    const path="/v1/projects/"+id+"/revisions/"+digest;
    const res=await req(path,"PUT",token,bytes,{"X-Base-Revision":base,"X-Project-Name":"song.lvp"});
    return {res,digest,path,bytes};};
  const a=await put(100);assert.equal(a.res.status,200);
  const b=await put(120,a.digest);assert.equal(b.res.status,200);
  const conflict=await put(140,a.digest);assert.equal(conflict.res.status,409);
  assert.equal((await req(conflict.path,"GET",token)).status,200);
  assert.equal((await (await req("/v1/heads","GET",token)).json()).items[0].digest,b.digest);
  assert.equal((await (await req("/v1/revisions","GET",token)).json()).items.length,3);
  assert.equal((await req("/v1/device","DELETE",token)).status,200);
  assert.equal((await req("/v1/heads","GET",token)).status,401);
});
