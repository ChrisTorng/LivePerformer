package tw.idv.christorng.liveperformer.desktop
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import tw.idv.christorng.liveperformer.OneDriveProjects
import java.io.File
@Composable
fun DesktopCloudDialog(cloud:OneDriveProjects,onDismiss:()->Unit,upload:()->Pair<String,String>,download:(OneDriveProjects.Revision,String)->Unit) {
    val idFile=File(DesktopStorage.root,"onedrive-client-id.txt")
    val initialId=remember { runCatching { idFile.readText() }.getOrDefault("") }
    val onClientId:(String)->Unit={idFile.writeText(it)}
    val onDownloaded:()->Unit={}
    val uriHandler=LocalUriHandler.current
    val openBrowser:(String)->Unit={uriHandler.openUri(it)}
    var clientId by remember { mutableStateOf(initialId) }
    var code by remember { mutableStateOf<OneDriveProjects.DeviceCode?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var revisions by remember { mutableStateOf(emptyList<OneDriveProjects.Revision>()) }
    var logged by remember { mutableStateOf(cloud.connected) }
    val scope=rememberCoroutineScope()
    fun run(action:suspend ()->Unit) {
        if(busy) return
        scope.launch {
            busy=true
            try { action() }
            catch(e:kotlinx.coroutines.CancellationException) { throw e }
            catch(e:Exception) { message=e.message ?: "同步失敗"; logged=cloud.connected }
            finally { busy=false; code=null }
        }
    }
    suspend fun refresh() { revisions=withContext(Dispatchers.IO) { cloud.list() } }
    LaunchedEffect(Unit) { if(logged) run { refresh() } }
    AlertDialog(onDismissRequest={if(!busy) onDismiss()},title={Text("OneDrive 專案同步")},text={
        Column(Modifier.heightIn(max=400.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            if(!logged) {
                OutlinedTextField(clientId,{clientId=it},label={Text("Microsoft 應用程式 ID")},singleLine=true)
                Button(enabled=!busy,onClick={run {
                    onClientId(clientId)
                    val c=withContext(Dispatchers.IO) { cloud.beginLogin(clientId) }
                    code=c
                    var wait=c.interval
                    while(true) {
                        delay(wait*1000L)
                        wait=withContext(Dispatchers.IO) { cloud.poll(c) }
                        if(wait==0) break
                    }
                    logged=true; message="登入完成"; refresh()
                }}) { Text("Microsoft 登入") }
                code?.let { c -> Text("使用瀏覽器開啟 ${c.verificationUri} 並輸入代碼：${c.userCode}"); TextButton(onClick={openBrowser(c.verificationUri)}) { Text("開啟登入頁") } }
            } else {
                Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    Button(enabled=!busy,onClick={run {
                        val pair=withContext(Dispatchers.IO) { upload() }
                        withContext(Dispatchers.IO) { cloud.upload(pair.first,pair.second) }
                        message="已上傳本機版本"; refresh()
                    }}) { Text("上傳已存專案") }
                    OutlinedButton(enabled=!busy,onClick={run { refresh() }}) { Text("重新整理") }
                }
                TextButton(enabled=!busy,onClick={cloud.disconnect(); logged=false; revisions=emptyList()}) { Text("登出") }
                Text("雲端版本（下載不覆寫目前專案）")
                revisions.forEach { rev ->
                    OutlinedButton(enabled=!busy,onClick={run {
                        withContext(Dispatchers.IO) { download(rev,cloud.download(rev)) }
                        onDownloaded()
                        message="已下載至本機專案資料夾"
                    }},modifier=Modifier.fillMaxWidth()) { Text(rev.displayName+" · "+rev.modified+" · "+rev.digest.take(8)) }
                }
            }
            if(busy) CircularProgressIndicator()
            Text(message)
        }
    },confirmButton={TextButton(onClick=onDismiss,enabled=!busy) { Text("關閉") }})

}
