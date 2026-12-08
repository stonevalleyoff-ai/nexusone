package fr.rbb.tableaudebord.nexus

import android.content.Context
import android.util.Base64
import fr.rbb.tableaudebord.data.Coffre
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.ByteArrayInputStream
import java.io.IOException
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

class NonAppaire : IOException("Ce téléphone n'est plus appairé à NEXUS : l'appairer de nouveau.")
class ErreurNexus(message: String) : IOException(message)

/**
 * Le lien avec NEXUS, le PC de la maison (pas de cloud) : adresse, certificat de l'autorité de la
 * maison (le seul auquel l'appli fait confiance pour lui), clé d'appareil (chiffrée dans le coffre).
 *
 * Appairage, comme pour l'appli web de NEXUS : sur le PC, `nexus serveur appairer` affiche un code
 * et l'empreinte de l'autorité. L'appli télécharge le certificat de l'autorité, montre son empreinte
 * (la personne la compare à celle du PC), puis échange le code contre une clé d'appareil.
 */
class ClientNexus(context: Context, private val coffre: Coffre) {

    private val prefs = context.getSharedPreferences("tdb_nexus", Context.MODE_PRIVATE)
    private val json = "application/json".toMediaType()

    val adresse: String? get() = prefs.getString("adresse", null)
    private val autorite: ByteArray?
        get() = prefs.getString("autorite", null)?.let { Base64.decode(it, Base64.NO_WRAP) }
    val appaire: Boolean get() = adresse != null && autorite != null && coffre.lire(CLE) != null
    val empreinte: String? get() = autorite?.let { Nexus.empreinte(it) }

    // ---------- appairage ----------

    /**
     * Première étape : le certificat de l'autorité de la maison, téléchargé sans le connaître encore.
     * C'est la personne qui le valide, en comparant son empreinte à celle affichée sur le PC.
     */
    suspend fun autoriteDe(adresse: String): ByteArray = withContext(Dispatchers.IO) {
        val (fabrique, aveugle) = confianceAveugle()
        val client = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS)
            .sslSocketFactory(fabrique, aveugle)
            .hostnameVerifier { _, _ -> true }
            .build()
        client.newCall(Request.Builder().url("$adresse/autorite.crt").build()).execute().use { r ->
            if (!r.isSuccessful) throw ErreurNexus("NEXUS ne donne pas son certificat (${r.code}) : est-il lancé en mode réseau ?")
            val octets = r.body?.bytes() ?: throw ErreurNexus("Certificat vide")
            val texte = String(octets, Charsets.US_ASCII)
            val der = if ("BEGIN CERTIFICATE" in texte) Nexus.derDepuisPem(texte) else octets
            der ?: throw ErreurNexus("Certificat illisible")
            certificat(der)            // vérifie que c'est bien un certificat X.509
            der
        }
    }

    /** Deuxième étape, après validation de l'empreinte : le code à usage unique contre une clé d'appareil. */
    suspend fun appairer(adresse: String, autorite: ByteArray, code: String, nom: String) = withContext(Dispatchers.IO) {
        val client = construire(autorite)
        val corps = JsonNexus.encodeToString(DemandeAppairage(code.trim(), nom.take(40)))
        val requete = Request.Builder().url("$adresse/api/appairage")
            .header("X-Nexus", "1")
            .post(corps.toRequestBody(json)).build()
        client.newCall(requete).execute().use { r ->
            if (!r.isSuccessful) throw ErreurNexus(erreurDe(r) ?: "Appairage refusé (${r.code})")
            val cle = r.headers("Set-Cookie").firstNotNullOfOrNull { Nexus.cleDansCookie(it) }
                ?: throw ErreurNexus("NEXUS n'a pas donné de clé d'appareil")
            prefs.edit()
                .putString("adresse", adresse)
                .putString("autorite", Base64.encodeToString(autorite, Base64.NO_WRAP))
                .apply()
            coffre.ecrire(CLE, cle)
        }
    }

    fun oublier() {
        coffre.ecrire(CLE, null)
        prefs.edit().clear().apply()
    }

    // ---------- l'API ----------

    suspend fun maison(): EtatMaison = appel("GET", "/api/maison")

    suspend fun commander(entite: String, action: String, valeur: Double? = null): String =
        appel<Message>("POST", "/api/maison/commande", JsonNexus.encodeToString(DemandeCommande(entite, action, valeur))).message

    suspend fun autoriser(entite: String, autorise: Boolean): String =
        appel<Message>("POST", "/api/maison/autoriser", JsonNexus.encodeToString(DemandeAutorisation(entite, autorise))).message

    /** Répondre à une proposition de NEXUS : Oui (valider) ou Non (refuser). */
    suspend fun repondre(id: Int, oui: Boolean): String =
        appel<Retour>("POST", "/api/activite/$id/${if (oui) "valider" else "refuser"}", "{}").message

    private suspend inline fun <reified T> appel(methode: String, chemin: String, corps: String? = null): T =
        withContext(Dispatchers.IO) {
            val base = adresse ?: throw NonAppaire()
            val cle = coffre.lire(CLE) ?: throw NonAppaire()
            val client = construire(autorite ?: throw NonAppaire())
            val requete = Request.Builder().url(base + chemin)
                .header("Cookie", "${Nexus.COOKIE}=$cle")
                .apply {
                    if (methode != "GET") {
                        header("X-Nexus", "1")           // NEXUS refuse un changement sans cet en-tête
                        method(methode, (corps ?: "{}").toRequestBody(json))
                    }
                }.build()
            client.newCall(requete).execute().use { r ->
                if (r.code == 401) throw NonAppaire()
                val texte = r.body?.string().orEmpty()
                if (!r.isSuccessful) {
                    val message = runCatching { JsonNexus.decodeFromString<Erreur>(texte).erreur }.getOrNull()
                    throw ErreurNexus(message?.takeIf { it.isNotBlank() } ?: "NEXUS a répondu ${r.code}")
                }
                JsonNexus.decodeFromString<T>(texte)
            }
        }

    // ---------- TLS : seule l'autorité de la maison est crue pour parler à NEXUS ----------

    private fun construire(autorite: ByteArray): OkHttpClient {
        val magasin = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setCertificateEntry("nexus-maison", certificat(autorite))
        }
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(magasin) }
        val tm = tmf.trustManagers.filterIsInstance<X509TrustManager>().first()
        val ssl = SSLContext.getInstance("TLS").apply { init(null, arrayOf(tm), null) }
        return OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .sslSocketFactory(ssl.socketFactory, tm)
            .build()
    }

    private fun certificat(der: ByteArray): X509Certificate =
        CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(der)) as X509Certificate

    /**
     * Seulement pour UN appel : télécharger le certificat de l'autorité de la maison avant de le connaître.
     * Rien de ce qui arrive par ce canal n'est cru tel quel : l'empreinte est montrée à la personne, qui la
     * compare à celle du PC (`nexus serveur appairer`) avant que l'appli l'adopte. Ensuite, seule l'autorité
     * de la maison est crue (voir construire()). C'est le même principe que l'appli web de NEXUS.
     */
    @android.annotation.SuppressLint("CustomX509TrustManager", "TrustAllX509TrustManager")
    private fun confianceAveugle(): Pair<javax.net.ssl.SSLSocketFactory, X509TrustManager> {
        val tm = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val ssl = SSLContext.getInstance("TLS").apply { init(null, arrayOf(tm), null) }
        return ssl.socketFactory to tm
    }

    private fun erreurDe(r: Response): String? =
        runCatching { JsonNexus.decodeFromString<Erreur>(r.body?.string().orEmpty()).erreur }.getOrNull()?.takeIf { it.isNotBlank() }

    private companion object {
        const val CLE = "nexus_cle_appareil"
    }
}
