package tw.idv.christorng.liveperformer
import org.junit.Test
import org.junit.Assert.*
class OneDriveProjectsTest {
    @Test fun revisionsKeepIdentityAndDoNotOverwrite() {
        val a=OneDriveProjects.ensureIdentity("""{"format":"liveperformer.v1","type":"project","tracks":[]}""")
        val id=OneDriveProjects.projectId(a)
        val b=OneDriveProjects.ensureIdentity("""{"format":"liveperformer.v1","type":"project","tracks":[],"bpm":130}""",id)
        assertEquals(id,OneDriveProjects.projectId(b))
        assertNotEquals(OneDriveProjects.revisionName("song",a),OneDriveProjects.revisionName("song",b))
        assertEquals(OneDriveProjects.revisionName("song",a),OneDriveProjects.revisionName("song",a))
        assertTrue(OneDriveProjects.revisionName("../song",a).endsWith(".lvp"))
    }
}
