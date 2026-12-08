package fr.rbb.tableaudebord.nexus

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.URI
import java.security.MessageDigest

/**
 * Ce que NEXUS (le PC de la maison) dit de la maison : Home Assistant lu par NEXUS, réponses de
 * `GET /api/maison`. Les noms des champs sont ceux de l'API de NEXUS (nexus/server.py, nexus/maison.py).
 */
@Serializable
data class EtatMaison(
    val branche: Boolean = false,
    val nom: String = "",
    val erreur: String? = null,
    val appareils: List<Appareil> = emptyList(),
    val resume: Map<String, List<String>> = emptyMap(),
    val propositions: List<Proposition> = emptyList(),
)

@Serializable
data class Appareil(
    val entite: String,
    val nom: String,
    val type: String = "",
    val domaine: String = "",
    val etat: String = "",
    val texte: String = "",
    val actions: List<String> = emptyList(),
    val autorise: Boolean = false,
    val interdit: Boolean = false,
    val consigne: Double? = null,
) {
    val allume: Boolean get() = etat == "on" || etat == "open" || etat == "heat" || etat == "cool" || etat == "heat_cool"
    /** Un interrupteur simple (allumer / éteindre, ouvrir / fermer) : un seul bouton à bascule suffit. */
    val bascule: Boolean get() = ("allumer" in actions && "eteindre" in actions) || ("ouvrir" in actions && "fermer" in actions)
}

/** Une commande que NEXUS propose (geste « appareil », demandé avant) et qui attend un Oui ou un Non. */
@Serializable
data class Proposition(val id: Int, val resume: String, val quand: String = "")

@Serializable
data class Message(val message: String = "", val erreur: String? = null)

@Serializable
data class Erreur(val erreur: String = "")

/** Les rubriques du résumé, dans l'ordre où on les lit. */
val RUBRIQUES = listOf(
    "temperatures" to "Températures",
    "allumes" to "Allumé",
    "ouverts" to "Ouvert",
    "batteries" to "Piles à changer",
    "injoignables" to "Injoignables",
)

val JsonNexus = Json { ignoreUnknownKeys = true; explicitNulls = false }

object Nexus {
    const val PORT_PAR_DEFAUT = 8765
    const val COOKIE = "nexus_appareil"

    /** « 192.168.1.20 », « nexus.local:8765 », « https://10.8.0.1:8765/ » → « https://hôte:port ». null si illisible. */
    fun adresse(saisie: String): String? {
        val brut = saisie.trim().trimEnd('/')
        if (brut.isEmpty() || brut.any { it.isWhitespace() }) return null
        val avecSchema = if ("://" in brut) brut else "https://$brut"
        val uri = runCatching { URI(avecSchema) }.getOrNull() ?: return null
        if (uri.scheme != "https" || uri.host.isNullOrEmpty()) return null
        if (!uri.path.isNullOrEmpty() && uri.path != "/") return null
        if (uri.query != null || uri.userInfo != null) return null
        val port = if (uri.port == -1) PORT_PAR_DEFAUT else uri.port
        val hote = if (':' in uri.host && !uri.host.startsWith("[")) "[${uri.host}]" else uri.host
        return "https://$hote:$port"
    }

    /** L'empreinte SHA-256 d'un certificat, écrite comme NEXUS l'affiche sur le PC (AB:CD:…). */
    fun empreinte(der: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(der).joinToString(":") { "%02X".format(it) }

    /** La clé d'appareil donnée par NEXUS à l'appairage, lue dans l'en-tête Set-Cookie. */
    fun cleDansCookie(setCookie: String?): String? =
        setCookie?.split(';')?.firstOrNull()?.trim()
            ?.takeIf { it.startsWith("$COOKIE=") }
            ?.substringAfter('=')
            ?.takeIf { it.length >= 20 && it.all { c -> c.isLetterOrDigit() || c == '-' || c == '_' } }

    /** Le certificat PEM (« -----BEGIN CERTIFICATE----- … ») en octets DER. */
    fun derDepuisPem(pem: String): ByteArray? {
        val corps = pem.substringAfter("-----BEGIN CERTIFICATE-----", "").substringBefore("-----END CERTIFICATE-----", "")
            .filterNot { it.isWhitespace() }
        if (corps.isEmpty()) return null
        return runCatching { java.util.Base64.getDecoder().decode(corps) }.getOrNull()
    }

    /** Ce qu'un appui sur la bascule demande : l'action contraire de l'état actuel. */
    fun actionBascule(a: Appareil): String? = when {
        "allumer" in a.actions && "eteindre" in a.actions -> if (a.etat == "on") "eteindre" else "allumer"
        "ouvrir" in a.actions && "fermer" in a.actions -> if (a.etat == "open" || a.etat == "opening") "fermer" else "ouvrir"
        else -> null
    }
}

@Serializable
internal data class DemandeAppairage(val code: String, val nom: String)

@Serializable
internal data class DemandeCommande(val entite: String, val action: String, val valeur: Double? = null)

@Serializable
internal data class DemandeAutorisation(val entite: String, val autorise: Boolean)

@Serializable
internal data class EtatNexus(val version: String = "", val maison: Boolean = false, val appareil: String = "")

/** Pour l'API des propositions : {"message": "..."} ; un champ « ok » peut aussi venir. */
@Serializable
internal data class Retour(val message: String = "", @SerialName("ok") val ok: Boolean? = null)
