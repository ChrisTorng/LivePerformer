package tw.idv.christorng.liveperformer.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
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
import tw.idv.christorng.liveperformer.OneDriveProjects
import java.awt.FileDialog
import java.io.File

fun main(args: Array<String>) {
    if (args.firstOrNull() == "--self-test") {
        val report = File(args.getOrNull(1) ?: error("Missing self-test report path"))
        WindowsSynth().use { synth ->
            synth.open(audio=false)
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
    Window(onCloseRequest=::exitApplication,title="LivePerformer",state=rememberWindowState(width=1100.dp,height=650.dp)) {
        MaterialTheme(colors=darkColors()) {
            Surface(Modifier.fillMaxSize()) {
                if(engine==null) Text("音訊啟動失敗："+result.exceptionOrNull()?.message)
                else {
                    var project by remember { mutableStateOf(initial) }
                    val cloud=remember { OneDriveProjects() }
                    val scope=rememberCoroutineScope()
                    var showCloud by remember { mutableStateOf(false) }
                    var savedFile by remember { mutableStateOf<File?>(null) }
                    var selected by remember { mutableStateOf(0) }
                    var tick by remember { mutableStateOf(0) }
                    var status by remember { mutableStateOf("") }
                    var notes by remember { mutableStateOf(emptyList<tw.idv.christorng.liveperformer.PortableMidiEvent>()) }
                    var error by remember { mutableStateOf<String?>(null) }
                    var dirty by remember { mutableStateOf(false) }
                    var devices by remember { mutableStateOf(engine.devices()) }
                    var deviceMenu by remember { mutableStateOf(false) }
                    fun guarded(block:()->Unit) { runCatching(block).onFailure { error=it.message ?: it.toString() } }
                    fun choose(mode:Int):File? = FileDialog(window,if(mode==FileDialog.LOAD) "開啟專案" else "另存專案",mode).let {
                        it.directory=DesktopStorage.projects.absolutePath
                        it.isVisible=true
                        val f=it.file?.let { name -> File(it.directory,name) }
                        it.dispose(); f
                    }
                    LaunchedEffect(engine,project,selected) {
                        while(true) {
                            tick=engine.tick; status=engine.status
                            notes=if(selected in 0 until project.tracks.length() && project.midi(selected)) engine.snapshotEvents(selected) else emptyList()
                            delay(50)
                        }
                    }
                    Column(Modifier.fillMaxSize().padding(12.dp)) {
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            Button(onClick={guarded {
                                check(!dirty) { "請先另存目前專案" }
                                choose(FileDialog.LOAD)?.let { f ->
                                    val p=DesktopProject.open(f)
                                    engine.setProject(p); project=p; selected=0; savedFile=f
                                }
                            }}) { Text("開啟") }
                            Button(onClick={guarded {
                                check(!engine.recording) { "請先完成錄製" }
                                choose(FileDialog.SAVE)?.let { f ->
                                    val target=if(f.extension.equals("lvp",true)) f else File(f.path+".lvp")
                                    engine.saveCopy(target)
                                    savedFile=target; dirty=false
                                    if(cloud.connected) scope.launch { try { withContext(Dispatchers.IO) { cloud.upload(target.name,target.readText()) } } catch(e:Exception) { error="本機已儲存；OneDrive 同步失敗："+e.message } }
                                }
                            }}) { Text("另存") }
                            Button(onClick={showCloud=true}) { Text("OneDrive") }
                            Button(onClick={guarded { engine.start(false) }}) { Text("播放") }
                            Button(onClick={guarded { engine.start(true); dirty=true }}) { Text("錄一輪") }
                            Button(onClick={engine.stop()}) { Text("停止") }
                            Box {
                                Button(onClick={devices=engine.devices();deviceMenu=true}) { Text("MIDI 裝置") }
                                DropdownMenu(expanded=deviceMenu,onDismissRequest={deviceMenu=false}) {
                                    devices.forEach { d -> DropdownMenuItem(onClick={deviceMenu=false;guarded { engine.connect(d) }}) { Text(d.name) } }
                                }
                            }
                            Text("${project.bpm} BPM  |  ${project.bars} 小節")
                        }
                        Row(Modifier.weight(1f).fillMaxWidth()) {
                            Column(Modifier.width(210.dp).verticalScroll(rememberScrollState())) {
                                for(i in 0 until project.tracks.length()) {
                                    val t=project.track(i)
                                    Surface(color=if(i==selected) MaterialTheme.colors.primary.copy(alpha=.35f) else MaterialTheme.colors.surface) {
                                        Text(t.optString("name","樂器")+if(!project.midi(i)) "（音訊）" else "",Modifier.fillMaxWidth().clickable { guarded { engine.select(i);selected=i } }.padding(12.dp))
                                    }
                                }
                            }
                            Canvas(Modifier.weight(1f).fillMaxHeight()) {
                                val length=project.length.toFloat()
                                val h=size.height/128f
                                for(pitch in 0..127) drawLine(if(pitch%12==0) Color.DarkGray else Color(0xff303030),Offset(0f,pitch*h),Offset(size.width,pitch*h))
                                val beats=project.bars*project.beats
                                for(b in 0..beats) { val x=b*size.width/beats; drawLine(Color.Gray,Offset(x,0f),Offset(x,size.height)) }
                                val held=mutableMapOf<Int,Int>()
                                fun note(p:Int,start:Int,end:Int) {
                                    drawRect(Color(0xff69b6e8),Offset(start/length*size.width,(127-p)*h),Size(((end-start)/length*size.width).coerceAtLeast(1f),h.coerceAtLeast(1f)))
                                }
                                notes.sortedBy { it.tick }.forEach { e ->
                                    if(e.type==0 && e.b>0) held.put(e.a,e.tick)?.let { note(e.a,it,e.tick) }
                                    else if(e.type==1 || e.type==0 && e.b==0) held.remove(e.a)?.let { note(e.a,it,e.tick) }
                                }
                                held.forEach { (p,s) -> note(p,s,project.length) }
                                val x=tick/length*size.width
                                drawLine(Color.White,Offset(x,0f),Offset(x,size.height),2f)
                            }
                        }
                        Text(status+if(dirty) "  |  未另存" else "")
                        Text("FluidSynth / WASAPI ｜ MIDI 循環演奏")
                    }
                    if(showCloud) DesktopCloudDialog(cloud, onDismiss={showCloud=false}, upload={
                        val f=savedFile ?: error("請先另存專案")
                        val content=f.readText()
                        check(runCatching { OneDriveProjects.projectId(content) }.isSuccess) { "舊專案請先另存以建立同步識別碼" }
                        f.name to content
                    }, download={ revision,content ->
                        val safeName=revision.displayName.replace(Regex("[^\\p{L}\\p{N} _.-]"),"_").take(60).trim(' ','.')
                        val target=File(DesktopStorage.projects,safeName+" ("+revision.digest.take(12)+").lvp")
                        if(!target.exists()) java.nio.file.Files.writeString(target.toPath(),content,java.nio.file.StandardOpenOption.CREATE_NEW)
                        else check(target.readText()==content) { "本機已有不同內容的版本" }
                    })
                    error?.let { msg -> AlertDialog(onDismissRequest={error=null},title={Text("LivePerformer")},text={Text(msg)},confirmButton={TextButton(onClick={error=null}) { Text("確定") }}) }
                }
            }
        }
    }
}
