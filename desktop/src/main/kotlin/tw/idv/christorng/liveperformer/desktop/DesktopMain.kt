package tw.idv.christorng.liveperformer.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tw.idv.christorng.liveperformer.CloudProjects
import java.awt.FileDialog
import java.io.File
import tw.idv.christorng.liveperformer.GmPrograms
import tw.idv.christorng.liveperformer.MidiInputProfile

fun main(args: Array<String>) {
    if (args.firstOrNull() == "--self-test") {
        val report = File(args.getOrNull(1) ?: error("Missing self-test report path"))
        WindowsSynth().use { synth ->
            synth.open(audio=false)
            synth.channel(0).pitchBend(0,0)
            synth.channel(0).pitchBend(127,127)
            synth.channel(0).pitchBend(0,64)
            check(synth.verifyRenderedSound()) { "Native FluidSynth render failed" }
        }
        report.writeText("PASS: native DLL, bundled SoundFont and PCM render\n")
        return
    }
    desktopApp()
}

private fun desktopApp() = application {
    val initial=remember { DesktopProject.demo() }
    val result=remember { runCatching { DesktopStorage.ensure(); DesktopEngine(initial) } }
    val engine=result.getOrNull()
    DisposableEffect(engine) { onDispose { engine?.close() } }
    var dirty by remember { mutableStateOf(false) }
    var askClose by remember { mutableStateOf(false) }
    Window(onCloseRequest={if(dirty)askClose=true else exitApplication()},title="LivePerformer",
        state=rememberWindowState(width=1200.dp,height=750.dp)) {
        MaterialTheme(colors=darkColors(primary=Color(0xFF8BC8F5),background=Color(0xFF111827),surface=Color(0xFF1F2937))) {
            Surface(Modifier.fillMaxSize()) {
                if(engine==null) Text("音訊啟動失敗："+result.exceptionOrNull()?.message)
                else {
                    var stage by remember { mutableStateOf(engine.stage()) }
                    val cloud=remember { CloudProjects(File(DesktopStorage.root,"cloud-sync"),DesktopCloudCredentials(File(DesktopStorage.root,"cloud-sync.dpapi"))) }
                    val scope=rememberCoroutineScope()
                    var showCloud by remember { mutableStateOf(false) }
                    var libraryRevision by remember { mutableIntStateOf(0) }
                    var projectMenu by remember { mutableStateOf(false) }
                    var systemMenu by remember { mutableStateOf(false) }
                    var savedFile by remember { mutableStateOf<File?>(null) }
                    var savedDigest by remember { mutableStateOf<String?>(null) }
                    var error by remember { mutableStateOf<String?>(null) }
                    var edit by remember { mutableStateOf<Pair<Int,String>?>(null) }
                    var devices by remember { mutableStateOf(engine.devices()) }
                    fun guarded(block:()->Unit) {
                        runCatching { block();stage=engine.stage() }.onFailure { error=it.message ?: it.toString() }
                    }
                    fun enqueueSaved(file:File) {
                        if(!cloud.connected)return
                        try {
                            cloud.enqueue(file.name,file.readText(),file.canonicalPath)
                            scope.launch {
                                try {
                                    val result=withContext(Dispatchers.IO){cloud.flushPending()}
                                    if(result.conflicts>0)error=result.message
                                } catch(e:Exception){error="本機已儲存；稍後重試雲端同步："+e.message}
                            }
                        } catch(e:Exception){error="本機已儲存；無法加入同步佇列："+e.message}
                    }
                    fun importCloudRevision(revision:CloudProjects.Revision,content:String):String {
                        val safeName=revision.displayName.replace(Regex("[^\\p{L}\\p{N} _.-]"),"_").take(56).trim(' ','.').ifBlank{"Project"}
                        val target=File(DesktopStorage.projects,safeName+" ("+revision.digest.take(12)+").lvp")
                        if(!target.exists()) {
                            val tmp=File.createTempFile(".cloud-",".tmp",DesktopStorage.projects)
                            try {tmp.writeText(content);java.nio.file.Files.move(tmp.toPath(),target.toPath())}
                            finally {tmp.delete()}
                        } else check(target.readText()==content){"本機已有不同內容的版本"}
                        return target.canonicalPath
                    }
                    fun choose(mode:Int):File? = FileDialog(window,if(mode==FileDialog.LOAD)"開啟專案" else "另存專案",mode).let {
                        it.directory=DesktopStorage.projects.absolutePath
                        it.isVisible=true
                        val f=it.file?.let { name->File(it.directory,name) }
                        it.dispose();f
                    }
                    fun open(f:File) = guarded {
                        check(!dirty && !engine.recording && !engine.armed) { "請先結束錄製並儲存目前專案" }
                        engine.setProject(DesktopProject.open(f)); savedFile=f; savedDigest=CloudProjects.digest(f.readBytes()); projectMenu=false
                    }
                    fun save() = guarded {
                        check(!engine.recording && !engine.armed) { "請先結束錄製" }
                        choose(FileDialog.SAVE)?.let { f ->
                            val target=if(f.extension.equals("lvp",true))f else File(f.path+".lvp")
                            engine.saveCopy(target);savedFile=target;savedDigest=CloudProjects.digest(target.readBytes());dirty=false;projectMenu=false
                            enqueueSaved(target)
                        }
                    }
                    fun update() = guarded {
                        check(!engine.recording && !engine.armed) { "請先結束錄製" }
                        val file=savedFile?:error("請先另存新檔")
                        val digest=savedDigest?:error("請先另存新檔")
                        savedDigest=engine.saveUpdate(file,digest);dirty=false;projectMenu=false
                        enqueueSaved(file)
                    }
                    LaunchedEffect(engine) {
                        while(true) { stage=engine.stage();delay(50) }
                    }
                    LaunchedEffect(projectMenu,showCloud,stage.playing) {
                        if(!showCloud && !stage.playing && cloud.connected) {
                            try {
                                val result=withContext(Dispatchers.IO){cloud.synchronize(::importCloudRevision)}
                                if(result.downloaded>0)libraryRevision++
                                if(result.conflicts>0)error=result.message
                            }catch(e:kotlinx.coroutines.CancellationException){throw e}
                            catch(_:Exception) { /* Offline use remains available. The cloud dialog exposes pending work. */ }
                        }
                    }
                    DesktopStage(stage,engine,::guarded,{dirty=true},{projectMenu=true},{devices=engine.devices();systemMenu=true},
                        {i,kind->edit=i to kind},{edit=-1 to "add"},savedFile?.nameWithoutExtension?:"未命名專案",dirty)
                    if(projectMenu) {
                        var bpm by remember { mutableStateOf(stage.bpm.toString()) }
                        val recent=remember(libraryRevision){DesktopStorage.projects.listFiles().orEmpty().filter{it.extension.equals("lvp",true)}.sortedByDescending{it.lastModified()}.take(8)}
                        AlertDialog(onDismissRequest={projectMenu=false},title={Text("專案設定")},
                            text={Column(Modifier.heightIn(max=420.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                                Text("目前專案："+(savedFile?.name?:"未命名"))
                                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                    Button(onClick=::update,enabled=savedFile!=null){Text("更新")}
                                    OutlinedButton(onClick=::save){Text("另存新檔")}
                                    OutlinedButton(onClick={guarded{choose(FileDialog.LOAD)?.let(::open)}}){Text("讀取")}
                                    OutlinedButton(onClick={projectMenu=false;showCloud=true}){Text("雲端同步")}
                                }
                                OutlinedButton(onClick={guarded{check(!dirty){"請先另存目前專案"};engine.setProject(DesktopProject.demo());savedFile=null;savedDigest=null;dirty=true;projectMenu=false}}){Text("新專案")}
                                Divider()
                                Text("拍速與小節")
                                OutlinedTextField(bpm,{bpm=it},label={Text("BPM")},singleLine=true)
                                TextButton(onClick={guarded{engine.setTempo(bpm.toInt());dirty=true}}){Text("套用拍速")}
                                Text("${stage.beats}/${stage.unit} · ${stage.bars} 小節")
                                Divider()
                                Text("最近使用的專案")
                                recent.forEach { f -> OutlinedButton(onClick={open(f)},modifier=Modifier.fillMaxWidth()){Text(f.name,maxLines=1)} }
                            }},confirmButton={TextButton(onClick={projectMenu=false}){Text("關閉")}})
                    }
                    if(systemMenu) {
                        var midiProfile by remember { mutableStateOf(engine.inputProfile()) }
                        AlertDialog(onDismissRequest={systemMenu=false},title={Text("系統設定")},
                            text={Column(Modifier.heightIn(max=400.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                                Text("音訊：FluidSynth / WASAPI")
                                Text("主音量")
                                Slider(stage.gain,{v->guarded{engine.setMasterGain(v)}},valueRange=0f..1.5f)
                                Divider()
                                Text("CC11 表情：${midiProfile.deviceNameContains} / Ch${midiProfile.channel}")
                                Row { Text("反轉 CC11"); Switch(midiProfile.invertExpression, { v ->
                                    guarded { val p=midiProfile.copy(invertExpression=v); engine.setInputProfile(p); midiProfile=p }
                                }) }
                                OutlinedButton(onClick={guarded {
                                    val dialog=FileDialog(window,"匯入 MIDI 輸入設定",FileDialog.LOAD)
                                    try {
                                        dialog.isVisible=true
                                        dialog.file?.let { name ->
                                            val file=File(dialog.directory,name)
                                            require(file.length()<=16384) { "MIDI 輸入設定過大" }
                                            val p=MidiInputProfile.parse(file.readText())
                                            engine.setInputProfile(p); midiProfile=p
                                        }
                                    } finally { dialog.dispose() }
                                }}){Text("匯入輸入設定")}
                                OutlinedButton(onClick={guarded {
                                    val p=MidiInputProfile(); engine.setInputProfile(p); midiProfile=p
                                }}){Text("恢復 MPK 預設")}
                                Text("MIDI 輸入裝置")
                                OutlinedButton(onClick={devices=engine.devices()}){Text("重新掃描")}
                                devices.forEach { d -> OutlinedButton(onClick={guarded{engine.connect(d)}},modifier=Modifier.fillMaxWidth()){Text(d.name)} }
                                Text(stage.status)
                            }},confirmButton={TextButton(onClick={systemMenu=false}){Text("關閉")}})
                    }
                    edit?.let { (i,kind) ->
                        val track=stage.tracks.firstOrNull{it.index==i}
                        var name by remember(i,kind){mutableStateOf(track?.name?:"")}
                        var query by remember(i,kind){mutableStateOf("")}
                        val instruments=kind=="add"||kind=="instrument"
                        AlertDialog(onDismissRequest={edit=null},title={Text(when(kind){"add"->"新增樂器";"instrument"->"變更樂器";"rename"->"重新命名";"clear"->"清除錄製";else->"刪除音軌"})},
                            text={Column(Modifier.heightIn(max=420.dp).verticalScroll(rememberScrollState())) {
                                if(instruments) {
                                    OutlinedTextField(query,{query=it},label={Text("搜尋 GM 樂器")},singleLine=true)
                                    if(kind=="add")TextButton(onClick={guarded{engine.addInstrument(0,true);dirty=true;edit=null}}){Text("鼓組")}
                                    GmPrograms.names.forEachIndexed { program,label ->
                                        if(label.contains(query,true))TextButton(onClick={guarded{
                                            if(kind=="add")engine.addInstrument(program)else engine.instrument(i,program)
                                            dirty=true;edit=null
                                        }}){Text(label)}
                                    }
                                } else if(kind=="rename") OutlinedTextField(name,{name=it},singleLine=true)
                                else Text("確定要"+if(kind=="clear")"清除 "+(track?.name?:"")+" 的錄製？" else "刪除 "+(track?.name?:"")+"？")
                            }},confirmButton={
                                if(!instruments)TextButton(onClick={guarded {
                                    when(kind){"rename"->engine.rename(i,name);"clear"->engine.replaceEvents(i,emptyList());"delete"->engine.removeTrack(i)}
                                    dirty=true;edit=null
                                }}){Text("確定")}
                            },dismissButton={TextButton(onClick={edit=null}){Text("取消")}})
                    }
                    if(showCloud) DesktopCloudDialog(cloud,onDismiss={showCloud=false},upload={
                        val f=savedFile?:error("請先另存專案")
                        val content=f.readText()
                        check(runCatching{CloudProjects.projectId(content)}.isSuccess){"舊專案請先更新或另存以建立同步識別碼"}
                        Triple(f.name,content,f.canonicalPath)
                    },download=::importCloudRevision,onDownloaded={libraryRevision++})
                    error?.let { msg->AlertDialog(onDismissRequest={error=null},title={Text("LivePerformer")},text={Text(msg)},confirmButton={TextButton(onClick={error=null}){Text("確定")}}) }
                    if(askClose)AlertDialog(onDismissRequest={askClose=false},title={Text("尚未儲存")},
                        text={Text("確定放棄目前未儲存的變更？")},confirmButton={TextButton(onClick={exitApplication()}){Text("放棄")}},
                        dismissButton={TextButton(onClick={askClose=false}){Text("取消")}})
                }
            }
        }
    }
}
