package fr.rbb.tableaudebord.data

import fr.rbb.tableaudebord.model.Attente
import fr.rbb.tableaudebord.model.Carte

/**
 * L'onglet Tâches : les dossiers suivis (cartes de Claude, avec leurs tâches), les petites tâches (sans dossier),
 * et les listes et notes. Une tâche dont le dossier n'existe pas ou plus est montrée comme petite tâche.
 */
/** Une alerte « dossier qui bouge » : [cle] et [signature] servent à la marquer vue. */
data class AlerteDossier(
    val carte: Carte,
    val cle: String,
    val signature: String,
    val texte: String,
    val relance: Boolean,
    /** Autres clés couvertes par la même alerte (dossier à relancer et aussi mis à jour) : marquées vues avec elle. */
    val aussi: Map<String, String> = emptyMap(),
)

data class OrganisationTaches(
    val dossiers: List<Pair<Carte, List<TacheVue>>> = emptyList(),
    val petites: List<TacheVue> = emptyList(),
    val listes: List<Carte> = emptyList(),
)

object Organisation {
    fun organiser(vue: VueTableau): OrganisationTaches {
        val cartes = vue.contenus.cartes
        val dossiers = cartes.filterNot { Contenus.estPratique(it.id) }
        val ids = dossiers.map { it.id }.toSet()
        val parDossier = vue.taches.filter { it.tache.dossier in ids }.groupBy { it.tache.dossier.orEmpty() }
        return OrganisationTaches(
            dossiers = dossiers.map { it to parDossier[it.id].orEmpty() },
            petites = vue.taches.filter { it.tache.dossier == null || it.tache.dossier !in ids },
            listes = cartes.filter { Contenus.estPratique(it.id) },
        )
    }

    /** Attentes dont le jour de relance est arrivé (ou passé) sans nouvelles. */
    fun aRelancer(c: Carte, aujourdhui: String = java.time.LocalDate.now().toString()): List<Attente> =
        c.attentes.filter { a -> a.relance != null && a.relance.take(10) <= aujourdhui }

    /** Ce qui change quand Claude modifie un dossier. */
    fun signature(c: Carte): String = c.majLe ?: listOf(
        c.titre, c.texte.orEmpty(), c.lignes.joinToString { it.texte + it.fait }, c.avancement?.toString().orEmpty(),
        c.attentes.joinToString { it.id }, c.liens.joinToString { it.id },
    ).joinToString("|").hashCode().toString()

    /**
     * Les alertes « dossiers qui bougent » de la page Aujourd'hui : un dossier nouveau ou modifié depuis la dernière fois
     * qu'on l'a regardé ([vus] : id → signature vue), et les attentes à relancer. [vus] null (premier lancement) :
     * seulement les relances.
     */
    fun alertes(cartes: List<Carte>, vus: Map<String, String>?, aujourdhui: String = java.time.LocalDate.now().toString()): List<AlerteDossier> {
        val l = mutableListOf<AlerteDossier>()
        cartes.filterNot { Contenus.estPratique(it.id) }.forEach { c ->
            val relances = aRelancer(c, aujourdhui)
            val relance = relances.takeIf { it.isNotEmpty() }?.let { r ->
                AlerteDossier(c, c.id + "#relance", r.joinToString { it.id + it.relance }, "⏰ À relancer : " + r.joinToString(", ") { it.texte }, true)
            }?.takeIf { vus?.get(it.cle) != it.signature }
            val modif = if (vus == null || (Ajouts.estMonId(c.id) && c.majLe == null)) null else {
                val sig = signature(c)
                val avant = vus[c.id]
                if (avant == sig) null else {
                    val detail = c.texte?.lineSequence()?.firstOrNull()?.take(110)
                    AlerteDossier(c, c.id, sig, (if (avant == null) "Nouveau dossier" else "Mis à jour") + (detail?.let { " · $it" } ?: ""), false)
                }
            }
            // Une seule alerte par dossier : la relance passe devant, la mise à jour est marquée vue avec elle.
            when {
                relance != null && modif != null -> l += relance.copy(aussi = mapOf(modif.cle to modif.signature))
                relance != null -> l += relance
                modif != null -> l += modif
            }
        }
        return l.sortedBy { !it.relance }
    }

    /** Ce qui reste à acheter dans les listes (pour le raccourci de la page Aujourd'hui). */
    fun aAcheter(listes: List<Carte>): List<Pair<Carte, Int>> =
        listes.filter { it.id.contains("-liste-") }.map { it to it.lignes.count { l -> !l.fait } }.filter { it.second > 0 }
}
