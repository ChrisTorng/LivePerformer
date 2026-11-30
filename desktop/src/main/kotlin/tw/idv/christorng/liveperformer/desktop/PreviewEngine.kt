package tw.idv.christorng.liveperformer.desktop

import tw.idv.christorng.liveperformer.*
import javax.sound.midi.*
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Desktop validation backend, not the final native low-latency audio implementation. */
class PreviewEngine(initial: DesktopProject): AutoCloseable {
    private val live = MidiSystem.getSynthesizer()
    private val playback = MidiSystem.getSynthesizer()
    private val timer = Executors.newSingleThreadScheduledExecutor()
    private var input: MidiDevice? = null
    private var transmitter: Transmitter? = null
    private var project = initial
    private var selected = 0
    private var clips = readClips(initial)
    private var epoch = 0L
    private var previous = -1L
    private var captureTrack: Int? = null
    private var take = mutableListOf<PortableMidiEvent>()
    private val owners = mutableMapOf<Pair<Int,Int>,Int>()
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
            live.open()
            playback.open()
            configure()
            timer.scheduleAtFixedRate({
                try { advance() } catch (e: Exception) {
                    synchronized(this) { stop(); status = "播放失敗：" + e.message }
                }
            },0,4,TimeUnit.MILLISECONDS)
        } catch (e: Exception) { close(); throw e }
    }
    private fun channel(synth: Synthesizer, i: Int): MidiChannel = synth.channels[project.track(i).getInt("channel")]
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
    private fun silence(s: Synthesizer) {
        s.channels.filterNotNull().forEach { it.controlChange(64,0); it.allSoundsOff(); it.controlChange(11,127) }
    }
    @Synchronized fun setProject(p: DesktopProject) {
        stop()
        silence(live); owners.clear()
        val loaded=readClips(p)
        project=p; clips=loaded; selected=0
        configure()
    }
    @Synchronized fun select(i: Int) {
        require(i in 0 until project.tracks.length())
        // Releases remain addressed to the track which received the original NoteOn.
        selected=i
    }
    @Synchronized fun snapshotEvents(i: Int): List<PortableMidiEvent> = clips[i].toList()
    @Synchronized fun replaceEvents(i: Int, events: List<PortableMidiEvent>) {
        require(!playing)
        project.replace(i,events)
        clips[i]=events.sortedBy { it.tick }
    }
    @Synchronized fun saveCopy(file: java.io.File) { project.saveCopy(file) }
    private fun nowTick(): Long =
        ((System.nanoTime()-epoch).coerceAtLeast(0)* (project.bpm / 60e9) * LoopMath.PPQ).toLong()
    @Synchronized fun start(record: Boolean) {
        if(playing) stop()
        if(record) require(selected in 0 until project.tracks.length() && project.midi(selected)) { "請選擇 MIDI 音軌" }
        take.clear(); captureTrack=if(record) selected else null
        previous=-1; tick=0; epoch=System.nanoTime()
        recording=record; playing=true; status=if(record) "錄製一輪" else "循環播放"
        advance()
    }
    @Synchronized fun stop() {
        playing=false; recording=false; captureTrack=null; take.clear()
        if(playback.isOpen) silence(playback)
        tick=0; status="停止"
    }
    private fun dispatch(s: Synthesizer,i: Int,e: PortableMidiEvent) {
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
        val cap=captureTrack
        var replaced: Int? = null
        if(cap!=null && at>=project.length) {
            // Old clip remains unchanged when no note was played.
            if(take.any { it.type==0 && it.b>0 }) {
                val clip=PortableLoop.closeTake(take,project.length)
                project.replace(cap,clip)
                clips[cap]=clip
                replaced=cap
            }
            captureTrack=null; recording=false; status="錄製完成，循環播放"
        }
        for(i in 0 until project.tracks.length()) {
            if(!project.midi(i) || !audible(i) || i==captureTrack && take.any { it.type==0 && it.b>0 }) continue
            val from=if(i==replaced) maxOf(previous,project.length.toLong()-1) else previous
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
                    if(message is ShortMessage) accept(message.channel,message.command,message.data1,message.data2)
                }
                override fun close() {}
            }
            input=device; transmitter=tx
            status="MIDI: "+info.name
        } catch(e:Exception) { device.close(); throw e }
    }
    @Synchronized fun accept(sourceChannel: Int, command: Int, a: Int, b: Int) {
        if(selected !in 0 until project.tracks.length()) return
        val key=sourceChannel to a
        val on=command==ShortMessage.NOTE_ON && b>0
        val off=command==ShortMessage.NOTE_OFF || command==ShortMessage.NOTE_ON && b==0
        val i=when {
            on -> {
                if(!project.midi(selected)) return
                owners.remove(key)?.let { channel(live,it).noteOff(a) }
                owners[key]=selected; selected
            }
            off -> owners.remove(key) ?: return
            else -> selected
        }
        if(!project.midi(i)) return
        val type=when {
            on -> 0
            off -> 1
            command==ShortMessage.CONTROL_CHANGE -> 2
            else -> return
        }
        val event=PortableMidiEvent(0,type,a,if(off) 0 else b)
        dispatch(live,i,event)
        if(playing && captureTrack==i && (type!=2 || a==11)) {
            val at=nowTick()
            if(at<project.length && take.size<99900) {
                if(on && take.none { it.type==0 && it.b>0 }) channel(playback,i).allSoundsOff()
                take.add(event.copy(tick=at.toInt()))
            }
        }
    }
    override fun close() {
        timer.shutdownNow()
        synchronized(this) {
            transmitter?.close(); input?.close()
            if(live.isOpen) { silence(live); live.close() }
            if(playback.isOpen) { silence(playback); playback.close() }
            playing=false
        }
    }
}
