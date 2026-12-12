package tw.idv.christorng.liveperformer.desktop

import org.json.JSONObject
import org.json.JSONArray
import tw.idv.christorng.liveperformer.*
import java.io.File
import java.nio.file.Files

/** Preserve all v1 fields (including audio payloads, mapping rules and template provenance).
 * The v1 codec never writes a v2 file or overwrites its input file.
 */
class DesktopProject(private val root: JSONObject, val source: File?) {
    val bpm get() = root.optInt("bpm",120)
    val bars = root.optInt("bars",2)
    val beats = root.optInt("beatsPerBar",4)
    val unit = root.optInt("beatUnit",4)
    val length = LoopMath.loopTicks(bars,beats,unit)
    val tracks = root.getJSONArray("tracks")
    init {
        require(root.optString("format") == "liveperformer.v1" && root.optString("type") == "project") { "只支援 v1 專案" }
        require(bpm in 40..240 && bars in 1..8 && (beats to unit) in setOf(2 to 4,3 to 4,4 to 4,6 to 8))
        require(tracks.length() <= 24)
        require((0 until tracks.length()).map { tracks.getJSONObject(it).getInt("id") }.distinct().size == tracks.length())
        require((0 until tracks.length()).map { tracks.getJSONObject(it).getInt("channel") }.distinct().size == tracks.length())
        for (i in 0 until tracks.length()) require(track(i).getInt("channel") in -8..15)
    }
    fun selectedIndex():Int {
        val id=root.optInt("selectedId",-1)
        return (0 until tracks.length()).firstOrNull { track(it).getInt("id")==id } ?: if(tracks.length()>0) 0 else -1
    }
    fun inputIndices():Set<Int> {
        val stored=root.optJSONArray("inputTargetIds")
        if(stored==null) return setOf(selectedIndex()).filter { it>=0 && midi(it) }.toSet()
        val ids=(0 until stored.length()).map { stored.optInt(it,-1) }.toSet()
        return (0 until tracks.length()).filter { midi(it) && track(it).getInt("id") in ids }.toSet()
    }
    fun setTempo(value:Int) { require(value in 40..240); root.put("bpm",value) }
    fun setTargets(indices:Set<Int>) { root.put("inputTargetIds",JSONArray(indices.map { track(it).getInt("id") })) }
    fun setSelected(i:Int) {
        if(i in 0 until tracks.length()) {
            val id=track(i).getInt("id")
            root.put("selectedId",id).put("inputTargetIds",JSONArray(listOf(id)))
        }
    }
    fun addInstrument(program:Int,drums:Boolean):Int {
        require(program in 0..127)
        val used=(0 until tracks.length()).map { track(it).getInt("channel") }.toSet()
        val channel=if(drums) 9 else (0..15).firstOrNull { it!=9 && it !in used } ?: error("MIDI 音軌已滿")
        require(channel !in used) { "已有鼓組音軌" }
        val id=maxOf(root.optInt("nextId",1),(0 until tracks.length()).maxOfOrNull { track(it).getInt("id")+1 } ?: 1)
        val index=tracks.length()
        tracks.put(JSONObject().put("id",id).put("channel",channel).put("name",if(drums)"鼓組" else GmPrograms.names[program])
            .put("program",program).put("bank",if(drums)128 else 0).put("fontId","gm").put("volume",100).put("events",JSONArray()))
        root.put("nextId",id+1)
        return index
    }
    fun removeTrack(i:Int) {
        val id=track(i).getInt("id")
        tracks.remove(i)
        root.optJSONArray("midiRoutes")?.let { routes ->
            for(j in routes.length()-1 downTo 0) if(routes.optJSONObject(j)?.optInt("trackId")==id) routes.remove(j)
        }
    }
    fun track(i: Int) = tracks.getJSONObject(i)
    fun midi(i: Int) = track(i).getInt("channel") >= 0
    fun events(i: Int): List<PortableMidiEvent> {
        val a = track(i).optJSONArray("events") ?: return emptyList()
        require(a.length() <= 100000)
        return (0 until a.length()).map { j ->
            val e = a.getJSONArray(j)
            PortableMidiEvent(e.getInt(0),e.getInt(1),e.getInt(2),e.getInt(3)).also {
                require(it.tick < length)
            }
        }
    }
    fun replace(i: Int, events: List<PortableMidiEvent>) {
        require(midi(i) && events.size <= 100000 && events.all { it.tick < length })
        track(i).put("events",JSONArray(events.map { listOf(it.tick,it.type,it.a,it.b) }))
    }
    fun saveUpdate(file:File,expectedDigest:String):String {
        require(file.extension.equals("lvp",true) && file.isFile)
        check(CloudProjects.digest(file.readBytes())==expectedDigest) { "檔案已在外部變更，請另存新檔" }
        val content=CloudProjects.ensureIdentity(root.toString())
        val temp=Files.createTempFile(file.absoluteFile.parentFile.toPath(),".lvp-",".tmp")
        try {
            Files.writeString(temp,content)
            check(CloudProjects.digest(file.readBytes())==expectedDigest) { "檔案已在外部變更，請另存新檔" }
            Files.move(temp,file.toPath(),java.nio.file.StandardCopyOption.ATOMIC_MOVE,java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            root.put("projectId",CloudProjects.projectId(content))
            return CloudProjects.digest(content.toByteArray(Charsets.UTF_8))
        } finally { Files.deleteIfExists(temp) }
    }
    fun saveCopy(file: File) {
        require(file.extension.equals("lvp",true))
        require(source?.canonicalFile != file.canonicalFile)
        require(!file.exists()) { "請選擇尚不存在的新檔名" }
        val temp = Files.createTempFile(file.absoluteFile.parentFile.toPath(),".lvp-",".tmp")
        val content=CloudProjects.ensureIdentity(root.toString(),java.util.UUID.randomUUID().toString())
        try {
            Files.writeString(temp,content)
            Files.move(temp,file.toPath())
            root.put("projectId",CloudProjects.projectId(content))
        } finally { Files.deleteIfExists(temp) }
    }
    companion object {
        fun open(file: File) = DesktopProject(JSONObject(file.readText()),file)
        fun demo(): DesktopProject {
            val tracks = JSONArray()
            for ((i,name) in listOf("Bass","Drums","Piano","Strings").withIndex()) {
                tracks.put(JSONObject().put("id",i+1).put("name",name).put("channel",listOf(0,9,1,2)[i])
                    .put("program",listOf(33,0,0,48)[i]).put("bank",if(i==1)128 else 0)
                    .put("fontId","gm").put("volume",100).put("events",JSONArray()))
            }
            return DesktopProject(JSONObject().put("format","liveperformer.v1").put("type","project")
                .put("bpm",120).put("bars",4).put("beatsPerBar",4).put("beatUnit",4).put("tracks",tracks),null)
        }
    }
}
