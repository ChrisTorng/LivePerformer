package tw.idv.christorng.liveperformer

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.UUID

/** Shared Android/JVM Graph transport. All calls must execute off the UI and audio threads.
 * Tokens stay in memory; no client secret or token is written into project files.
 * Revisions are immutable and verified by SHA-256 on download. */
class OneDriveProjects {
    data class DeviceCode(val clientId:String,val code:String,val userCode:String,val verificationUri:String,val expiresAt:Long,val interval:Int)
    data class Revision(val id:String,val fileName:String,val modified:String) {
        val displayName get()=fileName.substringAfter("--").substringAfter("--").removeSuffix(".lvp")
        val digest get()=fileName.substringBeforeLast(".lvp").split("--",limit=3)[1]
        val projectId get()=fileName.substringBefore("--")
    }
    private data class Reply(val status:Int,val body:String,val location:String?)
    @Volatile private var token:String?=null
    @Volatile private var expiresAt=0L
    val connected get()=token!=null && System.currentTimeMillis()<expiresAt
    fun disconnect() { token=null; expiresAt=0 }

    companion object {
        private const val AUTH="https://login.microsoftonline.com/consumers/oauth2/v2.0/"
        private const val GRAPH="https://graph.microsoft.com/v1.0"
        private const val FOLDER="$GRAPH/me/drive/special/approot"
        private const val MAX_BYTES=100*1024*1024
        private fun enc(s:String)=URLEncoder.encode(s,"UTF-8").replace("+","%20")
        fun digest(content:ByteArray)=MessageDigest.getInstance("SHA-256").digest(content).joinToString("") { "%02x".format(it.toInt() and 255) }
        fun projectId(json:String):String {
            val o=JSONObject(json)
            return UUID.fromString(o.getString("projectId")).toString()
        }
        fun ensureIdentity(json:String,existingId:String?=null):String {
            val o=JSONObject(json)
            val id=existingId ?: o.optString("projectId").takeIf { runCatching { UUID.fromString(it) }.isSuccess } ?: UUID.randomUUID().toString()
            return o.put("projectId",UUID.fromString(id).toString()).toString()
        }
        fun revisionName(name:String,json:String):String {
            val clean=name.removeSuffix(".lvp").replace(Regex("[^\\p{L}\\p{N} _.-]"),"_").take(60).trim(' ','.').ifBlank { "Project" }
            return projectId(json)+"--"+digest(json.toByteArray(Charsets.UTF_8))+"--"+clean+".lvp"
        }
        private val namePattern=Regex("^[0-9a-f-]{36}--[0-9a-f]{64}--[\\p{L}\\p{N} _.-]{1,60}\\.lvp$")
        private fun validProject(json:String) {
            val o=JSONObject(json)
            require(o.optString("format")=="liveperformer.v1" && o.optString("type")=="project") { "不支援的專案格式" }
            o.getJSONArray("tracks")
            projectId(json)
        }
    }
    private fun request(url:String,method:String="GET",body:ByteArray?=null,contentType:String?=null,auth:Boolean=false):Reply {
        val parsed=URL(url)
        require(parsed.protocol=="https" && parsed.userInfo==null)
        if(auth) require(parsed.host=="graph.microsoft.com")
        val c=parsed.openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects=false
            c.connectTimeout=15000; c.readTimeout=30000; c.requestMethod=method
            if(auth) c.setRequestProperty("Authorization","Bearer "+(token?.takeIf { connected } ?: error("請重新登入 OneDrive")))
            if(body!=null) {
                require(body.size<=MAX_BYTES) { "專案超過目前同步大小上限 100 MB" }
                c.doOutput=true; c.setRequestProperty("Content-Type",contentType ?: "application/octet-stream")
                c.setFixedLengthStreamingMode(body.size)
                c.outputStream.use { it.write(body) }
            }
            val status=c.responseCode
            val stream=if(status in 200..299) c.inputStream else c.errorStream
            val bytes=stream?.use { input ->
                val out=java.io.ByteArrayOutputStream()
                val buffer=ByteArray(16384)
                while(true) { val n=input.read(buffer); if(n<0) break; require(out.size()+n<=MAX_BYTES) { "下載資料過大" }; out.write(buffer,0,n) }
                out.toByteArray()
            } ?: ByteArray(0)
            return Reply(status,bytes.toString(Charsets.UTF_8),c.getHeaderField("Location"))
        } finally { c.disconnect() }
    }
    private fun form(vararg values:Pair<String,String>)=values.joinToString("&"){ enc(it.first)+"="+enc(it.second) }.toByteArray(Charsets.UTF_8)
    private fun requireOk(r:Reply):JSONObject {
        check(r.status in 200..299) { "OneDrive HTTP ${r.status}" }
        return JSONObject(r.body)
    }
    fun beginLogin(clientId:String):DeviceCode {
        val id=UUID.fromString(clientId.trim()).toString()
        val r=requireOk(request(AUTH+"devicecode","POST",form("client_id" to id,"scope" to "https://graph.microsoft.com/Files.ReadWrite.AppFolder"),"application/x-www-form-urlencoded"))
        return DeviceCode(id,r.getString("device_code"),r.getString("user_code"),r.getString("verification_uri"),System.currentTimeMillis()+r.getLong("expires_in")*1000,r.optInt("interval",5).coerceAtLeast(5))
    }
    /** Returns 0 on success, otherwise minimum seconds until next poll. */
    fun poll(code:DeviceCode):Int {
        require(System.currentTimeMillis()<code.expiresAt) { "登入代碼已過期" }
        val r=request(AUTH+"token","POST",form("grant_type" to "urn:ietf:params:oauth:grant-type:device_code","client_id" to code.clientId,"device_code" to code.code),"application/x-www-form-urlencoded")
        val j=JSONObject(r.body)
        if(r.status in 200..299) {
            token=j.getString("access_token"); expiresAt=System.currentTimeMillis()+j.getLong("expires_in")*1000-30000
            return 0
        }
        return when(j.optString("error")) {
            "authorization_pending" -> code.interval
            "slow_down" -> code.interval+5
            else -> error("Microsoft 登入失敗："+j.optString("error","HTTP "+r.status))
        }
    }
    fun list():List<Revision> {
        requireOk(request(FOLDER,auth=true))
        var next:String?="$FOLDER/children?%24select=id,name,lastModifiedDateTime,file"
        val result=mutableListOf<Revision>()
        var pages=0
        while(next!=null) {
            check(++pages<=100) { "OneDrive 清單過大" }
            val page=requireOk(request(next,auth=true))
            val entries=page.getJSONArray("value")
            for(i in 0 until entries.length()) {
                val e=entries.getJSONObject(i)
                val n=e.getString("name")
                if(e.has("file") && namePattern.matches(n)) result.add(Revision(e.getString("id"),n,e.optString("lastModifiedDateTime")))
            }
            next=page.optString("@odata.nextLink").takeIf { it.isNotBlank() }
        }
        return result.sortedByDescending { it.modified }
    }
    fun upload(name:String,json:String):Revision {
        validProject(json)
        val file=revisionName(name,json)
        val prior=list().firstOrNull { it.fileName==file }
        if(prior!=null) { check(download(prior)==json) { "雲端版本內容與雜湊不符" }; return prior }
        // Filename includes the entire content digest. Concurrent different edits use distinct names.
        val obj=requireOk(request("$FOLDER:/"+enc(file)+":/content","PUT",json.toByteArray(Charsets.UTF_8),"application/octet-stream",true))
        return Revision(obj.getString("id"),file,obj.optString("lastModifiedDateTime"))
    }
    fun download(revision:Revision):String {
        require(namePattern.matches(revision.fileName))
        var r=request("$GRAPH/me/drive/items/"+enc(revision.id)+"/content",auth=true)
        // OneDrive returns a short-lived preauthenticated download URL. Never forward OAuth token.
        var redirects=0
        while(r.status in 300..399) {
            check(++redirects<=5)
            r=request(r.location ?: error("OneDrive 下載位置無效"))
        }
        check(r.status in 200..299) { "OneDrive 下載 HTTP ${r.status}" }
        val content=r.body
        check(digest(content.toByteArray(Charsets.UTF_8))==revision.digest) { "雲端專案 SHA-256 驗證失敗" }
        validProject(content)
        check(projectId(content)==revision.projectId) { "雲端專案識別不符" }
        return content
    }
}
