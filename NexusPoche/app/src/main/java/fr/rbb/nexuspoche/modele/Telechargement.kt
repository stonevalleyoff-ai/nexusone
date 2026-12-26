package fr.rbb.nexuspoche.modele

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

class Annule : Exception("Téléchargement arrêté")

/** Le contenu reçu n'est pas celui attendu : recommencer la même tentative ne servirait à rien. */
class Refuse(message: String) : IOException(message)

/**
 * Télécharge un fichier dans un fichier provisoire, qui garde sa progression : coupure, arrêt ou appli fermée, on
 * reprend où on en était. Le fichier ne prend son vrai nom qu'une fois son empreinte vérifiée.
 */
class Telechargement(
    private val dossier: File,
    private val place: (File) -> Long = { it.usableSpace },
    private val attendre: (Long) -> Unit = { Thread.sleep(it) },
    private val adresse: (Distant) -> String = { it.adresse },
) {
    fun provisoire(m: Distant) = File(dossier, m.fichier + ".partiel")

    /** [surProgres] reçoit les octets déjà là ; [surVerification] la part vérifiée, de 0 à 100. */
    fun lancer(m: Distant, continuer: () -> Boolean, surProgres: (Long) -> Unit, surVerification: (Int) -> Unit) =
        lancer(m, m.taille, m.sha256, continuer, surProgres, surVerification)

    internal fun lancer(
        m: Distant, taille: Long, sha256: String,
        continuer: () -> Boolean, surProgres: (Long) -> Unit, surVerification: (Int) -> Unit,
    ) {
        val partiel = provisoire(m)
        partiel.parentFile?.mkdirs()
        if (partiel.length() > taille) partiel.delete()
        val manque = taille - partiel.length()
        if (place(dossier) < manque + RESERVE) {
            throw Refuse("Il manque de la place : il faut ${enGo(manque + RESERVE)} libres sur le téléphone.")
        }
        var echecs = 0
        while (partiel.length() < taille) {
            val avant = partiel.length()
            try {
                recevoir(adresse(m), partiel, taille, continuer, surProgres)
            } catch (e: Refuse) {
                throw e
            } catch (e: IOException) {
                // Le réseau du téléphone coupe souvent : on n'abandonne que si plus rien n'arrive.
                echecs = if (partiel.length() > avant) 1 else echecs + 1
                if (echecs >= ESSAIS) throw IOException("Connexion perdue. Ce qui est déjà téléchargé est gardé : touche « Reprendre ».", e)
                attendre(2_000L * echecs)
            }
            if (!continuer()) throw Annule()
        }
        if (empreinte(partiel, continuer, surVerification) != sha256) {
            partiel.delete()
            throw Refuse("Le fichier reçu est abîmé, il a été supprimé. Relance le téléchargement.")
        }
        if (!partiel.renameTo(m.dans(dossier))) throw IOException("Le fichier n'a pas pu être enregistré.")
    }

    private fun recevoir(adresse: String, partiel: File, taille: Long, continuer: () -> Boolean, surProgres: (Long) -> Unit) {
        val debut = partiel.length()
        val c = ouvrir(adresse, debut)
        try {
            when (val code = c.responseCode) {
                HttpURLConnection.HTTP_PARTIAL -> Unit
                HttpURLConnection.HTTP_OK -> if (debut > 0) partiel.delete()      // reprise refusée : depuis le début
                in 500..599, 429 -> throw IOException("Le serveur a répondu $code")
                else -> throw Refuse("Le fichier est introuvable (réponse $code du serveur).")
            }
            var recu = partiel.length()
            FileOutputStream(partiel, true).use { sortie ->
                c.inputStream.use { entree ->
                    val tampon = ByteArray(1 shl 16)
                    while (true) {
                        if (!continuer()) return
                        val n = entree.read(tampon)
                        if (n < 0) break
                        recu += n
                        if (recu > taille) throw Refuse("Le fichier reçu n'est pas celui attendu.").also { partiel.delete() }
                        sortie.write(tampon, 0, n)
                        surProgres(recu)
                    }
                }
            }
            if (recu < taille) throw IOException("Connexion coupée")
        } finally {
            c.disconnect()
        }
    }

    /** Suit les renvois à la main, pour garder la position de reprise jusqu'au serveur qui a le fichier. */
    private fun ouvrir(adresse: String, debut: Long): HttpURLConnection {
        var url = URL(adresse)
        repeat(6) {
            val c = url.openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 20_000
            c.readTimeout = 30_000
            c.setRequestProperty("User-Agent", "NexusPoche")
            c.setRequestProperty("Accept-Encoding", "identity")
            if (debut > 0) c.setRequestProperty("Range", "bytes=$debut-")
            if (c.responseCode !in setOf(301, 302, 303, 307, 308)) return c
            val suite = URL(url, c.getHeaderField("Location") ?: throw IOException("Renvoi sans adresse"))
            c.disconnect()
            if (url.protocol == "https" && suite.protocol != "https") throw Refuse("Le serveur renvoie vers une adresse non chiffrée.")
            url = suite
        }
        throw IOException("Trop de renvois")
    }

    private fun empreinte(f: File, continuer: () -> Boolean, sur: (Int) -> Unit): String {
        val h = MessageDigest.getInstance("SHA-256")
        val total = f.length().coerceAtLeast(1)
        var lu = 0L
        f.inputStream().use { entree ->
            val tampon = ByteArray(1 shl 20)
            while (true) {
                if (!continuer()) throw Annule()
                val n = entree.read(tampon)
                if (n < 0) break
                h.update(tampon, 0, n)
                lu += n
                sur((100 * lu / total).toInt())
            }
        }
        return h.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val ESSAIS = 6
        /** Place laissée au téléphone en plus du modèle. */
        const val RESERVE = 500_000_000L

        fun enGo(octets: Long) = "%.1f\u00a0Go".format(java.util.Locale.FRANCE, octets / 1e9)
        fun enMo(octets: Long) = "${octets / 1_000_000}\u00a0Mo"
    }
}
