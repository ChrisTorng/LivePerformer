package tw.idv.christorng.liveperformer.desktop

import java.io.File

/** Keep user data independent of the executable distribution and working directory. */
object DesktopStorage {
    val root: File by lazy {
        val base=System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }?.let(::File)
            ?: File(System.getProperty("user.home"),"AppData/Local")
        File(base,"LivePerformer")
    }
    val projects get() = File(root,"Projects")
    val soundFonts get() = File(root,"SoundFonts")
    val takes get() = File(root,"Takes")
    fun ensure() {
        for (folder in listOf(projects,soundFonts,takes)) {
            require(folder.isDirectory || folder.mkdirs()) { "Cannot create ${folder.absolutePath}" }
        }
    }
}
