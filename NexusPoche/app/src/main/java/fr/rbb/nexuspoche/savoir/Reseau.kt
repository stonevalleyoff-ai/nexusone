package fr.rbb.nexuspoche.savoir

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException

/** Une recherche qui n'a pas abouti, avec de quoi l'expliquer à la personne. */
class SansReponse(message: String) : IOException(message)

/** Pose une question à un service. [corps] : ce qu'on lui envoie ; sans lui, c'est une simple lecture. */
fun interface Reseau {
    fun demander(adresse: String, corps: String?, entetes: Map<String, String>): String

    /** Abandonne la demande en cours. */
    fun annuler() {}
}

/** Le vrai réseau : en HTTPS, sans cookie, sans rien dire de la personne, et jamais plus de [MAX] octets. */
object ParInternet : Reseau {
    private const val MAX = 3_000_000
    private const val NOM = "AppliAndroid/1.0"
    @Volatile private var enCours: HttpURLConnection? = null

    override fun annuler() { enCours?.disconnect() }

    override fun demander(adresse: String, corps: String?, entetes: Map<String, String>): String {
        val url = URL(adresse)
        require(url.protocol == "https") { "adresse refusée" }
        val c = url.openConnection() as HttpURLConnection
        enCours = c
        try {
            c.connectTimeout = 8_000
            c.readTimeout = 12_000
            c.instanceFollowRedirects = false        // ces services ne renvoient jamais ailleurs
            c.setRequestProperty("User-Agent", NOM)
            entetes.forEach(c::setRequestProperty)
            if (corps != null) {
                c.requestMethod = "POST"
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                c.outputStream.use { it.write(corps.encodeToByteArray()) }
            }
            when (val code = c.responseCode) {
                200 -> Unit
                429, 503 -> {
                    val minutes = ((c.getHeaderField("Retry-After")?.toIntOrNull() ?: 60).coerceIn(1, 3600) + 59) / 60
                    throw SansReponse("${url.host} reçoit trop de demandes en ce moment. Réessaie dans ${if (minutes == 1) "une minute" else "$minutes minutes"}.")
                }
                else -> throw SansReponse("${url.host} a refusé la recherche (erreur $code).")
            }
            val sortie = ByteArrayOutputStream()
            c.inputStream.use { entree ->
                val tampon = ByteArray(16_384)
                while (true) {
                    val n = entree.read(tampon)
                    if (n < 0) break
                    sortie.write(tampon, 0, n)
                    if (sortie.size() > MAX) throw SansReponse("La page est trop longue.")
                }
            }
            return sortie.toByteArray().decodeToString()
        } catch (e: UnknownHostException) {
            throw SansReponse("Pas de connexion à Internet.")
        } catch (e: SocketTimeoutException) {
            throw SansReponse("${url.host} ne répond pas.")
        } finally {
            enCours = null
            c.disconnect()
        }
    }
}
