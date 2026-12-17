package fr.rbb.tableaudebord.data

import fr.rbb.tableaudebord.model.Carte
import fr.rbb.tableaudebord.model.ElementListe
import fr.rbb.tableaudebord.model.Note
import fr.rbb.tableaudebord.model.Rappel
import fr.rbb.tableaudebord.model.Synthese
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId

/** Un rappel tel qu'affiché et programmé : son heure locale, déjà calculée. */
data class RappelVue(val rappel: Rappel, val quand: LocalDateTime, val boite: String)

/** Une liste à cocher, fusionnée depuis toutes les synthèses (même nom = même liste). */
data class ListeVue(val nom: String, val elements: List<ElementListe>)

/**
 * Ce que les skills et les cartes de Claude ajoutent au tableau de bord, tiré des synthèses.
 * Un élément coché, supprimé ou masqué dans l'appli (son id dans les retours, « fait » ou « ignore »)
 * n'est plus montré, et Claude le retire de son fichier au passage suivant.
 */
data class ContenusClaude(
    val rappels: List<RappelVue> = emptyList(),
    val notes: List<Pair<Note, String>> = emptyList(),
    val listes: List<ListeVue> = emptyList(),
    val cartes: List<Carte> = emptyList(),
    /** Mails préparés par Claude et pas encore envoyés ni annulés. */
    val envois: List<fr.rbb.tableaudebord.model.EnvoiMail> = emptyList(),
    /** Le plus récent avis de Claude sur l'énergie, sans les conseils faits ou écartés. */
    val energie: fr.rbb.tableaudebord.model.AvisEnergie? = null,
    /** Documents à imprimer, pas encore imprimés ni écartés ; les plus pressés d'abord. */
    val impressions: List<fr.rbb.tableaudebord.model.Impression> = emptyList(),
)

object Contenus {
    /** Plus de cartes que ça, et la page Aujourd'hui ne se lit plus. */
    const val CARTES_MAX = 12

    val ENVOIS_EN_ATTENTE = setOf("a_confirmer", "confirme")

    private val ORDRE_SENS = mapOf("alerte" to 0, "surveiller" to 1, "info" to 2, "bon" to 3)

    /**
     * [syntheses] : boîte → synthèse ; [termines] : ids cochés, supprimés ou masqués dans l'appli ;
     * [aujourdhui] et [zone] : pour retirer les cartes expirées et lire les heures sans fuseau.
     */
    fun extraire(
        syntheses: List<Pair<String, Synthese>>,
        termines: Set<String>,
        aujourdhui: LocalDate = LocalDate.now(),
        zone: ZoneId = ZoneId.systemDefault(),
        profil: String = fr.rbb.tableaudebord.Config.PROFIL,
    ): ContenusClaude {
        val rappels = syntheses.flatMap { (boite, s) ->
            s.rappels.filter { it.id !in termines }.mapNotNull { r -> heure(r.le, zone)?.let { RappelVue(r, it, boite) } }
        }.distinctBy { it.rappel.id }.sortedBy { it.quand }

        val notes = syntheses.flatMap { (boite, s) -> s.notes.filter { it.id !in termines }.map { it to boite } }
            .distinctBy { it.first.id }
            .sortedByDescending { it.first.le.orEmpty() }

        val listes = syntheses.flatMap { (_, s) -> s.listes }
            .groupBy { it.nom.trim().lowercase() }
            .map { (_, memes) ->
                ListeVue(
                    memes.first().nom.trim(),
                    memes.flatMap { it.elements }.filter { it.id !in termines }.distinctBy { it.id },
                )
            }
            .sortedBy { it.nom.lowercase() }

        // Une même carte peut venir de deux fichiers (tri du matin, conversation) : la plus récente l'emporte.
        val reelles = syntheses.flatMap { (_, s) -> s.cartes.map { it to (it.majLe ?: s.genereLe ?: "") } }
            .filter { (c, _) -> c.id !in termines && c.titre.isNotBlank() && (c.pour.isNullOrBlank() || c.pour == profil) }
            .filter { (c, _) -> c.expireLe?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() }?.isBefore(aujourdhui) != true }
            .groupBy { it.first.id }
            .map { (_, versions) -> versions.maxBy { it.second }.first }
        // Listes et notes (cartes « cl-k-liste-… » et « cl-k-notes-… ») : toujours montrées, hors du maximum ;
        // les anciennes listes et notes des synthèses y sont ajoutées en attendant que Claude les reprenne.
        val anciennes = cartesAnciennes(syntheses, termines).filter { it.id !in termines }
        val pratiques = (reelles.filter { estPratique(it.id) }.map { r ->
            val a = anciennes.firstOrNull { it.id == r.id }
            if (a == null) r else r.copy(lignes = r.lignes + a.lignes.filter { l -> r.lignes.none { it.id == l.id } })
        } + anciennes.filter { a -> reelles.none { it.id == a.id } })
        val ordre = compareBy<Carte>({ !it.epinglee }, { ORDRE_SENS[it.sens] ?: 2 }).thenByDescending { it.majLe.orEmpty() }
        val cartes = (reelles.filterNot { estPratique(it.id) }.sortedWith(ordre).take(CARTES_MAX) + pratiques)
            .sortedWith(ordre)
            .map { c ->
                c.copy(
                    avancement = c.avancement?.coerceIn(0, 100),
                    // Une ligne cochée dans l'appli (son id « fait » dans les retours) reste visible, barrée, jusqu'au passage de Claude.
                    lignes = c.lignes.map { l -> if (l.id != null && l.id in termines) l.copy(fait = true) else l }
                        .take(if (estPratique(c.id)) 60 else 20),
                    // Une attente cochée (« c'est arrivé ») disparaît ; Claude la retire de son fichier ensuite.
                    attentes = c.attentes.filter { a -> !a.fait && a.id !in termines }.take(20),
                )
            }

        // Même mail dans deux fichiers (préparé, puis confirmé ou envoyé par Claude) : la version la plus récente l'emporte.
        val envois = syntheses.flatMap { (_, s) -> s.envois.map { it to (it.majLe ?: s.genereLe ?: "") } }
            .groupBy { it.first.id }
            .map { (_, versions) -> versions.maxBy { it.second }.first }
            .filter { it.id !in termines && it.statut in ENVOIS_EN_ATTENTE && (it.a + it.cc + it.cci).isNotEmpty() }
            .sortedBy { it.majLe.orEmpty() }

        val energie = syntheses.mapNotNull { (_, s) -> s.energie?.let { it to (it.majLe ?: s.genereLe ?: "") } }
            .maxByOrNull { it.second }?.first
            ?.let { e -> e.copy(conseils = e.conseils.filter { it.id !in termines && it.titre.isNotBlank() }, reponses = e.reponses.filter { it.id !in termines }.takeLast(5)) }

        // Même document dans deux fichiers : la version la plus récente l'emporte.
        val impressions = syntheses.flatMap { (_, s) -> s.aImprimer.map { it to (it.majLe ?: s.genereLe ?: "") } }
            .filter { (i, _) -> i.id !in termines && Impressions.utilisable(i) && (i.pour.isNullOrBlank() || i.pour == profil) }
            .groupBy { it.first.id }
            .map { (_, versions) -> versions.maxBy { it.second }.first }
            .sortedWith(compareBy<fr.rbb.tableaudebord.model.Impression>({ it.echeance ?: "9999" }).thenByDescending { it.majLe.orEmpty() })

        return ContenusClaude(rappels, notes, listes, cartes, envois, energie, impressions)
    }

    const val PREFIXE_LISTE = "cl-k-liste-"
    const val PREFIXE_NOTES = "cl-k-notes-"

    /** Listes et notes, perso (« cl-k-… ») ou du couple (« cm-k-… »). */
    fun estPratique(id: String) = id.startsWith(PREFIXE_LISTE) || id.startsWith(PREFIXE_NOTES) ||
        id.startsWith("cm-k-liste-") || id.startsWith("cm-k-notes-")

    /** « Courses » → « courses », « Idées cadeaux » → « idees-cadeaux ». */
    fun slug(nom: String): String = java.text.Normalizer.normalize(nom.trim().lowercase(), java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "liste" }

    /** Anciennes listes et notes (champs « listes » et « notes ») vues comme des cartes à cocher. */
    private fun cartesAnciennes(syntheses: List<Pair<String, Synthese>>, termines: Set<String>): List<Carte> {
        val listes = syntheses.flatMap { (_, s) -> s.listes }.groupBy { slug(it.nom) }.map { (cle, memes) ->
            Carte(
                id = PREFIXE_LISTE + cle, titre = memes.first().nom.trim(), icone = "liste", sens = "info",
                lignes = memes.flatMap { it.elements }.distinctBy { it.id }.map { fr.rbb.tableaudebord.model.LigneCarte(it.texte, it.id in termines, it.id) },
            )
        }
        val notes = syntheses.flatMap { (_, s) -> s.notes }.distinctBy { it.id }.groupBy { slug(it.carnet ?: "Notes") }.map { (cle, memes) ->
            Carte(
                id = PREFIXE_NOTES + cle, titre = (memes.first().carnet ?: "Notes").trim(), icone = "note", sens = "info",
                lignes = memes.sortedByDescending { it.le.orEmpty() }.map { fr.rbb.tableaudebord.model.LigneCarte(it.texte, it.id in termines, it.id) },
            )
        }
        return (listes + notes).filter { c -> c.lignes.any { !it.fait } }
    }

    /** « 2026-12-09T14:30 », « 2026-12-09T14:30:00+01:00 », « 2026-12-09 14:30 » → heure locale ; null si illisible. */
    fun heure(texte: String, zone: ZoneId = ZoneId.systemDefault()): LocalDateTime? {
        val t = texte.trim().replace(' ', 'T')
        runCatching { return OffsetDateTime.parse(t).atZoneSameInstant(zone).toLocalDateTime() }
        runCatching { return LocalDateTime.parse(t) }
        runCatching { return LocalDate.parse(t.take(10)).atTime(9, 0) }
        return null
    }
}
