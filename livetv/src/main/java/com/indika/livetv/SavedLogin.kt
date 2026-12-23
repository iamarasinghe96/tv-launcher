package com.indika.livetv

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The remembered sign-in. It's locked with a key that Android keeps in the TV's own
 * key store, so the saved file is useless anywhere else.
 */
class SavedLogin(c: Context) {
    class Login(val mobile: String, val password: String)

    private val prefs = c.getSharedPreferences("login", Context.MODE_PRIVATE)

    fun load(): Login? {
        val saved = prefs.getString("data", null) ?: return null
        return try {
            val bytes = Base64.decode(saved, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(MODE)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV))
            val o = JSONObject(String(cipher.doFinal(bytes, IV, bytes.size - IV), Charsets.UTF_8))
            Login(o.getString("mobile"), o.getString("password"))
        } catch (e: Exception) {
            Log.w("LiveTv", "saved sign-in unreadable", e)
            clear()
            null
        }
    }

    fun save(login: Login) {
        try {
            val cipher = Cipher.getInstance(MODE)
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val text = JSONObject().put("mobile", login.mobile).put("password", login.password).toString()
            val out = cipher.iv + cipher.doFinal(text.toByteArray(Charsets.UTF_8))
            prefs.edit().putString("data", Base64.encodeToString(out, Base64.NO_WRAP)).apply()
        } catch (e: Exception) {
            Log.w("LiveTv", "couldn't save the sign-in", e)
        }
    }

    fun clear() = prefs.edit().remove("data").apply()

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            .apply { init(spec) }.generateKey()
    }

    private companion object {
        const val ALIAS = "livetv-login"
        const val MODE = "AES/GCM/NoPadding"
        const val IV = 12
    }
}
