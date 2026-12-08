package fr.rbb.tableaudebord.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Texte « souple » : accepte une chaîne, un nombre, une liste (éléments joints par des virgules)
 * ou un objet. Claude écrit parfois une liste là où on attend un seul texte (ex. lie_a).
 */
object TexteSouple : KSerializer<String?> {
    override val descriptor = PrimitiveSerialDescriptor("TexteSouple", PrimitiveKind.STRING)

    override fun deserialize(decoder: Decoder): String? {
        val e = (decoder as? JsonDecoder)?.decodeJsonElement() ?: return decoder.decodeString()
        return when (e) {
            is JsonNull -> null
            is JsonPrimitive -> e.contentOrNull
            is JsonArray -> e.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.joinToString(", ").ifEmpty { null }
            else -> e.toString()
        }
    }

    override fun serialize(encoder: Encoder, value: String?) {
        if (value == null) encoder.encodeNull() else encoder.encodeString(value)
    }
}

/** Fichier écrit chaque matin par Claude dans le dossier Drive « Tableau de bord ». */
@Serializable
data class Synthese(
    val version: Int = 1,
    val boite: String = "",
    @SerialName("genere_le") val genereLe: String? = null,
    val taches: List<Tache> = emptyList(),
    val echeances: List<Echeance> = emptyList(),
    val documents: List<DocumentLie> = emptyList(),
    val conseils: List<Conseil> = emptyList(),
    /** Facultatif : articles choisis par Claude pour le journal. */
    val actualites: List<ArticleClaude> = emptyList(),
    /** Facultatif : sujets du moment repérés par Claude, ajoutés aux centres d'intérêt du journal. */
    @SerialName("centres_interet") val centresInteret: List<String> = emptyList(),
    /** Fichiers déposés depuis l'appli que Claude a renommés et rangés : l'appli jette les originaux. */
    @SerialName("depots_traites") val depotsTraites: List<DepotTraite> = emptyList(),
    // --- Relais IMAP (boîtes lues par l'appli, triées par Claude) ---
    /** Ids Drive des lots du relais que Claude a traités : l'appli les supprime. */
    @SerialName("relais_traites") val relaisTraites: List<String> = emptyList(),
    /** Pièces jointes que Claude veut ranger (rattrapage) : l'appli va les chercher. */
    @SerialName("pieces_demandees") val piecesDemandees: List<PieceDemandee> = emptyList(),
    /** Dossier où ranger chaque mail dans la boîte d'origine : l'appli les déplace. */
    val rangements: List<Rangement> = emptyList(),
    /** Organismes qui écrivent à cette adresse (pour le changement d'adresse). */
    val expediteurs: List<Expediteur> = emptyList(),
    val bilan: JsonObject? = null,
)

@Serializable
data class PieceDemandee(val dossier: String, val uid: Long, val partie: String)

@Serializable
data class Rangement(val dossier: String, val uid: Long, val vers: String)

@Serializable
data class Expediteur(
    val organisme: String,
    val domaine: String? = null,
    /** "priorite", "a_changer", "personne" ou "inutile". */
    val classe: String? = null,
    val categorie: String? = null,
    val nb: Int? = null,
    val dernier: String? = null,
)

@Serializable
data class DepotTraite(
    /** Id Drive du fichier déposé dans « À trier ». */
    val origine: String,
    /** Id de la copie renommée et rangée par Claude. */
    @SerialName("drive_id") val driveId: String? = null,
    val titre: String? = null,
)

@Serializable
data class ArticleClaude(
    val titre: String,
    val resume: String? = null,
    val lien: String? = null,
    val source: String? = null,
    val theme: String? = null,
)

@Serializable
data class Tache(
    val id: String,
    val titre: String,
    val action: String? = null,
    val echeance: String? = null,
    val priorite: String? = null,
    val statut: String? = null,
    val source: Source? = null,
)

@Serializable
data class Source(
    val expediteur: String? = null,
    val objet: String? = null,
    val date: String? = null,
    val uid: Long? = null,
    val fil: String? = null,
)

@Serializable
data class Echeance(
    val titre: String,
    val debut: String? = null,
    val fin: String? = null,
    val date: String? = null,
    @SerialName("agenda_id") val agendaId: String? = null,
) {
    /** Date du jour concerné (AAAA-MM-JJ), quel que soit le format. */
    val jour: String? get() = date ?: debut?.take(10)
}

@Serializable
data class DocumentLie(
    val titre: String,
    @SerialName("drive_id") val driveId: String? = null,
    val type: String? = null,
    val date: String? = null,
)

@Serializable
data class Conseil(
    val id: String? = null,
    val titre: String,
    val texte: String? = null,
    @SerialName("lie_a") @Serializable(with = TexteSouple::class) val lieA: String? = null,
)

/** Fichier retours.json écrit par l'appli et lu par Claude au tri suivant. */
@Serializable
data class Retours(
    val version: Int = 1,
    @SerialName("maj_le") val majLe: String,
    val taches: List<RetourTache> = emptyList(),
    val questions: List<Question> = emptyList(),
)

@Serializable
data class RetourTache(
    val id: String,
    /** "fait", "ignore", "reporte" (voir nouvelle_echeance) ou "note" (tâche gardée, note à lire). */
    val statut: String,
    @SerialName("nouvelle_echeance") val nouvelleEcheance: String? = null,
    val note: String? = null,
    val le: String,
)

@Serializable
data class Question(
    val id: String,
    /** null = pour les deux boîtes. */
    val boite: String? = null,
    val texte: String,
    val le: String,
)

val JsonTdb = Json {
    ignoreUnknownKeys = true
    isLenient = true
    explicitNulls = false
    encodeDefaults = true
    coerceInputValues = true
}
