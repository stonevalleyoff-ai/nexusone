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
        val cartes = syntheses.flatMap { (_, s) -> s.cartes.map { it to (it.majLe ?: s.genereLe ?: "") } }
            .filter { (c, _) -> c.id !in termines && c.titre.isNotBlank() }
            .filter { (c, _) -> c.expireLe?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() }?.isBefore(aujourdhui) != true }
            .groupBy { it.first.id }
            .map { (_, versions) -> versions.maxBy { it.second }.first }
            .sortedWith(compareBy<Carte>({ !it.epinglee }, { ORDRE_SENS[it.sens] ?: 2 }).thenByDescending { it.majLe.orEmpty() })
            .take(CARTES_MAX)
            .map { c -> c.copy(avancement = c.avancement?.coerceIn(0, 100), lignes = c.lignes.take(20)) }

        // Même mail dans deux fichiers (préparé, puis confirmé ou envoyé par Claude) : la version la plus récente l'emporte.
        val envois = syntheses.flatMap { (_, s) -> s.envois.map { it to (it.majLe ?: s.genereLe ?: "") } }
            .groupBy { it.first.id }
            .map { (_, versions) -> versions.maxBy { it.second }.first }
            .filter { it.id !in termines && it.statut in ENVOIS_EN_ATTENTE && (it.a + it.cc + it.cci).isNotEmpty() }
            .sortedBy { it.majLe.orEmpty() }

        val energie = syntheses.mapNotNull { (_, s) -> s.energie?.let { it to (it.majLe ?: s.genereLe ?: "") } }
            .maxByOrNull { it.second }?.first
            ?.let { e -> e.copy(conseils = e.conseils.filter { it.id !in termines && it.titre.isNotBlank() }, reponses = e.reponses.filter { it.id !in termines }.takeLast(5)) }

        return ContenusClaude(rappels, notes, listes, cartes, envois, energie)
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
