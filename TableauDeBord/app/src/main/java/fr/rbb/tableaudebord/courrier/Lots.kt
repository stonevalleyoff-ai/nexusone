package fr.rbb.tableaudebord.courrier

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Un lot déposé par l'appli dans Drive « Tableau de bord / Relais mails », lu par le tri Claude.
 * type = "mails" (nouveaux mails, texte complet), "index" (rattrapage : résumé de chaque mail)
 * ou "pieces" (pièces jointes demandées par Claude pendant le rattrapage).
 */
@Serializable
data class LotRelais(
    val version: Int = 1,
    val boite: String,
    val type: String,
    @SerialName("cree_le") val creeLe: String,
    /** Pour l'index : « 3/6 ». */
    val partie: String? = null,
    val mails: List<MailRelais> = emptyList(),
)

@Serializable
data class MailRelais(
    val uid: Long,
    val dossier: String,
    @SerialName("message_id") val messageId: String? = null,
    val de: String? = null,
    @SerialName("de_nom") val deNom: String? = null,
    val a: String? = null,
    val objet: String? = null,
    val date: String? = null,
    val texte: String? = null,
    val pieces: List<PieceRelais> = emptyList(),
)

@Serializable
data class PieceRelais(
    val partie: String,
    val nom: String? = null,
    val type: String? = null,
    val taille: Long? = null,
    /** Fichier déposé à côté du lot (absent si la pièce n'a pas été envoyée). */
    @SerialName("drive_id") val driveId: String? = null,
)

fun MailLu.versRelais(pieces: List<PieceRelais>) =
    MailRelais(uid, dossier, messageId, de, deNom, a, objet, date, texte, pieces)

fun MailIndexe.versRelais() =
    MailRelais(uid, dossier, null, de, deNom, null, objet, date, null, pieces.map { PieceRelais(it.partie, it.nom, it.type, it.taille) })

/** Pièce utile à envoyer avec le mail : document ou photo de document, ni trop petite ni trop grosse. */
fun Piece.aEnvoyer(): Boolean {
    val t = (type ?: "").lowercase()
    val n = (nom ?: "").lowercase()
    val document = t == "application/pdf" || n.endsWith(".pdf") ||
        t.contains("word") || t.contains("excel") || t.contains("spreadsheet") || t.contains("opendocument") ||
        n.endsWith(".docx") || n.endsWith(".doc") || n.endsWith(".xlsx") || n.endsWith(".xls") || n.endsWith(".odt") || n.endsWith(".ods")
    val image = t.startsWith("image/") && !n.startsWith("image0") && !t.contains("gif")
    val tailleOk = taille in 15_000L..15_000_000L || (document && taille in 1L..15_000_000L)
    return (document || image) && tailleOk
}
