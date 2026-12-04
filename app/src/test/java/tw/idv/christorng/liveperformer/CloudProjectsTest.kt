package tw.idv.christorng.liveperformer
import org.junit.Test
import org.junit.Assert.*
import org.json.JSONObject
class CloudProjectsTest {
    @Test fun identityAndAssetRoundTrip() {
        val doc=CloudProjects.ensureIdentity("""{"format":"liveperformer.v1","type":"project","tracks":[{"pcm":"AQIDBA=="},{"events":[[0,0,60,100]]}]}""")
        val id=CloudProjects.projectId(doc)
        assertEquals(id,CloudProjects.projectId(CloudProjects.ensureIdentity(doc)))
        val assets=mutableMapOf<String,ByteArray>()
        val manifest=CloudProjects.pack(doc){hash,bytes->assets[hash]=bytes}
        assertEquals(1,assets.size)
        val track=JSONObject(manifest).getJSONArray("tracks").getJSONObject(0)
        assertFalse(track.has("pcm"))
        assertEquals(assets.keys.first(),track.getString("pcmAsset"))
        val restored=JSONObject(CloudProjects.unpack(manifest){assets.getValue(it)})
        assertEquals("AQIDBA==",restored.getJSONArray("tracks").getJSONObject(0).getString("pcm"))
        assertEquals(id,restored.getString("projectId"))
        assertTrue(runCatching{CloudProjects.unpack(manifest){byteArrayOf(0)}}.isFailure)
    }
    @Test fun onlyHttpsRootEndpoints() {
        assertEquals("https://example.workers.dev",CloudProjects.endpoint("https://example.workers.dev/"))
        for(url in listOf("http://example.com","https://a@b.com","https://example.com/path","https://example.com?x=1"))
            assertTrue(runCatching{CloudProjects.endpoint(url)}.isFailure)
    }
}
