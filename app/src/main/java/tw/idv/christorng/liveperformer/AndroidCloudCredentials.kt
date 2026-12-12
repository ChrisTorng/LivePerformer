package tw.idv.christorng.liveperformer

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONObject

/** Device credential encrypted with an app-specific, non-exportable Android Keystore key. */
class AndroidCloudCredentials(context:Context):CloudProjects.CredentialStore {
    private val prefs=context.applicationContext.getSharedPreferences("cloud-sync-credentials",Context.MODE_PRIVATE)
    private val alias="LivePerformer.CloudSync"
    private fun key():SecretKey {
        val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        (ks.getKey(alias,null) as? SecretKey)?.let{return it}
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }
    override fun read():String? {
        val saved=prefs.getString("encrypted",null)?:return null
        val j=JSONObject(saved);val decoder=Base64.getDecoder()
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,decoder.decode(j.getString("iv"))))
        return cipher.doFinal(decoder.decode(j.getString("data"))).toString(Charsets.UTF_8)
    }
    override fun write(value:String?) {
        if(value==null){check(prefs.edit().remove("encrypted").commit());return}
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key())
        val encoder=Base64.getEncoder()
        val data=JSONObject().put("iv",encoder.encodeToString(cipher.iv)).put("data",encoder.encodeToString(cipher.doFinal(value.toByteArray(Charsets.UTF_8))))
        check(prefs.edit().putString("encrypted",data.toString()).commit())
    }
}
