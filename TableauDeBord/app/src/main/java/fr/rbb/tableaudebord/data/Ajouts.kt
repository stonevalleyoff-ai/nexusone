package fr.rbb.tableaudebord.data

import fr.rbb.tableaudebord.Config
import fr.rbb.tableaudebord.model.Carte
import fr.rbb.tableaudebord.model.Source
import fr.rbb.tableaudebord.model.Synthese
import fr.rbb.tableaudebord.model.Tache
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Ce que l'utilisateur ajoute lui-même avec le bouton « + » de l'onglet Tâches : petites tâches et dossiers.
 * C'est une synthèse de plus (boîte « moi », ou « commun-moi-<profil> » pour ce qui est commun) : elle s'affiche
 * comme ce qu'écrit Claude, et elle est publiée dans Drive (« ajouts-moi.json », « commun-moi-<profil>.json »)
 * pour que Claude la lise. Claude peut ensuite reprendre un dossier en écrivant une carte du même id.
 */
object Ajouts {
    const val BOITE = "moi"
    const val FICHIER = "ajouts-moi.json"
    const val PREFIXE_COMMUN = "commun-moi-"

    fun boiteCommune(profil: String = Config.PROFIL) = PREFIXE_COMMUN + profil
    fun fichierCommun(profil: String = Config.PROFIL) = "$PREFIXE_COMMUN$profil.json"
    fun estAjout(boite: String) = boite == BOITE || boite.startsWith(PREFIXE_COMMUN)
    /** Mes propres ajouts (pas ceux de l'autre) : ils ne doivent pas me notifier. */
    fun estMonAjout(boite: String) = boite == BOITE || boite == boiteCommune()

    private val format = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")

    /** « mo-… » (à moi) ou « cm-mo-<profil>-… » (commun, ajouté par moi) ; « k- » pour un dossier. */
    fun id(commun: Boolean, dossier: Boolean, quand: LocalDateTime = LocalDateTime.now(), profil: String = Config.PROFIL): String =
        base(commun, profil) + (if (dossier) "k-" else "") + format.format(quand)

    private fun base(commun: Boolean, profil: String) = if (commun) Commun.PREFIXE_ID + "mo-$profil-" else "mo-"

    /** Un élément que j'ai ajouté moi-même : il ne doit pas me notifier. */
    fun estMonId(id: String, profil: String = Config.PROFIL) = id.startsWith(base(false, profil)) || id.startsWith(base(true, profil))

    fun ajouterTache(s: Synthese, id: String, titre: String, echeance: String?, dossier: String?, iso: String): Synthese =
        s.copy(
            genereLe = iso,
            taches = s.taches + Tache(
                id = id,
                titre = titre.trim().take(80),
                echeance = echeance?.takeIf { it.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) },
                priorite = "moyenne",
                statut = "a_faire",
                source = Source(expediteur = "Ajoutée dans l'appli", date = iso.take(10)),
                dossier = dossier,
            ),
        )

    fun ajouterDossier(s: Synthese, id: String, titre: String, texte: String?, iso: String): Synthese =
        s.copy(
            genereLe = iso,
            // Sans « maj_le » : tant que Claude ne l'a pas repris, il ne déclenche ni alerte ni notification chez moi.
            cartes = s.cartes + Carte(id = id, titre = titre.trim().take(80), texte = texte?.trim()?.ifBlank { null }, sens = "info", icone = "dossier"),
        )

    /** Retire ce qui est fait ou écarté depuis plus de [jours] jours, et les tâches d'un dossier retiré. */
    fun nettoyer(s: Synthese, etats: Map<String, EtatTacheEntite>, maintenant: Long, jours: Int = 3): Synthese {
        val limite = maintenant - jours * 86_400_000L
        fun perime(id: String) = etats[id]?.let { (it.statut == "fait" || it.statut == "ignore") && it.le < limite } == true
        val cartes = s.cartes.filterNot { perime(it.id) }
        val gardees = cartes.map { it.id }.toSet()
        return s.copy(
            cartes = cartes,
            // Tâche d'un dossier ajouté ici puis retiré : elle part avec lui.
            taches = s.taches.filterNot { perime(it.id) || (it.dossier != null && estMonId(it.dossier) && it.dossier !in gardees) },
        )
    }
}
