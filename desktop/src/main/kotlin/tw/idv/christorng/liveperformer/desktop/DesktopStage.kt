package tw.idv.christorng.liveperformer.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import javax.sound.midi.ShortMessage
import kotlin.math.roundToInt
import tw.idv.christorng.liveperformer.PortableMidiEvent

private val stageColors=listOf(Color(0xFFF87171),Color(0xFFFBBF24),Color(0xFF4ADE80),
    Color(0xFF60A5FA),Color(0xFFC084FC),Color(0xFF22D3EE),Color(0xFFFB7185),Color(0xFF34D399))
private fun laneColor(ch:Int)=stageColors[if(ch==9)0 else if(ch<0)5 else (ch%7)+1]

@Composable
private fun StageButton(label:String, active:Boolean=false, red:Boolean=false, action:()->Unit) {
    Box(Modifier.size(54.dp,48.dp).background(
        if(red && active) Color(0xFFAD3030) else if(active) MaterialTheme.colors.primary else Color(0xFF374151),
        RoundedCornerShape(10.dp)).clickable(onClick=action),contentAlignment=Alignment.Center) {
        Text(label,fontSize=23.sp,fontWeight=FontWeight.Bold,color=if(active&&!red) Color.Black else Color.White)
    }
}

@Composable
private fun StageFader(value:Float,max:Float,onChange:(Float)->Unit) {
    val change by rememberUpdatedState(onChange)
    Column(horizontalAlignment=Alignment.CenterHorizontally) {
        Text(if(max==127f) value.roundToInt().toString() else "${(value*100).roundToInt()}%",fontSize=12.sp)
        Canvas(Modifier.size(38.dp,124.dp)
            .pointerInput(max) { detectTapGestures { change(((size.height-it.y)/size.height*max).coerceIn(0f,max)) } }
            .pointerInput(max) { detectVerticalDragGestures { event,_ ->
                event.consume(); change(((size.height-event.position.y)/size.height*max).coerceIn(0f,max))
            } }) {
            val x=size.width/2
            val y=size.height*(1-value/max)
            drawLine(Color(0xFF455263),Offset(x,0f),Offset(x,size.height),8.dp.toPx())
            drawLine(Color(0xFF4ADE80),Offset(x,y),Offset(x,size.height),8.dp.toPx())
            drawCircle(Color.White,6.dp.toPx(),Offset(x,y))
        }
    }
}

@Composable
private fun TrackSwitch(label:String,active:Boolean,color:Color,enabled:Boolean,action:()->Unit) {
    Box(Modifier.size(34.dp,38.dp).background(if(active)color else Color(0xFF253044),RoundedCornerShape(6.dp))
        .clickable(enabled=enabled,onClick=action),contentAlignment=Alignment.Center) {
        Text(label,color=if(enabled)Color.White else Color.Gray,fontWeight=FontWeight.Bold)
    }
}

@Composable
fun DesktopStage(
    state:DesktopEngine.StageState,
    engine:DesktopEngine,
    action:((()->Unit))->Unit,
    changed:()->Unit,
    openProject:()->Unit,
    openSystem:()->Unit,
    editTrack:(Int,String)->Unit,
    addTrack:()->Unit,
    fileName:String,
    dirty:Boolean
) {
    var fraction by remember { mutableStateOf(.34f) }
    var mode by remember { mutableStateOf(0) }
    var base by remember { mutableStateOf(48) }
    var masterMenu by remember { mutableStateOf(false) }
    val density=LocalDensity.current
    Column(Modifier.fillMaxSize().padding(horizontal=10.dp,vertical=5.dp)) {
        Row(Modifier.fillMaxWidth().height(42.dp),verticalAlignment=Alignment.CenterVertically) {
            Text("LivePerformer",fontWeight=FontWeight.Bold,fontSize=17.sp)
            Spacer(Modifier.width(14.dp))
            Text(fileName+if(dirty)" · 未儲存" else "",color=MaterialTheme.colors.onSurface.copy(alpha=.7f),
                maxLines=1,overflow=TextOverflow.Ellipsis,modifier=Modifier.weight(1f))
            TextButton(onClick=openProject) { Text("專案") }
            TextButton(onClick=openSystem) { Text("系統") }
        }
        Row(Modifier.fillMaxWidth().height(60.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(9.dp)) {
            StageButton(if(state.playing)"■" else "▶",state.playing) { action { engine.playStop() } }
            StageButton(if(state.recording)"■" else if(state.armed)"◎" else "●",state.recording||state.armed,true) {
                action { engine.recordToggle(); changed() }
            }
            Column {
                Text("${state.bpm} BPM",fontWeight=FontWeight.Bold)
                Text("${state.beats}/${state.unit} · ${state.bars} 小節",fontSize=11.sp)
            }
            Text(if(state.playing) "${state.tick/(state.length/state.bars)+1} / ${state.bars}" else "1 / ${state.bars}",fontSize=13.sp)
            Text(state.status,color=if(state.recording||state.armed)Color(0xFFF87171) else MaterialTheme.colors.primary)
            Spacer(Modifier.weight(1f))
            Box {
                OutlinedButton(onClick={masterMenu=true}) { Text("主音量 ${(state.gain*100).roundToInt()}%") }
                DropdownMenu(expanded=masterMenu,onDismissRequest={masterMenu=false}) {
                    Column(Modifier.padding(12.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                        Text("主音量"); StageFader(state.gain,1.5f) { action { engine.setMasterGain(it) } }
                    }
                }
            }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val left=(maxWidth*fraction).coerceIn(minOf(230.dp,maxWidth*.7f),maxWidth*.76f)
            val solo=state.tracks.any { it.solo && it.channel>=0 }
            LazyColumn(Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                item {
                    Row(Modifier.fillMaxWidth().height(25.dp),verticalAlignment=Alignment.CenterVertically) {
                        Text("音軌",Modifier.width(left).padding(start=12.dp),fontSize=12.sp)
                        Row(Modifier.weight(1f)) {
                            repeat(state.bars) { bar ->
                                Text((bar+1).toString(),Modifier.weight(1f).padding(start=5.dp),fontSize=11.sp)
                            }
                        }
                    }
                }
                items(state.tracks,key={it.id}) { track ->
                    val selected=state.selected==track.index
                    val supported=track.channel>=0
                    val audible=!track.muted&&(!solo||track.solo)
                    var showTrackMenu by remember(track.id) { mutableStateOf(false) }
                    var showVolume by remember(track.id) { mutableStateOf(false) }
                    Row(Modifier.fillMaxWidth().height(65.dp)) {
                        Row(Modifier.width(left).fillMaxHeight().background(
                            if(selected) Color(0xFF29465F) else Color(0xFF263142),RoundedCornerShape(topStart=7.dp,bottomStart=7.dp)),
                            verticalAlignment=Alignment.CenterVertically) {
                            Column(Modifier.width(40.dp).fillMaxHeight().clickable(enabled=supported) {
                                action { engine.toggleTarget(track.index);changed() }
                            },verticalArrangement=Arrangement.Center,horizontalAlignment=Alignment.CenterHorizontally) {
                                Text((track.index+1).toString(),fontWeight=FontWeight.Bold,
                                    color=if(state.capture==track.index)Color(0xFFEF4444) else if(track.index in state.targets)Color(0xFF7DD3FC) else Color.White)
                                Box(Modifier.size(7.dp).background(if(state.capture==track.index)Color(0xFFEF4444) else if(track.index in state.targets)Color(0xFF7DD3FC) else Color.Transparent,RoundedCornerShape(5.dp)))
                            }
                            Box(Modifier.weight(1f).fillMaxHeight()) {
                                Column(Modifier.fillMaxSize().clickable {
                                    if(selected)showTrackMenu=true else action { engine.select(track.index);changed() }
                                }.padding(horizontal=4.dp),verticalArrangement=Arrangement.Center) {
                                    Text(track.name,maxLines=1,overflow=TextOverflow.Ellipsis,fontWeight=FontWeight.Bold)
                                    Text(if(!supported)"音訊軌 · 尚未支援" else if(track.fontId!="gm") "自訂音色 · GM 代替" else if(track.volume==0)"音量 0" else "",
                                        fontSize=10.sp,maxLines=1,color=Color(0xFF9CA9B9))
                                }
                                DropdownMenu(expanded=showTrackMenu,onDismissRequest={showTrackMenu=false}) {
                                    if(supported && track.channel!=9) DropdownMenuItem(onClick={showTrackMenu=false;editTrack(track.index,"instrument")}) { Text("變更樂器") }
                                    DropdownMenuItem(onClick={showTrackMenu=false;editTrack(track.index,"rename")}) { Text("重新命名") }
                                    if(supported) DropdownMenuItem(onClick={showTrackMenu=false;editTrack(track.index,"clear")}) { Text("清除錄製") }
                                    DropdownMenuItem(onClick={showTrackMenu=false;editTrack(track.index,"delete")}) { Text("刪除音軌") }
                                }
                            }
                            TrackSwitch("M",track.muted,Color(0xFFAA3434),supported) { action { engine.toggleMute(track.index);changed() } }
                            Spacer(Modifier.width(3.dp))
                            TrackSwitch("S",track.solo,Color(0xFF966600),supported) { action { engine.toggleSolo(track.index);changed() } }
                            Box(Modifier.width(23.dp).fillMaxHeight(),contentAlignment=Alignment.Center) {
                                Canvas(Modifier.width(7.dp).height(48.dp).clickable(enabled=supported){showVolume=true}) {
                                    drawRect(Color(0xFF455263))
                                    val h=size.height*track.volume/127f
                                    drawRect(if(audible)Color(0xFF2ABF86) else Color.Gray,Offset(0f,size.height-h),Size(size.width,h))
                                }
                                DropdownMenu(expanded=showVolume,onDismissRequest={showVolume=false}) {
                                    Column(Modifier.padding(12.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                                        Text(track.name)
                                        StageFader(track.volume.toFloat(),127f) { v -> action { engine.setVolume(track.index,v.roundToInt());changed() } }
                                        TextButton(onClick={action { engine.setVolume(track.index,100);changed() }}) { Text("恢復預設音量") }
                                    }
                                }
                            }
                        }
                        StageLane(track,state,audible,Modifier.weight(1f).fillMaxHeight().clickable {
                            action { engine.select(track.index);changed() }
                        })
                    }
                }
                item {
                    Box(Modifier.width(left).height(34.dp).background(Color(0xFF263142),RoundedCornerShape(7.dp)).clickable(onClick=addTrack),
                        contentAlignment=Alignment.Center) { Text("+ 新增樂器",fontWeight=FontWeight.Bold) }
                }
            }
            Canvas(Modifier.fillMaxSize()) {
                val x=left.toPx()+(size.width-left.toPx())*state.tick/state.length
                drawLine(Color.White.copy(alpha=.9f),Offset(x,25.dp.toPx()),Offset(x,size.height),2.dp.toPx())
            }
            Box(Modifier.offset(x=left-8.dp).width(16.dp).fillMaxHeight().pointerInput(maxWidth) {
                detectHorizontalDragGestures { event,amount ->
                    event.consume()
                    fraction=(fraction+with(density){amount.toDp().value}/maxWidth.value.coerceAtLeast(1f)).coerceIn(.18f,.76f)
                }
            },contentAlignment=Alignment.BottomCenter) {
                Canvas(Modifier.fillMaxSize()) { drawLine(Color(0xFF91A0B5),Offset(size.width/2,0f),Offset(size.width/2,size.height),1.dp.toPx()) }
                Box(Modifier.size(16.dp,30.dp).background(Color(0xFF374151),RoundedCornerShape(4.dp)),contentAlignment=Alignment.Center) { Text("↔",fontSize=12.sp) }
            }
        }
        Row(Modifier.fillMaxWidth().height(38.dp),verticalAlignment=Alignment.CenterVertically) {
            TextButton(onClick={mode=(mode+1)%3}) { Text(listOf("鍵盤","監看","隱藏")[mode]) }
            Text(state.midi,color=MaterialTheme.colors.primary,modifier=Modifier.weight(1f),maxLines=1,overflow=TextOverflow.Ellipsis)
            if(mode==0) {
                TextButton(onClick={base=(base-12).coerceAtLeast(0)}) { Text("−") }
                Text("C${base/12-1}")
                TextButton(onClick={base=(base+12).coerceAtMost(96)}) { Text("+") }
            }
        }
        if(mode!=2) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val pitches=state.notes.keys+state.tracks.filter{it.index in state.targets}.flatMap{t->t.events.filter{it.type==0 && it.b>0}.map{it.a}}
                val lo=((pitches.minOrNull()?:base)/12*12).coerceIn(0,108)
                val hi=((pitches.maxOrNull()?:base+23)/12*12+12).coerceAtMost(120)
                val octaves=if(mode==1)((hi-lo)/12).coerceIn(2,10) else (maxWidth.value/160).toInt().coerceIn(2,6)
                val first=if(mode==1)lo.coerceAtMost(120-octaves*12) else base.coerceAtMost(120-octaves*12)
                StageKeyboard(first,octaves,state.notes,mode==1,Modifier.fillMaxWidth().height(if(mode==1)44.dp else 112.dp)) { note,on ->
                    action { engine.accept(16,if(on)ShortMessage.NOTE_ON else ShortMessage.NOTE_OFF,note,if(on)100 else 0) }
                }
            }
        }
    }
}

@Composable
private fun StageLane(track:DesktopEngine.TrackState,state:DesktopEngine.StageState,audible:Boolean,modifier:Modifier) {
    Canvas(modifier.background(Color(0xFF161F30),RoundedCornerShape(topEnd=7.dp,bottomEnd=7.dp))) {
        repeat(state.bars*state.beats) { step ->
            if(step>0) { val x=size.width*step/(state.bars*state.beats)
                drawLine(Color.White.copy(alpha=if(step%state.beats==0).42f else .10f),Offset(x,0f),Offset(x,size.height),
                    if(step%state.beats==0)1.5.dp.toPx() else .6.dp.toPx())
            }
        }
        val pitches=track.events.filter { it.type==0&&it.b>0 }.map { it.a }
        val low=(pitches.minOrNull()?:48)-2
        val high=(pitches.maxOrNull()?:72)+2
        val row=size.height/(high-low+1)
        val held=mutableMapOf<Int,PortableMidiEvent>()
        fun note(e:PortableMidiEvent,end:Int) {
            val h=row.coerceAtLeast(2f)
            drawRect(laneColor(track.channel).copy(alpha=(if(audible).95f else .28f)*(.45f+.55f*e.b/127f)),
                Offset(size.width*e.tick/state.length,(high-e.a)*row),
                Size((size.width*(end-e.tick)/state.length).coerceAtLeast(1f),h))
        }
        for(e in track.events.sortedBy { it.tick }) {
            if(e.type==0&&e.b>0)held.put(e.a,e)?.let{note(it,e.tick)}
            else if(e.type==1||e.type==0&&e.b==0)held.remove(e.a)?.let{note(it,e.tick)}
        }
        held.values.forEach { note(it,state.length) }
    }
}

@Composable
private fun StageKeyboard(first:Int,octaves:Int,active:Map<Int,Int>,readOnly:Boolean,modifier:Modifier,send:(Int,Boolean)->Unit) {
    val emit by rememberUpdatedState(send)
    val whites=remember(first,octaves) { (first until first+octaves*12).filter { it%12 in listOf(0,2,4,5,7,9,11) } }
    val blacks=remember(first,octaves) { whites.mapIndexedNotNull { i,n -> if(n%12 in listOf(0,2,5,7,9)) (n+1) to (i+1) else null } }
    Canvas(modifier.pointerInput(first,octaves,readOnly) {
        if(!readOnly) detectTapGestures(onPress={ pos ->
            val w=size.width.toFloat()/whites.size
            val black=if(pos.y<size.height*.61f)blacks.firstOrNull { (_,i)->kotlin.math.abs(pos.x-i*w)<w*.30f }?.first else null
            val pitch=black?:whites[(pos.x/w).toInt().coerceIn(0,whites.lastIndex)]
            emit(pitch,true)
            try { tryAwaitRelease() } finally { emit(pitch,false) }
        })
    }) {
        val w=size.width/whites.size
        whites.forEachIndexed { i,n ->
            drawRect(if(n in active)Color(0xFF60A5FA) else Color(0xFFF3F4F6),Offset(i*w,0f),Size((w-1f).coerceAtLeast(1f),size.height))
        }
        blacks.forEach { (n,i) ->
            drawRect(if(n in active)Color(0xFF38BDF8) else Color(0xFF17202E),Offset(i*w-w*.30f,0f),Size(w*.60f,size.height*.61f))
        }
    }
}
