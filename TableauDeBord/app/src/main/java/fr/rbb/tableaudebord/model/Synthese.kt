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
    // --- Écrit par les skills de Claude (conversation) et par les tris ---
    /** « Rappelle-moi de… » : une notification de l'appli à l'heure dite. */
    val rappels: List<Rappel> = emptyList(),
    /** « Note que… » : des notes rangées par carnet. */
    val notes: List<Note> = emptyList(),
    /** « Ajoute… aux courses » : des listes à cocher. */
    val listes: List<Liste> = emptyList(),
    /** Cartes libres de Claude sur la page Aujourd'hui (projets, dossiers importants…). */
    val cartes: List<Carte> = emptyList(),
    /** Mails préparés par Claude, à confirmer dans l'appli (ou confirmés de vive voix). */
    val envois: List<EnvoiMail> = emptyList(),
    /** Avis de Claude sur la consommation d'électricité (à partir d'energie.json). */
    val energie: AvisEnergie? = null,
    /** Documents à imprimer préparés par Claude : lettre recommandée, planning des repas, formulaire… */
    @SerialName("a_imprimer") val aImprimer: List<Impression> = emptyList(),
)

/**
 * Un document à imprimer : soit un fichier déjà dans Drive ([driveId], un PDF de préférence), soit un document
 * mis en page par l'appli à partir de [contenu] (Markdown simple) et, pour un courrier, de [lettre].
 */
@Serializable
data class Impression(
    val id: String,
    val titre: String,
    /** « lettre », « recommande », « planning », « liste », « formulaire », « libre ». */
    val modele: String? = null,
    /** Pourquoi l'imprimer, et quoi en faire ensuite (« à poster avant vendredi en recommandé avec AR »). */
    val motif: String? = null,
    val contenu: String? = null,
    val lettre: Lettre? = null,
    @SerialName("drive_id") val driveId: String? = null,
    /** À imprimer au plus tard ce jour-là (AAAA-MM-JJ). */
    val echeance: String? = null,
    val copies: Int? = null,
    /** Paysage plutôt que portrait (un planning de la semaine, un grand tableau). */
    val paysage: Boolean = false,
    /** Tâche ou dossier lié. */
    @SerialName("lie_a") val lieA: String? = null,
    /** Profil du téléphone qui doit l'afficher (« romain », « deux ») ; absent : les deux. */
    val pour: String? = null,
    @SerialName("maj_le") val majLe: String? = null,
)

/** Un courrier : l'appli place chaque bloc au bon endroit de la page (fenêtre d'enveloppe à droite). */
@Serializable
data class Lettre(
    val expediteur: List<String> = emptyList(),
    val destinataire: List<String> = emptyList(),
    /** « Lyon, le 17 décembre 2026 ». */
    @SerialName("lieu_date") val lieuDate: String? = null,
    val objet: String? = null,
    /** Références : numéro de contrat, de dossier, d'avis… (jamais d'IBAN ni de numéro de carte). */
    val references: List<String> = emptyList(),
    val recommande: Boolean = false,
    @SerialName("accuse_reception") val accuseReception: Boolean = true,
    val formule: String? = "Madame, Monsieur,",
    /** Le corps de la lettre, en paragraphes (Markdown simple). */
    val corps: String = "",
    val signature: String? = null,
    @SerialName("pieces_jointes") val piecesJointes: List<String> = emptyList(),
)

@Serializable
data class AvisEnergie(
    @SerialName("maj_le") val majLe: String? = null,
    /** « genere_le » du energie.json lu par Claude. */
    @SerialName("base_sur") val baseSur: String? = null,
    val resume: String? = null,
    val conseils: List<fr.rbb.tableaudebord.data.ConseilEnergie> = emptyList(),
    val reponses: List<ReponseEnergie> = emptyList(),
)

@Serializable
data class ReponseEnergie(val id: String = "", val question: String = "", val reponse: String = "", val le: String? = null)

@Serializable
data class Rappel(
    val id: String,
    val texte: String,
    /** Date et heure du rappel : « AAAA-MM-JJTHH:MM », avec ou sans fuseau (heure de Paris sinon). */
    val le: String,
    val skill: String? = null,
)

@Serializable
data class Note(
    val id: String,
    val texte: String,
    val carnet: String? = null,
    val le: String? = null,
)

@Serializable
data class Liste(
    val nom: String,
    val elements: List<ElementListe> = emptyList(),
)

@Serializable
data class ElementListe(
    val id: String,
    val texte: String,
    @SerialName("ajoute_le") val ajouteLe: String? = null,
)

/**
 * Une carte que Claude compose à sa convenance : un projet en cours, un dossier important, une démarche qui dure.
 * L'appli ne fait que l'afficher : du texte, jamais de lien qu'elle ouvrirait d'elle-même vers Internet.
 */
@Serializable
data class Carte(
    val id: String,
    val titre: String,
    val texte: String? = null,
    /** « info », « surveiller », « bon » ou « alerte » : la couleur de la carte. */
    val sens: String? = null,
    /** projet, dossier, argent, sante, maison, voiture, travail, famille, voyage, administratif, info. */
    val icone: String? = null,
    /** Étapes ou points, cochés ou non. */
    val lignes: List<LigneCarte> = emptyList(),
    /** Avancement en pourcentage (0 à 100), facultatif. */
    val avancement: Int? = null,
    /** Renvois vers une tâche, un document Drive ou un rendez-vous de l'appli (les documents sont « épinglés » au dossier). */
    val liens: List<LienCarte> = emptyList(),
    /** Ce que le dossier attend : un mail, un retour, une réponse ; [Attente.relance] = jour où relancer sans nouvelles. */
    val attentes: List<Attente> = emptyList(),
    val epinglee: Boolean = false,
    /** Dans le dossier du couple : « romain » ou « deux » pour ne la montrer que sur ce téléphone ; null = aux deux. */
    val pour: String? = null,
    /** La carte disparaît d'elle-même après ce jour (AAAA-MM-JJ). */
    @SerialName("expire_le") val expireLe: String? = null,
    @SerialName("maj_le") val majLe: String? = null,
)

@Serializable
data class LigneCarte(
    val texte: String,
    val fait: Boolean = false,
    /** Ligne à cocher dans l'appli (liste, note) : son id part dans les retours quand elle est cochée. */
    val id: String? = null,
)

@Serializable
data class Attente(
    val id: String,
    val texte: String,
    /** Depuis quand on attend (AAAA-MM-JJ). */
    val depuis: String? = null,
    /** Jour où relancer si rien n'est arrivé (AAAA-MM-JJ). */
    val relance: String? = null,
    val fait: Boolean = false,
)

@Serializable
data class LienCarte(
    /** « tache », « document », « agenda » ou « web » (id = adresse https, ouverte dans le navigateur). */
    val type: String,
    val id: String,
    val titre: String? = null,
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
    /** Id de la carte (dossier suivi) à laquelle la tâche appartient ; null = petite tâche. */
    val dossier: String? = null,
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

/** Un mail préparé par Claude : l'appli l'affiche en carte et l'envoie quand tu confirmes. */
@Serializable
data class EnvoiMail(
    val id: String,
    /** « gmail » ou « laposte » : la boîte qui envoie. */
    val boite: String = "gmail",
    val a: List<String> = emptyList(),
    val cc: List<String> = emptyList(),
    val cci: List<String> = emptyList(),
    val objet: String = "",
    /** Texte brut. */
    val corps: String = "",
    @SerialName("pieces_jointes") val piecesJointes: List<PieceEnvoi> = emptyList(),
    /** Pourquoi ce mail, en une phrase (affiché sur la carte). */
    val raison: String? = null,
    /** a_confirmer, confirme (confirmé de vive voix à Claude), envoye, annule. */
    val statut: String = "a_confirmer",
    @SerialName("confirme_le") val confirmeLe: String? = null,
    @SerialName("envoye_le") val envoyeLe: String? = null,
    /** Réponse : id du fil Gmail, ou Message-ID du mail La Poste auquel on répond. */
    @SerialName("en_reponse_a") val enReponseA: String? = null,
    @SerialName("maj_le") val majLe: String? = null,
)

@Serializable
data class PieceEnvoi(
    @SerialName("drive_id") val driveId: String,
    val titre: String,
    val mime: String? = null,
)
