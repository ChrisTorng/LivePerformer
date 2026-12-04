package tw.idv.christorng.liveperformer.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import tw.idv.christorng.liveperformer.CloudProjects

@Composable
fun DesktopCloudDialog(
    cloud:CloudProjects,onDismiss:()->Unit,
    upload:()->Triple<String,String,String>,
    download:(CloudProjects.Revision,String)->String,
    onDownloaded:()->Unit
) {
    var server by remember { mutableStateOf(cloud.server) }
    var code by remember { mutableStateOf("") }
    var paired by remember { mutableStateOf(cloud.connected) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var pending by remember { mutableIntStateOf(cloud.pendingCount()) }
    var revisions by remember { mutableStateOf(emptyList<CloudProjects.Revision>()) }
    val scope=rememberCoroutineScope()
    fun run(action:suspend ()->Unit) {
        if(busy)return
        scope.launch {
            busy=true
            try { action() }
            catch(e:CancellationException){throw e}
            catch(e:Exception){message=e.message?:"同步失敗"}
            finally {busy=false;paired=cloud.connected;pending=cloud.pendingCount()}
        }
    }
    suspend fun refresh() { revisions=withContext(Dispatchers.IO){cloud.list()} }
    LaunchedEffect(Unit){if(paired)run{refresh()}}
    AlertDialog(onDismissRequest={if(!busy)onDismiss()},title={Text("雲端同步 · Cloudflare")},text={
        Column(Modifier.heightIn(max=400.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
            if(!paired){
                Text("只需配對一次；不需要 Microsoft 帳號。")
                OutlinedTextField(server,{server=it},label={Text("同步服務 HTTPS 網址")},singleLine=true)
                OutlinedTextField(code,{code=it},label={Text("64 位配對金鑰")},singleLine=true,visualTransformation=PasswordVisualTransformation())
                Button(enabled=!busy&&server.isNotBlank()&&code.isNotBlank(),onClick={run{
                    withContext(Dispatchers.IO){cloud.pair(server,code)}
                    paired=true;code=""
                    val result=withContext(Dispatchers.IO){cloud.synchronize(download)}
                    onDownloaded();message="裝置已配對；"+result.message;refresh()
                }}){Text("配對裝置")}
            } else {
                Text(cloud.server)
                Text("待上傳：$pending")
                Button(enabled=!busy,onClick={run{
                    val result=withContext(Dispatchers.IO){cloud.synchronize(download)}
                    onDownloaded();message=result.message;refresh()
                }}){Text("同步全部更新")}
                OutlinedButton(enabled=!busy,onClick={run{
                    val result=withContext(Dispatchers.IO){
                        val (name,content,key)=upload()
                        cloud.upload(name,content,key)
                    }
                    message=result.message;refresh()
                }}){Text("上傳目前已儲存專案")}
                TextButton(enabled=!busy,onClick={run{withContext(Dispatchers.IO){cloud.disconnect()};paired=false;revisions=emptyList();message="已解除配對"}}){Text("解除此裝置配對")}
                Text("雲端版本（另存本機，不覆寫演奏中專案）")
                revisions.forEach { rev ->
                    OutlinedButton(enabled=!busy,modifier=Modifier.fillMaxWidth(),onClick={run{
                        withContext(Dispatchers.IO){cloud.downloadTo(rev,download)}
                        onDownloaded();message="已下載 "+rev.displayName
                    }}){Text(rev.displayName+" · "+rev.modified+" · "+rev.digest.take(8))}
                }
            }
            if(busy)CircularProgressIndicator()
            if(message.isNotBlank())Text(message)
        }
    },confirmButton={TextButton(enabled=!busy,onClick=onDismiss){Text("關閉")}})
}
