package tw.idv.christorng.liveperformer

import org.json.JSONObject
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.AtomicMoveNotSupportedException
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID

/** Shared desktop/Android private-cloud protocol. Blocking operations belong on Dispatchers.IO.
 * Local saves are queued before HTTP; revisions and audio assets are content-addressed.
 * A per-local-file base revision prevents stale devices from overwriting another branch. */
class CloudProjects(private val directory:File, private val secrets:CredentialStore) {
    interface CredentialStore {
        fun read():String?
        fun write(value:String?)
    }
    data class Revision(val projectId:String,val digest:String,val name:String,val modified:String) {
        val id get()="$projectId/$digest"
        val displayName get()=name.removeSuffix(".lvp")
    }
    data class Result(val uploaded:Int=0,val conflicts:Int=0,val downloaded:Int=0) {
        val message get()="已同步 $uploaded 個版本"+(if(conflicts>0)"；保留 $conflicts 個衝突版本" else "")+(if(downloaded>0)"；下載 $downloaded 個版本" else "")
    }
    private data class Credential(val endpoint:String,val token:String)
    private data class Reply(val status:Int,val bytes:ByteArray) {
        fun json()=JSONObject(bytes.toString(Charsets.UTF_8))
    }
    @Volatile private var credential:Credential?=runCatching {
        secrets.read()?.let { val j=JSONObject(it); Credential(endpoint(j.getString("endpoint")),j.getString("token").also{v->require(hashPattern.matches(v))}) }
    }.getOrNull()
    val connected get()=credential!=null
    val server get()=credential?.endpoint.orEmpty()
    companion object {
        private val hashPattern=Regex("[a-f0-9]{64}")
        private const val MAX_PROJECT=16*1024*1024
        private const val MAX_ASSET=32*1024*1024
        fun digest(content:ByteArray)=MessageDigest.getInstance("SHA-256").digest(content).joinToString("") { "%02x".format(it.toInt() and 255) }
        fun projectId(json:String):String=UUID.fromString(JSONObject(json).getString("projectId")).toString()
        fun ensureIdentity(json:String,existingId:String?=null):String {
            val o=JSONObject(json)
            val id=existingId ?: o.optString("projectId").takeIf { runCatching { UUID.fromString(it) }.isSuccess } ?: UUID.randomUUID().toString()
            return o.put("projectId",UUID.fromString(id).toString()).toString()
        }
        fun endpoint(value:String):String {
            val u=URI(value.trim())
            require(u.scheme=="https" && u.host!=null && u.userInfo==null && u.query==null && u.fragment==null && u.path.orEmpty() in listOf("","/")) { "請輸入完整 HTTPS 同步服務網址，不含路徑" }
            require(u.port==-1 || u.port==443) { "同步服務必須使用 HTTPS 443" }
            return "https://"+u.host.lowercase(java.util.Locale.ROOT)
        }
        private fun atomic(file:File,value:String) {
            val parent=file.absoluteFile.parentFile
            check(parent.isDirectory || parent.mkdirs())
            val tmp=File.createTempFile(".cloud-",".tmp",parent)
            try {
                tmp.writeText(value,Charsets.UTF_8)
                try{Files.move(tmp.toPath(),file.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)}
                catch(_:AtomicMoveNotSupportedException){Files.move(tmp.toPath(),file.toPath(),StandardCopyOption.REPLACE_EXISTING)}
            }finally{tmp.delete()}
        }
        /** Transport manifests keep the v1 schema except large PCM fields become asset references.
         * The original v1 local document is restored before import. */
        fun pack(json:String,asset:(String,ByteArray)->Unit):String {
            val root=JSONObject(json)
            require(root.optString("format")=="liveperformer.v1"&&root.optString("type")=="project") { "不支援的專案格式" }
            projectId(json)
            val tracks=root.getJSONArray("tracks")
            for(i in 0 until tracks.length()) {
                val t=tracks.getJSONObject(i)
                require(!t.has("pcmAsset"))
                val pcm=t.optString("pcm")
                if(pcm.isNotEmpty()){
                    val bytes=Base64.getDecoder().decode(pcm.filterNot { it.isWhitespace() })
                    require(bytes.size<=MAX_ASSET) { "錄音資源超過 32 MiB，目前無法同步" }
                    val hash=digest(bytes)
                    asset(hash,bytes)
                    t.remove("pcm")
                    t.put("pcmAsset",hash)
                }
            }
            return root.toString()
        }
        fun unpack(manifest:String,asset:(String)->ByteArray):String {
            val root=JSONObject(manifest)
            val tracks=root.getJSONArray("tracks")
            for(i in 0 until tracks.length()) {
                val t=tracks.getJSONObject(i)
                if(t.has("pcmAsset")){
                    val hash=t.getString("pcmAsset")
                    require(hashPattern.matches(hash))
                    val bytes=asset(hash)
                    check(digest(bytes)==hash) { "錄音資源 SHA-256 驗證失敗" }
                    t.remove("pcmAsset")
                    t.put("pcm",Base64.getEncoder().encodeToString(bytes))
                }
            }
            return root.toString()
        }
    }
    private fun active()=credential?:error("尚未配對 Cloudflare 同步")
    private fun root(c:Credential)=File(directory,digest(c.endpoint.toByteArray()))
    private fun request(c:Credential,path:String,method:String="GET",body:ByteArray?=null,headers:Map<String,String> = emptyMap(),max:Int=MAX_PROJECT):Reply {
        require(path.startsWith("/v1/"))
        val conn=URI(c.endpoint+path).toURL().openConnection() as HttpURLConnection
        try {
            conn.instanceFollowRedirects=false
            conn.connectTimeout=10000;conn.readTimeout=45000;conn.requestMethod=method
            conn.setRequestProperty("Authorization","Bearer "+c.token)
            headers.forEach{(k,v)->conn.setRequestProperty(k,v)}
            if(body!=null){
                conn.doOutput=true;conn.setFixedLengthStreamingMode(body.size)
                conn.outputStream.use{it.write(body)}
            }
            val status=conn.responseCode
            val stream=if(status in 200..299)conn.inputStream else conn.errorStream
            val bytes=stream?.use { input ->
                val out=java.io.ByteArrayOutputStream()
                val buf=ByteArray(16384)
                while(true){val n=input.read(buf);if(n<0)break;require(out.size()+n<=max){"雲端回應過大"};out.write(buf,0,n)}
                out.toByteArray()
            }?:ByteArray(0)
            return Reply(status,bytes)
        } finally {conn.disconnect()}
    }
    private fun ok(r:Reply):Reply {
        check(r.status in 200..299) { if(r.status==401)"裝置授權失效，請重新配對" else "同步服務 HTTP "+r.status }
        return r
    }
    @Synchronized fun pair(url:String,code:String) {
        val c=Credential(endpoint(url),code.trim().lowercase(java.util.Locale.ROOT))
        require(hashPattern.matches(c.token)) { "配對金鑰須為 64 位十六進位字元" }
        val result=ok(request(c,"/v1/pair","POST")).json()
        val token=result.getString("token")
        require(hashPattern.matches(token))
        val paired=Credential(c.endpoint,token)
        try { secrets.write(JSONObject().put("endpoint",paired.endpoint).put("token",paired.token).toString()) }
        catch(e:Exception){runCatching{request(paired,"/v1/device","DELETE")};throw e}
        credential=paired
    }
    @Synchronized fun disconnect() {
        val c=active()
        val r=request(c,"/v1/device","DELETE")
        if(r.status!=401)ok(r)
        secrets.write(null);credential=null
    }
    private fun listAt(c:Credential,kind:String):List<Revision> {
        var cursor="";val items=mutableListOf<Revision>();var pages=0
        do{
            check(++pages<=100){"雲端清單過大"}
            val suffix=if(cursor.isEmpty())"" else "?cursor="+URLEncoder.encode(cursor,"UTF-8")
            val page=ok(request(c,"/v1/$kind$suffix")).json()
            val rows=page.getJSONArray("items")
            for(i in 0 until rows.length()){
                val r=rows.getJSONObject(i)
                val id=UUID.fromString(r.getString("projectId")).toString()
                val hash=r.getString("digest")
                require(hashPattern.matches(hash))
                items.add(Revision(id,hash,r.getString("name"),r.getString("modified")))
            }
            cursor=if(page.isNull("cursor"))"" else page.optString("cursor","")
        }while(cursor.isNotBlank())
        return items.sortedByDescending{it.modified}
    }
    @Synchronized fun list():List<Revision> = listAt(active(),"revisions")
    private fun baseFile(c:Credential,key:String,id:String)=File(root(c),"bases/"+digest((key+"\u0000"+id).toByteArray()))
    private fun seenFile(c:Credential,id:String,hash:String)=File(root(c),"seen/$id-$hash")
    private fun remember(c:Credential,key:String,id:String,hash:String,advance:Boolean){
        if(advance)atomic(baseFile(c,key,id),hash)
        atomic(seenFile(c,id,hash),"1")
    }
    private fun queue(c:Credential)=File(root(c),"pending")
    fun pendingCount():Int=credential?.let{queue(it).listFiles()?.count{f->f.extension=="json"}}?:0
    private val queueLock=Any()
    fun enqueue(name:String,json:String,localKey:String=name) = synchronized(queueLock) {
        val c=active();projectId(json)
        val q=queue(c)
        check(q.isDirectory||q.mkdirs())
        val last=q.listFiles().orEmpty().mapNotNull{it.name.substringBefore('-').toLongOrNull()}.maxOrNull()?:0L
        val time=maxOf(System.currentTimeMillis(),last+1)
        atomic(File(q,"$time-"+UUID.randomUUID()+".json"),JSONObject().put("name",name).put("localKey",localKey).put("document",json).toString())
    }
    @Synchronized fun upload(name:String,json:String,localKey:String=name):Result {
        enqueue(name,json,localKey)
        return flush(active())
    }
    private fun flush(c:Credential):Result {
        var uploaded=0;var conflicts=0
        for(f in queue(c).listFiles().orEmpty().filter{it.extension=="json"}.sortedBy{it.name}){
            val row=JSONObject(f.readText())
            val json=row.getString("document")
            val id=projectId(json);val key=row.getString("localKey")
            val manifest=pack(json){hash,bytes->
                val path="/v1/assets/audio/$hash"
                val existing=request(c,path,"HEAD")
                if(existing.status==404)ok(request(c,path,"PUT",bytes,mapOf("Content-Type" to "application/octet-stream")))
                else ok(existing)
            }
            val bytes=manifest.toByteArray(Charsets.UTF_8)
            require(bytes.size<=MAX_PROJECT){"專案超過同步大小上限"}
            val hash=digest(bytes)
            val base=baseFile(c,key,id).takeIf{it.isFile}?.readText().orEmpty()
            val name=URLEncoder.encode(row.getString("name").take(80),"UTF-8").replace("+","%20")
            val r=request(c,"/v1/projects/$id/revisions/$hash","PUT",bytes,mapOf("Content-Type" to "application/json","X-Project-Name" to name,"X-Base-Revision" to base))
            val conflict=r.status==409
            if(!conflict)ok(r)
            check(r.json().getString("digest")==hash){"伺服器版本驗證失敗"}
            remember(c,key,id,hash,!conflict)
            check(f.delete()){"無法移除已同步佇列檔案"}
            uploaded++;if(conflict)conflicts++
        }
        return Result(uploaded,conflicts)
    }
    @Synchronized fun flushPending():Result=flush(active())
    private fun download(c:Credential,r:Revision):String {
        val bytes=ok(request(c,"/v1/projects/"+r.id.replace("/","/revisions/"))).bytes
        check(digest(bytes)==r.digest){"雲端版本 SHA-256 驗證失敗"}
        val manifest=bytes.toString(Charsets.UTF_8)
        check(projectId(manifest)==r.projectId)
        return unpack(manifest){hash->ok(request(c,"/v1/assets/audio/$hash",max=MAX_ASSET)).bytes}
    }
    @Synchronized fun downloadTo(r:Revision,importer:(Revision,String)->String) {
        val c=active()
        val localKey=importer(r,download(c,r))
        remember(c,localKey,r.projectId,r.digest,true)
    }
    /** Import unseen cloud heads as separate files. Never replace a loaded or modified local project. */
    @Synchronized fun synchronize(importer:(Revision,String)->String):Result {
        val c=active()
        val result=flush(c)
        var count=0
        for(r in listAt(c,"heads")) if(!seenFile(c,r.projectId,r.digest).isFile){
            val key=importer(r,download(c,r))
            remember(c,key,r.projectId,r.digest,true);count++
        }
        return result.copy(downloaded=count)
    }
}
