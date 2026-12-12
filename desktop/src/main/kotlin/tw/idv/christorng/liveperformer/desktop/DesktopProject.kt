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
    val bpm = root.optInt("bpm",120)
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
    fun saveCopy(file: File) {
        require(file.extension.equals("lvp",true))
        require(source?.canonicalFile != file.canonicalFile)
        require(!file.exists()) { "請選擇尚不存在的新檔名" }
        val temp = Files.createTempFile(file.absoluteFile.parentFile.toPath(),".lvp-",".tmp")
        val content=OneDriveProjects.ensureIdentity(root.toString())
        root.put("projectId",OneDriveProjects.projectId(content))
        try {
            Files.writeString(temp,content)
            Files.move(temp,file.toPath())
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
