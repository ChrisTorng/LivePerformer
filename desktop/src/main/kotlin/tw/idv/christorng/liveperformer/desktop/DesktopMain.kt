package tw.idv.christorng.liveperformer.desktop

import tw.idv.christorng.liveperformer.*
import java.awt.*
import java.awt.event.*
import java.io.File
import javax.sound.midi.ShortMessage
import javax.swing.*
import javax.swing.filechooser.FileNameExtensionFilter

fun main() = SwingUtilities.invokeLater {
    try { DesktopWindow().isVisible=true }
    catch(e:Exception) { JOptionPane.showMessageDialog(null,e.message,"LivePerformer 啟動失敗",JOptionPane.ERROR_MESSAGE) }
}

class DesktopWindow: JFrame("LivePerformer — Windows MIDI 預覽版") {
    private var project=DesktopProject.demo()
    private val engine=PreviewEngine(project)
    private val tracks=JList<String>()
    private val status=JLabel()
    private val detail=JLabel()
    private val roll=Roll()
    private val midi=JComboBox(engine.devices().toTypedArray())
    private var dirty=false
    private val refresh=Timer(80) {
        status.text=engine.status+"  |  "+project.bpm+" BPM  |  "+project.bars+" 小節"+(if(dirty) "  |  未另存" else "")
        roll.repaint()
    }
    init {
        defaultCloseOperation=DO_NOTHING_ON_CLOSE
        minimumSize=Dimension(800,480)
        setSize(1100,650)
        layout=BorderLayout()
        val top=JPanel(FlowLayout(FlowLayout.LEFT))
        fun action(label:String,run:()->Unit) {
            top.add(JButton(label).apply { addActionListener { guarded(run) } })
        }
        action("開啟 .lvp") { open() }
        action("另存 .lvp") { save() }
        action("播放") { engine.start(false) }
        action("錄一輪") { engine.start(true); dirty=true }
        action("停止") { engine.stop() }
        top.add(midi)
        action("連接 MIDI") { (midi.selectedItem as? javax.sound.midi.MidiDevice.Info)?.let(engine::connect) }
        action("清除音符") {
            val i=tracks.selectedIndex
            if(i>=0 && project.midi(i) && JOptionPane.showConfirmDialog(this,"清除本軌 MIDI？","確認",JOptionPane.YES_NO_OPTION)==JOptionPane.YES_OPTION) {
                engine.replaceEvents(i,emptyList()); dirty=true; roll.repaint()
            }
        }
        add(top,BorderLayout.NORTH)
        tracks.selectionMode=ListSelectionModel.SINGLE_SELECTION
        tracks.addListSelectionListener {
            if(tracks.selectedIndex>=0) { engine.select(tracks.selectedIndex); roll.repaint() }
        }
        val split=JSplitPane(JSplitPane.HORIZONTAL_SPLIT,JScrollPane(tracks),roll)
        split.dividerLocation=200
        add(split,BorderLayout.CENTER)
        val bottom=JPanel(BorderLayout())
        val keys=JPanel(GridLayout(1,12))
        for(n in 60..71) keys.add(JButton(listOf("C","C#","D","D#","E","F","F#","G","G#","A","A#","B")[n-60]).apply {
            addMouseListener(object:MouseAdapter() {
                override fun mousePressed(e:MouseEvent) { engine.accept(16,ShortMessage.NOTE_ON,n,100) }
                override fun mouseReleased(e:MouseEvent) { engine.accept(16,ShortMessage.NOTE_OFF,n,0) }
            })
        })
        bottom.add(keys,BorderLayout.NORTH)
        bottom.add(detail,BorderLayout.CENTER)
        bottom.add(status,BorderLayout.SOUTH)
        add(bottom,BorderLayout.SOUTH)
        addWindowListener(object:WindowAdapter() {
            override fun windowClosing(e:WindowEvent) {
                if(confirmDiscard()) { refresh.stop(); engine.close(); dispose() }
            }
        })
        refreshTracks()
        refresh.start()
    }
    private fun guarded(run:()->Unit) {
        try { run() } catch(e:Exception) { JOptionPane.showMessageDialog(this,e.message,"LivePerformer",JOptionPane.ERROR_MESSAGE) }
    }
    private fun confirmDiscard() = !dirty || JOptionPane.showConfirmDialog(this,"有未另存的錄製或編輯，確定放棄？","確認",JOptionPane.YES_NO_OPTION)==JOptionPane.YES_OPTION
    private fun chooser()=JFileChooser().apply { fileFilter=FileNameExtensionFilter("LivePerformer 專案","lvp") }
    private fun open() {
        if(!confirmDiscard()) return
        val c=chooser()
        if(c.showOpenDialog(this)!=JFileChooser.APPROVE_OPTION) return
        val p=DesktopProject.open(c.selectedFile)
        for(i in 0 until p.tracks.length()) if(p.midi(i)) p.events(i)
        engine.setProject(p); project=p; dirty=false; refreshTracks()
    }
    private fun save() {
        require(!engine.recording) { "請先完成錄製" }
        val c=chooser()
        if(c.showSaveDialog(this)!=JFileChooser.APPROVE_OPTION) return
        val f=c.selectedFile
        engine.saveCopy(if(f.extension.equals("lvp",true)) f else File(f.path+".lvp"))
        dirty=false
    }
    private fun refreshTracks() {
        tracks.setListData(Array(project.tracks.length()) { i ->
            val t=project.track(i)
            t.optString("name","樂器") + when {
                !project.midi(i) -> " [音訊未支援]"
                t.optString("fontId","gm")!="gm" -> " [音色替代]"
                else -> ""
            }
        })
        if(project.tracks.length()>0) tracks.selectedIndex=0
        detail.text="MIDI 預覽｜Java Sound 合成｜不支援音訊軌、專用 SoundFont、MPK 路由及 OneDrive；原始欄位保留。"
    }
    private inner class Roll:JPanel() {
        private val low=36
        private val high=84
        init {
            background=Color(30,32,36)
            toolTipText="停止後左鍵加入 1/4 拍音符；右鍵刪除音符。"
            addMouseListener(object:MouseAdapter() {
                override fun mousePressed(e:MouseEvent) = guarded {
                    val i=tracks.selectedIndex
                    if(engine.playing || i<0 || !project.midi(i)) return@guarded
                    val pitch=(high-e.y*(high-low+1)/height.coerceAtLeast(1)).coerceIn(low,high)
                    val raw=(e.x.toLong()*project.length/width.coerceAtLeast(1)).toInt()
                    val step=LoopMath.PPQ/4
                    val at=(raw/step*step).coerceIn(0,project.length-1)
                    val events=engine.snapshotEvents(i).toMutableList()
                    if(SwingUtilities.isRightMouseButton(e)) {
                        val start=events.indexOfLast { it.type==0 && it.b>0 && it.a==pitch && it.tick<=raw }
                        if(start>=0) {
                            val end=(start+1 until events.size).firstOrNull {
                                val n=events[it]; n.a==pitch && (n.type==1 || n.type==0 && n.b==0)
                            }
                            if(end!=null && raw<=events[end].tick) { events.removeAt(end); events.removeAt(start) }
                        }
                    } else if(SwingUtilities.isLeftMouseButton(e) && at<project.length-1) {
                        val end=(at+step).coerceAtMost(project.length-1)
                        // Avoid overlapping same-pitch notes in this basic editor.
                        var held=false
                        var overlap=false
                        for(n in events.sortedBy { it.tick }) if(n.a==pitch && n.type in 0..1) {
                            if(n.tick<=at) held=n.type==0 && n.b>0
                            if(n.tick in at until end && n.type==0 && n.b>0) overlap=true
                        }
                        if(!held && !overlap) {
                            events.add(PortableMidiEvent(at,0,pitch,100))
                            events.add(PortableMidiEvent(end,1,pitch,0))
                        }
                    }
                    engine.replaceEvents(i,events.sortedBy { it.tick }); dirty=true; repaint()
                }
            })
        }
        override fun paintComponent(g:Graphics) {
            super.paintComponent(g)
            val h=height.toDouble()/(high-low+1)
            for(n in low..high) {
                val y=((high-n)*h).toInt()
                g.color=if(n%12==0) Color(70,76,85) else Color(45,48,54)
                g.drawLine(0,y,width,y)
                if(n%12==0) { g.color=Color.LIGHT_GRAY; g.drawString("C"+(n/12-1),4,y+12) }
            }
            for(b in 0..project.bars*project.beats) {
                val x=b*width/(project.bars*project.beats)
                g.color=if(b%project.beats==0) Color(100,105,115) else Color(52,56,64)
                g.drawLine(x,0,x,height)
            }
            val i=tracks.selectedIndex
            if(i>=0 && project.midi(i)) {
                val held=mutableMapOf<Int,PortableMidiEvent>()
                fun note(on:PortableMidiEvent,end:Int) {
                    if(on.a !in low..high) return
                    val x=(on.tick.toLong()*width/project.length).toInt()
                    val w=((end-on.tick).toLong()*width/project.length).toInt().coerceAtLeast(2)
                    g.color=Color(97,170,221)
                    g.fillRect(x,((high-on.a)*h).toInt(),w,h.toInt().coerceAtLeast(2))
                }
                for(e in engine.snapshotEvents(i).sortedBy { it.tick }) {
                    if(e.type==0 && e.b>0) held.put(e.a,e)?.let { note(it,e.tick) }
                    else if(e.type==1 || e.type==0 && e.b==0) held.remove(e.a)?.let { note(it,e.tick) }
                }
                held.values.forEach { note(it,project.length) }
            }
            g.color=Color.WHITE
            val x=engine.tick.toLong()*width/project.length
            g.drawLine(x.toInt(),0,x.toInt(),height)
        }
    }
}
