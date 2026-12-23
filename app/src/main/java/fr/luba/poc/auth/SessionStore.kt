package fr.luba.poc.auth
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import fr.luba.poc.commitNow
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
/** [key]: Android Keystore AES key; replaced only by JVM tests (no Keystore under Robolectric). */
class SessionStore internal constructor(context:Context, preferencesName:String, private val key:()->SecretKey) {
    constructor(context:Context, preferencesName:String="mammotion_secure_session"):this(context,preferencesName,::keystoreKey)
    private val prefs=context.getSharedPreferences(preferencesName,Context.MODE_PRIVATE)
    fun save(value: String) {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val encoded = Base64.encodeToString(c.iv + c.doFinal(value.toByteArray()), Base64.NO_WRAP)
        check(prefs.commitNow { putString("session", encoded) })
    }
    /**
     * Only data that can never be read again is erased (changed key, tampered or truncated value): a Keystore that is
     * unavailable for now (locked, busy, provider error) keeps the session for the next read (audit of 2026-11-05, item 10).
     */
    fun read():String? {
        val stored=prefs.getString("session",null) ?: return null
        val secret=try { key() } catch(_:GeneralSecurityException) { return null } catch(_:ProviderException) { return null }
        return try { decrypt(stored,secret) }
        catch(_:AEADBadTagException) { clear(); null }
        catch(_:KeyPermanentlyInvalidatedException) { clear(); null }
        catch(_:IllegalArgumentException) { clear(); null }
        catch(_:GeneralSecurityException) { null }
        catch(_:ProviderException) { null }
    }
    private fun decrypt(stored: String, secret: SecretKey): String {
        val b = Base64.decode(stored, Base64.DEFAULT)
        require(b.size > 12) { "session too short" }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, secret, GCMParameterSpec(128, b.copyOfRange(0, 12)))
        return String(c.doFinal(b.copyOfRange(12, b.size)))
    }
    // Synchronous: the secret is gone when "forget account" returns. A failure leaves an unreadable session, cleared again at the next read.
    fun clear(){prefs.commitNow { clear() }}
}
private fun keystoreKey():SecretKey {
    val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
    return (ks.getKey("mammotion-session",null) as? SecretKey) ?: KeyGenerator.getInstance("AES","AndroidKeyStore").apply {
        init(
            KeyGenParameterSpec.Builder("mammotion-session", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes("GCM")
                .setEncryptionPaddings("NoPadding")
                .build(),
        )
    }.generateKey()
}
