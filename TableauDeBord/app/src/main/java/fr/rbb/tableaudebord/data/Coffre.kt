package fr.rbb.tableaudebord.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Petits secrets de l'appli (jetons des tâches planifiées de Claude), chiffrés par une clé
 * du coffre matériel Android. Ils ne quittent jamais le téléphone.
 */
class Coffre(context: Context) {

    private val prefs = context.getSharedPreferences("tdb_coffre", Context.MODE_PRIVATE)

    fun lire(nom: String): String? = prefs.getString(nom, null)?.let { stocke ->
        runCatching {
            val brut = Base64.decode(stocke, Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, cle(), GCMParameterSpec(128, brut.copyOfRange(0, 12)))
            String(c.doFinal(brut.copyOfRange(12, brut.size)), Charsets.UTF_8)
        }.getOrNull()
    }

    fun ecrire(nom: String, valeur: String?) {
        if (valeur.isNullOrBlank()) {
            prefs.edit().remove(nom).apply()
            return
        }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, cle())
        val tout = c.iv + c.doFinal(valeur.trim().toByteArray(Charsets.UTF_8))
        prefs.edit().putString(nom, Base64.encodeToString(tout, Base64.NO_WRAP)).apply()
    }

    @Synchronized
    private fun cle(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    private companion object {
        const val ALIAS = "tdb_coffre"
    }
}
