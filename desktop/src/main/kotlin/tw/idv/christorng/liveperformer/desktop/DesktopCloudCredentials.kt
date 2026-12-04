package tw.idv.christorng.liveperformer.desktop

import tw.idv.christorng.liveperformer.CloudProjects
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Base64
import java.util.concurrent.TimeUnit

/** Windows DPAPI CurrentUser protection. Credentials are never passed on the command line. */
class DesktopCloudCredentials(private val file:File):CloudProjects.CredentialStore {
    private fun protect(data:ByteArray,encrypt:Boolean):ByteArray {
        val operation=if(encrypt)"Protect" else "Unprotect"
        val script="Add-Type -AssemblyName System.Security; "+
            "\$b=[Convert]::FromBase64String([Console]::In.ReadToEnd().Trim()); "+
            "\$x=[Security.Cryptography.ProtectedData]::$operation(\$b,\$null,[Security.Cryptography.DataProtectionScope]::CurrentUser); "+
            "[Console]::Write([Convert]::ToBase64String(\$x))"
        val exe=File(System.getenv("SystemRoot")?:"C:\\Windows","System32\\WindowsPowerShell\\v1.0\\powershell.exe")
        val process=ProcessBuilder(exe.absolutePath,"-NoLogo","-NoProfile","-NonInteractive","-Command",script).redirectErrorStream(true).start()
        process.outputStream.use{it.write(Base64.getEncoder().encode(data))}
        if(!process.waitFor(20,TimeUnit.SECONDS)){process.destroyForcibly();error("Windows DPAPI 逾時")}
        val output=process.inputStream.bufferedReader().readText().trim()
        check(process.exitValue()==0){"Windows DPAPI 無法處理裝置授權"}
        return Base64.getDecoder().decode(output)
    }
    override fun read():String?=if(file.isFile)protect(file.readBytes(),false).toString(Charsets.UTF_8) else null
    override fun write(value:String?) {
        if(value==null){check(!file.exists()||file.delete());return}
        val parent=file.absoluteFile.parentFile;check(parent.isDirectory||parent.mkdirs())
        val tmp=File.createTempFile(".auth-",".tmp",parent)
        try{tmp.writeBytes(protect(value.toByteArray(Charsets.UTF_8),true));Files.move(tmp.toPath(),file.toPath(),StandardCopyOption.REPLACE_EXISTING)}
        finally{tmp.delete()}
    }
}
