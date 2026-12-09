package fr.rbb.tableaudebord.reveil

import fr.rbb.tableaudebord.data.AlerteFinance
import fr.rbb.tableaudebord.data.Bulletin
import fr.rbb.tableaudebord.data.RappelSuivi
import fr.rbb.tableaudebord.data.VueTableau
import fr.rbb.tableaudebord.meteo.PhraseMeteo
import fr.rbb.tableaudebord.meteo.PrevisionMeteo
import fr.rbb.tableaudebord.net.EvenementAgenda
import fr.rbb.tableaudebord.tempo.Couleur
import fr.rbb.tableaudebord.tempo.EtatTempo
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Récap parlé écrit par Claude pendant le tri : « recap-AAAA-MM-JJ.json » dans « Tableau de bord ». */
@Serializable
data class RecapClaude(val date: String = "", val texte: String = "")

/**
 * Texte lu à voix haute par le réveil. Phrases complètes, sans émoji ni abréviation, pour la synthèse vocale.
 * L'appli dit toujours la date, Tempo et l'agenda (à jour au moment du réveil) ; le reste vient du récap
 * de Claude s'il y en a un pour aujourd'hui, sinon des données de l'appli.
 */
object RecapParle {
    private val formatJour = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.FRENCH)

    fun texte(
        jour: LocalDate,
        heure: LocalTime,
        vue: VueTableau?,
        /** null : l'agenda n'a pas pu être lu (à dire tel quel, plutôt qu'« aucun rendez-vous »). */
        agenda: List<EvenementAgenda>?,
        tempo: EtatTempo?,
        alertes: List<AlerteFinance> = emptyList(),
        rappels: List<RappelSuivi> = emptyList(),
        bulletin: Bulletin? = null,
        claude: RecapClaude? = null,
        meteo: PrevisionMeteo? = null,
        sections: Set<SectionRecap> = SectionRecap.entries.toSet(),
    ): String {
        val p = mutableListOf<String>()
        if (SectionRecap.HEURE in sections) p += "${salut(heure)}. Il est ${heureParlee(heure)}, nous sommes ${formatJour.format(jour)}."
        else p += "${salut(heure)}."

        if (SectionRecap.METEO in sections) meteo?.let { PhraseMeteo.parlee(it, jour, heure) }?.let { p += it }

        if (SectionRecap.TEMPO in sections) tempo?.let { couleurs(it, jour) }?.let { (auj, dem) ->
            val t = StringBuilder()
            if (auj != Couleur.INCONNUE) t.append("Jour Tempo ${auj.nom.lowercase()} aujourd'hui")
            if (dem != Couleur.INCONNUE) t.append(if (t.isEmpty()) "Demain, jour Tempo ${dem.nom.lowercase()}" else ", ${dem.nom.lowercase()} demain")
            if (t.isNotEmpty()) {
                t.append('.')
                if (auj == Couleur.ROUGE) t.append(" Évite les gros appareils entre 6 heures et 22 heures.")
                else if (dem == Couleur.ROUGE) t.append(" Lance plutôt les machines aujourd'hui ou cette nuit.")
                p += t.toString()
            }
        }

        val rdv = agenda.orEmpty().filter { (it.start?.dateHeure?.take(10) ?: it.start?.date) == jour.toString() }
            .sortedBy { it.start?.dateHeure ?: "" }
        if (SectionRecap.AGENDA in sections) p += when {
            agenda == null -> "Je n'ai pas pu lire ton agenda ce matin."
            rdv.isEmpty() -> "Aucun rendez-vous à l'agenda aujourd'hui."
            else -> (if (rdv.size == 1) "Un rendez-vous aujourd'hui : " else "${rdv.size} rendez-vous aujourd'hui : ") +
                rdv.take(5).joinToString(" ; ") { e ->
                    val h = e.start?.dateHeure?.let { runCatching { OffsetDateTime.parse(it).toLocalTime() }.getOrNull() }
                    (if (h != null) "à ${heureParlee(h)}, " else "toute la journée, ") + propre(e.summary ?: "sans titre")
                } + (if (rdv.size > 5) ", et d'autres." else ".")
        }

        val mot = claude?.takeIf { SectionRecap.CLAUDE in sections }?.takeIf { it.date == jour.toString() }?.texte?.let(::propre)?.takeIf { it.isNotBlank() }
        if (mot != null) {
            p += "$mot."
        } else {
            vue?.takeIf { SectionRecap.TACHES in sections }?.let { v ->
                val restants = { iso: String? -> iso?.let { runCatching { ChronoUnit.DAYS.between(jour, LocalDate.parse(it.take(10))) }.getOrNull() } }
                val aTraiter = v.aTraiter
                val retard = aTraiter.filter { (restants(it.echeanceEffective) ?: 1) < 0 }.map { propre(it.tache.titre) }
                val ajd = aTraiter.filter { restants(it.echeanceEffective) == 0L || (it.tache.priorite == "haute" && it.echeanceEffective == null) }
                    .map { propre(it.tache.titre) }
                val demain = (v.echeances.filter { restants(it.first.jour) == 1L }.map { propre(it.first.titre) } +
                    aTraiter.filter { restants(it.echeanceEffective) == 1L }.map { propre(it.tache.titre) }).distinct()
                if (retard.isNotEmpty()) p += enumeration("En retard", retard)
                if (ajd.isNotEmpty()) p += enumeration("À faire aujourd'hui", ajd)
                if (demain.isNotEmpty()) p += enumeration("Pour demain", demain)
                if (retard.isEmpty() && ajd.isEmpty()) p += "Rien d'urgent dans tes tâches."
            }
            alertes.takeIf { SectionRecap.FINANCE in sections }.orEmpty().take(2).forEach { a ->
                p += "Finance : " + propre(a.libelle) + (a.message?.let { ", " + propre(it) } ?: "") + "."
            }
            rappels.takeIf { SectionRecap.SUIVI in sections }.orEmpty().take(2).forEach { r -> p += "À anticiper : " + propre(r.titre) + "." }
            bulletin?.takeIf { SectionRecap.SALAIRE in sections }?.let { b ->
                val mois = runCatching { YearMonth.parse(b.mois).format(DateTimeFormatter.ofPattern("MMMM", Locale.FRENCH)) }.getOrDefault(b.mois)
                p += "Ton bulletin de salaire de $mois est arrivé" + (b.netAPayer?.let { ", ${euros(it)} net" } ?: "") + "."
            }
            vue?.takeIf { SectionRecap.CONSEIL in sections }?.conseils?.firstOrNull()?.let { (c, _) -> p += "Le conseil du jour : " + propre(c.titre) + "." }
        }
        p += "Bonne journée !"
        return p.joinToString(" ").replace(Regex("\\.\\.+"), ".").replace(Regex(" {2,}"), " ")
    }

    private fun couleurs(t: EtatTempo, jour: LocalDate): Pair<Couleur, Couleur> {
        fun c(d: LocalDate) = when (d.toString()) {
            t.aujourdhui -> Couleur.de(t.couleurAujourdhui)
            t.demain -> Couleur.de(t.couleurDemain)
            else -> Couleur.INCONNUE
        }
        return c(jour) to c(jour.plusDays(1))
    }

    private fun salut(h: LocalTime) = when {
        h.hour < 5 -> "Bonne nuit"
        h.hour < 18 -> "Bonjour"
        else -> "Bonsoir"
    }

    /** 7 h 05 → « 7 heures 5 » ; 12 h → « midi ». */
    fun heureParlee(h: LocalTime): String = when {
        h.hour == 0 && h.minute == 0 -> "minuit"
        h.hour == 12 && h.minute == 0 -> "midi"
        h.minute == 0 -> "${h.hour} heure" + if (h.hour > 1) "s" else ""
        else -> "${h.hour} heure" + (if (h.hour > 1) "s " else " ") + h.minute
    }

    fun euros(v: Double): String = "%,d euros".format(Locale.FRANCE, Math.round(v)).replace(' ', ' ').replace(' ', ' ')

    private fun enumeration(titre: String, l: List<String>): String =
        "$titre : " + l.take(4).joinToString(", ") + (if (l.size > 4) ", et ${l.size - 4} autre" + (if (l.size > 5) "s" else "") else "") + "."

    /** Retire émojis et symboles que la voix lirait mal, garde la ponctuation. */
    fun propre(s: String): String = s
        .replace(Regex("[\\p{So}\\p{Cn}\\uFE0F\\u200D]"), "")
        .replace(Regex("[\\uD800-\\uDFFF]"), "")
        .replace("→", ", ").replace("€", " euros").replace("&", " et ")
        .replace(Regex("\\s+"), " ")
        .replace(Regex(" ([.,;:!?])"), "$1")
        .trim().trimEnd('.', ' ')

    /** Morceaux de taille acceptable pour la synthèse vocale, coupés entre deux phrases. */
    fun morceaux(texte: String, max: Int = 3500): List<String> {
        val res = mutableListOf<String>()
        val cur = StringBuilder()
        texte.split(Regex("(?<=[.!?])\\s+")).forEach { ph ->
            if (cur.isNotEmpty() && cur.length + ph.length + 1 > max) { res += cur.toString(); cur.clear() }
            if (ph.length > max) ph.chunked(max).forEach { res += it } else cur.append(if (cur.isEmpty()) "" else " ").append(ph)
        }
        if (cur.isNotEmpty()) res += cur.toString()
        return res
    }
}
