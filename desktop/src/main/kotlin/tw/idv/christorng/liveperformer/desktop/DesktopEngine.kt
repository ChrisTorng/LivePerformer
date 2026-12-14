package tw.idv.christorng.liveperformer.desktop

import tw.idv.christorng.liveperformer.*
import javax.sound.midi.*
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Desktop transport and MIDI input adapter. Native synthesis uses FluidSynth/WASAPI. */
class DesktopEngine(initial: DesktopProject): AutoCloseable {
    private val synth = WindowsSynth()
    private val live = 0
    private val playback = 16
    private val timer = Executors.newSingleThreadScheduledExecutor()
    private var input: MidiDevice? = null
    private var transmitter: Transmitter? = null
    private val inputProfileFile = java.io.File(DesktopStorage.root, "midi-input.json")
    private var midiInputProfile = runCatching { MidiInputProfile.parse(inputProfileFile.readText()) }
        .getOrDefault(MidiInputProfile())
    @Synchronized fun inputProfile() = midiInputProfile
    @Synchronized fun setInputProfile(profile: MidiInputProfile) {
        val temp = java.io.File.createTempFile("midi-input-", ".tmp", DesktopStorage.root)
        try {
            temp.writeText(profile.json())
            java.nio.file.Files.move(temp.toPath(), inputProfileFile.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
            midiInputProfile = profile
        } finally { temp.delete() }
    }
    private var project = initial
    private var selected = initial.selectedIndex()
    private var clips = readClips(initial)
    private var epoch = 0L
    private var previous = -1L
    private var captureTrack: Int? = null
    private var captureStart = 0L
    private var take = mutableListOf<PortableMidiEvent>()
    private val owners = mutableMapOf<Pair<Int,Int>,Set<Int>>()
    private val targets = initial.inputIndices().toMutableSet()
    private val velocities = mutableMapOf<Pair<Int,Int>,Int>()
    @Volatile var armed = false
        private set
    @Volatile var lastMidi = "MIDI —"
        private set
    @Volatile var masterGain = 0.5f
        private set
    data class TrackState(val index:Int,val id:Int,val name:String,val channel:Int,val program:Int,
        val fontId:String,val volume:Int,val muted:Boolean,val solo:Boolean,val events:List<PortableMidiEvent>)
    data class StageState(val selected:Int,val targets:Set<Int>,val tracks:List<TrackState>,
        val notes:Map<Int,Int>,val bpm:Int,val bars:Int,val beats:Int,val unit:Int,val length:Int,
        val tick:Int,val playing:Boolean,val armed:Boolean,val recording:Boolean,val capture:Int?,val status:String,val midi:String,val gain:Float)
    @Synchronized fun stage():StageState {
        val rows=(0 until project.tracks.length()).map { i ->
            val t=project.track(i)
            TrackState(i,t.getInt("id"),t.optString("name","樂器"),t.getInt("channel"),t.optInt("program"),
                t.optString("fontId","gm"),t.optInt("volume",100),t.optBoolean("muted"),t.optBoolean("solo"),clips[i])
        }
        val notes=velocities.entries.groupBy { it.key.second }.mapValues { (_,v)->v.maxOf { it.value } }
        return StageState(selected,targets.toSet(),rows,notes,project.bpm,project.bars,project.beats,project.unit,project.length,
            tick,playing,armed,recording,captureTrack,status,lastMidi,masterGain)
    }
    @Synchronized fun toggleTarget(i:Int) {
        require(i in 0 until project.tracks.length() && project.midi(i))
        if(!targets.add(i)) targets.remove(i)
        project.setTargets(targets)
    }
    @Synchronized fun setMasterGain(value:Float) {
        masterGain=value.coerceIn(0f,1.5f)
        synth.gain(masterGain)
    }
    @Synchronized fun setVolume(i:Int,value:Int) {
        require(project.midi(i))
        val v=value.coerceIn(0,127)
        project.track(i).put("volume",v)
        channel(live,i).controlChange(7,v)
        channel(playback,i).controlChange(7,v)
    }
    @Synchronized fun toggleMute(i:Int) = setPlaybackFlag(i,"muted")
    @Synchronized fun toggleSolo(i:Int) = setPlaybackFlag(i,"solo")
    private fun setPlaybackFlag(i:Int,key:String) {
        require(project.midi(i))
        val before=(0 until project.tracks.length()).filter { project.midi(it) && audible(it) }.toSet()
        val t=project.track(i)
        t.put(key,!t.optBoolean(key))
        for(j in before) if(!audible(j)) channel(playback,j).allSoundsOff()
    }
    @Synchronized fun rename(i:Int,name:String) {
        require(name.isNotBlank())
        project.track(i).put("name",name.trim().take(80))
    }
    @Synchronized fun instrument(i:Int,program:Int) {
        check(!playing && project.midi(i))
        require(program in 0..127)
        val t=project.track(i)
        check(t.getInt("channel")!=9) { "鼓組請保留原音色" }
        for(group in listOf(live,playback)) {
            channel(group,i).allSoundsOff()
            channel(group,i).programChange(0,program)
        }
        t.put("program",program).put("bank",0).put("fontId","gm")
    }
    @Synchronized fun addInstrument(program:Int,drums:Boolean=false) {
        check(!playing) { "請先停止播放" }
        val i=project.addInstrument(program,drums)
        clips.add(emptyList())
        for(group in listOf(live,playback)) {
            channel(group,i).programChange(if(drums)128 else 0,program)
            channel(group,i).controlChange(7,100)
            channel(group,i).controlChange(11,127)
        }
        select(i)
    }
    @Synchronized fun removeTrack(i:Int) {
        check(!playing) { "請先停止播放" }
        silence(live); silence(playback); owners.clear(); velocities.clear()
        project.removeTrack(i); clips.removeAt(i)
        selected=i.coerceAtMost(project.tracks.length()-1)
        targets.clear()
        if(selected>=0 && project.midi(selected)) targets.add(selected)
        project.setSelected(selected)
        project.setTargets(targets)
    }
    @Synchronized fun setTempo(bpm:Int) {
        check(!playing) { "請先停止播放" }
        project.setTempo(bpm)
    }
    @Synchronized fun playStop() { if(playing) stop() else start(armed) }
    @Synchronized fun recordToggle() {
        if(recording || armed) {
            armed=false
            if(recording) {
                captureTrack?.let { channel(playback,it).allSoundsOff() }
                finishCapture((nowTick()-captureStart).coerceIn(0L,project.length.toLong()-1).toInt())
            }
            status=if(playing) "循環播放" else "停止"
        } else {
            require(selected in 0 until project.tracks.length() && project.midi(selected)) { "請選擇 MIDI 音軌" }
            armed=true
            status=if(playing) "下一輪開始錄製" else "待錄"
        }
    }
    private fun finishCapture(endTick:Int=project.length-1) {
        val i=captureTrack
        if(i!=null) {
            val hadNotes=take.any { it.type==0 && it.b>0 }
            val expression=take.filter { it.type==2 && it.a==11 }
            if(hadNotes || expression.isNotEmpty()) {
                val last=maxOf(endTick,take.maxOfOrNull { it.tick } ?: 0).coerceIn(0,project.length-1)
                val clip=if(hadNotes) PortableLoop.closeTake(take,last+1)
                    else clips[i].filterNot { it.type==2 && it.a==11 } + expression
                val normalized=if(expression.isEmpty()) clip else
                    listOf(PortableMidiEvent(0,2,11,127)) + clip +
                        PortableMidiEvent(project.length-1,2,11,127)
                val sorted=normalized.sortedBy { it.tick }
                project.replace(i,sorted); clips[i]=sorted
            }
        }
        take.clear(); captureTrack=null; recording=false
    }
    @Volatile var playing = false
        private set
    @Volatile var tick = 0
        private set
    @Volatile var recording = false
        private set
    @Volatile var status = "就緒"
        private set
    init {
        try {
            synth.open()
            configure()
            timer.scheduleAtFixedRate({
                try { advance() } catch (e: Exception) {
                    synchronized(this) { stop(); status = "播放失敗：" + e.message }
                }
            },0,4,TimeUnit.MILLISECONDS)
        } catch (e: Throwable) { close(); throw e }
    }
    private fun channel(group: Int, i: Int) = synth.channel(group + project.track(i).getInt("channel"))
    private fun readClips(p: DesktopProject) = MutableList(p.tracks.length()) { i -> if(p.midi(i)) p.events(i) else emptyList() }
    private fun configure() {
        for (i in 0 until project.tracks.length()) if(project.midi(i)) {
            val t = project.track(i)
            val bank = if (t.getInt("channel")==9) 128 else t.optInt("bank")
            for (s in listOf(live,playback)) {
                channel(s,i).programChange(bank,t.optInt("program"))
                channel(s,i).controlChange(7,t.optInt("volume",100))
                channel(s,i).controlChange(11,127)
            }
        }
    }
    private fun silence(group: Int) {
        for (i in group until group + 16) synth.channel(i).apply { controlChange(64,0); allSoundsOff(); controlChange(11,127); pitchBend(0,64); controlChange(1,0) }
    }
    @Synchronized fun setProject(p: DesktopProject) {
        stop()
        silence(live); owners.clear(); velocities.clear()
        val loaded=readClips(p)
        project=p; clips=loaded; selected=p.selectedIndex()
        targets.clear(); targets.addAll(p.inputIndices()); velocities.clear()
        configure()
    }
    @Synchronized fun select(i: Int) {
        require(i in 0 until project.tracks.length())
        // Releases remain addressed to the track which received the original NoteOn.
        selected=i
        targets.clear()
        if(project.midi(i)) targets.add(i)
        project.setSelected(i)
    }
    @Synchronized fun snapshotEvents(i: Int): List<PortableMidiEvent> = clips[i].toList()
    @Synchronized fun replaceEvents(i: Int, events: List<PortableMidiEvent>) {
        require(!playing)
        project.replace(i,events)
        clips[i]=events.sortedBy { it.tick }
    }
    @Synchronized fun saveCopy(file: java.io.File) { project.saveCopy(file) }
    @Synchronized fun saveUpdate(file:java.io.File,expectedDigest:String):String = project.saveUpdate(file,expectedDigest)
    private fun nowTick(): Long =
        ((System.nanoTime()-epoch).coerceAtLeast(0)* (project.bpm / 60e9) * LoopMath.PPQ).toLong()
    @Synchronized fun start(record: Boolean) {
        if(playing) stop()
        if(record) require(selected in 0 until project.tracks.length() && project.midi(selected)) { "請選擇 MIDI 音軌" }
        take.clear(); captureTrack=if(record) selected else null
        captureStart=0; armed=false
        previous=-1; tick=0; epoch=System.nanoTime()
        recording=record; playing=true; status=if(record) "錄製中" else "循環播放"
        advance()
    }
    @Synchronized fun stop() {
        if(playing && recording) finishCapture((nowTick()-captureStart).coerceIn(0L,project.length.toLong()-1).toInt())
        else finishCapture()
        playing=false; armed=false
        if(synth.isOpen) silence(playback)
        tick=0; status="停止"
    }
    private fun dispatch(s: Int,i: Int,e: PortableMidiEvent) {
        val c=channel(s,i)
        when(e.type) {
            0 -> if(e.b==0) c.noteOff(e.a) else c.noteOn(e.a,e.b)
            1 -> c.noteOff(e.a)
            2 -> c.controlChange(e.a,e.b)
        }
    }
    private fun audible(i: Int): Boolean {
        val anySolo=(0 until project.tracks.length()).any { project.midi(it) && project.track(it).optBoolean("solo") }
        val t=project.track(i)
        return !t.optBoolean("muted") && (!anySolo || t.optBoolean("solo"))
    }
    @Synchronized private fun advance() {
        if(!playing) return
        val at=nowTick()
        if(at-previous>project.length) { stop(); status="時鐘中斷，已停止"; return }
        var replaced: Int? = null
        var boundary = 0L
        if(at/project.length>maxOf(previous,0L)/project.length) {
            boundary=at/project.length*project.length
            val cap=captureTrack
            if(cap!=null) {
                val hadNotes=take.any { it.type==0 && it.b>0 }
                finishCapture()
                if(hadNotes) replaced=cap
                armed=true
            }
            if(armed && selected in 0 until project.tracks.length() && project.midi(selected)) {
                captureTrack=selected; captureStart=boundary
                recording=true; armed=false; status="錄製中"
            }
        }
        for(i in 0 until project.tracks.length()) {
            if(!project.midi(i) || !audible(i) || i==captureTrack && take.any { it.type==0 && it.b>0 }) continue
            val from=if(i==replaced) maxOf(previous,boundary-1) else previous
            PortableLoop.eventsBetween(clips[i],project.length,from,at).forEach { (_,e) -> dispatch(playback,i,e) }
        }
        previous=at; tick=(at%project.length).toInt()
    }
    fun devices(): List<MidiDevice.Info> = MidiSystem.getMidiDeviceInfo().filter {
        runCatching { MidiSystem.getMidiDevice(it).maxTransmitters != 0 }.getOrDefault(false)
    }
    @Synchronized fun connect(info: MidiDevice.Info) {
        transmitter?.close(); input?.close()
        silence(live); owners.clear()
        val device=MidiSystem.getMidiDevice(info)
        device.open()
        try {
            val tx=device.transmitter
            tx.receiver=object: Receiver {
                override fun send(message: MidiMessage, timeStamp: Long) {
                    if(message is ShortMessage) accept(message.channel,message.command,message.data1,message.data2,info.name)
                }
                override fun close() {}
            }
            input=device; transmitter=tx
            status="MIDI: "+info.name
        } catch(e:Exception) { device.close(); throw e }
    }
    @Synchronized fun accept(sourceChannel: Int, command: Int, a: Int, b: Int, deviceName: String = "") {
        if(a !in 0..127 || b !in 0..127) return
        if(playing) advance()
        val key=sourceChannel to a
        val on=command==ShortMessage.NOTE_ON && b>0
        val off=command==ShortMessage.NOTE_OFF || command==ShortMessage.NOTE_ON && b==0
        if(on) {
            owners.remove(key)?.forEach { channel(live,it).noteOff(a) }
            velocities[key]=b
        } else if(off) velocities.remove(key)
        lastMidi="MIDI ch ${sourceChannel+1} · "+when {
            on -> "Note On $a / $b"
            off -> "Note Off $a"
            command==ShortMessage.CONTROL_CHANGE -> "CC $a / $b"
            command==ShortMessage.PITCH_BEND -> "Pitch Bend ${a or (b shl 7)}"
            else -> "$command / $a / $b"
        }
        val destinations=when {
            on -> targets.filter { project.midi(it) }.toSet().also { owners[key]=it }
            off -> owners.remove(key) ?: emptySet()
            else -> targets.toSet()
        }
        if(command==ShortMessage.PITCH_BEND) {
            for(i in destinations) if(project.midi(i)) channel(live,i).pitchBend(a,b)
            return
        }
        val type=when {
            on -> 0
            off -> 1
            command==ShortMessage.CONTROL_CHANGE -> 2
            else -> return
        }
        val value = if(type==2 && a==11) midiInputProfile.expression(deviceName,sourceChannel,b) else b
        val event=PortableMidiEvent(0,type,a,if(off) 0 else value)
        for(i in destinations) {
            if(!project.midi(i)) continue
            dispatch(live,i,event)
            if(playing && captureTrack==i && (type!=2 || a==11)) {
                val at=nowTick()-captureStart
                if(at in 0 until project.length.toLong() && take.size<99900) {
                    if(on && take.none { it.type==0 && it.b>0 }) channel(playback,i).allSoundsOff()
                    take.add(event.copy(tick=at.toInt()))
                }
            }
        }
    }

    override fun close() {
        timer.shutdownNow()
        synchronized(this) {
            transmitter?.close(); input?.close()
            synth.close()
            playing=false
        }
    }
}
